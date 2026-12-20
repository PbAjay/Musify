import importlib.util
from pathlib import Path

import numpy as np
import pytest
from fastapi.testclient import TestClient

MODULE_PATH = Path(__file__).resolve().parents[1] / "musify_neural_server.py"
spec = importlib.util.spec_from_file_location("musify_neural_server_under_test", MODULE_PATH)
server = importlib.util.module_from_spec(spec)
assert spec.loader is not None
spec.loader.exec_module(server)


class IdentityAdapter(server.ModelAdapter):
    adapter_name = "test"
    model_name = "test-model"
    model_version = "1"
    preferred_sample_rate = 44100
    supported_sample_rates = [44100]
    max_chunk_frames = 4

    def load(self):
        pass

    def restore_stereo(self, stereo_f32, sample_rate):
        return stereo_f32.copy()


@pytest.fixture
def client(monkeypatch):
    monkeypatch.setattr(server, "API_TOKEN", "test-secret")
    monkeypatch.setattr(server, "ALLOW_INSECURE_LOCAL", False)
    monkeypatch.setattr(server, "RATE_LIMIT_RPM", 100)
    monkeypatch.setattr(server, "_active_adapter", IdentityAdapter())
    server._rate_buckets.clear()
    with TestClient(server.app) as test_client:
        yield test_client


def test_missing_bearer_token_is_rejected(client):
    response = client.get("/health")
    assert response.status_code == 401


def test_invalid_bearer_token_is_rejected(client):
    response = client.get("/health", headers={"Authorization": "Bearer wrong"})
    assert response.status_code == 401


def test_valid_bearer_token_can_read_health(client):
    response = client.get("/health", headers={"Authorization": "Bearer test-secret"})
    assert response.status_code == 200
    assert response.json()["auth_required"] is True


def test_non_finite_pcm_is_rejected(client):
    samples = np.array([[np.nan, 0.0]], dtype="<f4").tobytes()
    response = client.post(
        "/restore",
        content=samples,
        headers={"Authorization": "Bearer test-secret"},
    )
    assert response.status_code == 400
    assert "non-finite" in response.json()["detail"]


def test_mild_overshoot_is_clipped_not_rejected(client):
    # Decoded lossy audio can exceed +-1.0 slightly; the server clips it instead of failing the chunk.
    samples = np.array([[1.5, -1.2]], dtype="<f4").tobytes()
    response = client.post(
        "/restore",
        content=samples,
        headers={"Authorization": "Bearer test-secret"},
    )
    assert response.status_code == 200
    out = np.frombuffer(response.content, dtype="<f4").reshape(-1, 2)
    np.testing.assert_allclose(out, [[1.0, -1.0]])


def test_absurd_pcm_values_are_rejected(client):
    samples = np.array([[9.0, 0.0]], dtype="<f4").tobytes()
    response = client.post(
        "/restore",
        content=samples,
        headers={"Authorization": "Bearer test-secret"},
    )
    assert response.status_code == 400
    assert "PCM samples must be within" in response.json()["detail"]


def test_oversized_pcm_is_rejected(client):
    samples = np.zeros((5, 2), dtype="<f4").tobytes()
    response = client.post(
        "/restore",
        content=samples,
        headers={"Authorization": "Bearer test-secret"},
    )
    assert response.status_code == 413


def test_valid_pcm_round_trips_through_adapter(client):
    samples = np.array([[0.1, -0.1], [0.2, -0.2]], dtype="<f4")
    response = client.post(
        "/restore",
        content=samples.tobytes(),
        headers={"Authorization": "Bearer test-secret"},
    )
    assert response.status_code == 200
    assert response.headers["x-musify-model-used"] == "test-model@1"
    np.testing.assert_allclose(np.frombuffer(response.content, dtype="<f4").reshape(-1, 2), samples)


def test_unconfigured_auth_fails_closed(client, monkeypatch):
    monkeypatch.setattr(server, "API_TOKEN", "")
    response = client.get("/health")
    assert response.status_code == 503
    assert response.json()["detail"] == "Server authentication is not configured"


def test_insecure_mode_rejects_non_loopback_client(client, monkeypatch):
    monkeypatch.setattr(server, "API_TOKEN", "")
    monkeypatch.setattr(server, "ALLOW_INSECURE_LOCAL", True)
    response = client.get("/health")
    assert response.status_code == 503
    assert response.json()["detail"] == "Server authentication is not configured"
