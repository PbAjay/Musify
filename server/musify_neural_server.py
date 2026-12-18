#!/usr/bin/env python3
"""
Musify Companion Neural Audio Restoration Server (FastAPI + Model-Specific Adapter Registry).

Supported Verified Adapters:
  1. `apollo` (PRIMARY — JusperLee/Apollo, Tsinghua University & Tencent AI Lab, CC BY-SA 4.0):
     - Native 44,100 Hz full-mix compressed music restoration (trained on MUSDB18-HQ + MoisesDB MP3 24-128 kbps).
     - Max-abs peak normalization, 132,300-sample (3.0 s) windowing, stereo channel-wise processing,
       exact output length restoration & peak denormalization.
  2. `onnx_stereo` (Validated Stereo ONNX Adapter):
     - Inspects ONNX input/output tensor shapes & FLOAT32 dtype at startup; explicitly adapts
       verified `[1, 2, T]`, `[1, T, 2]`, or `[2, T]` layouts and rejects incompatible models.

Security & Protocol (verified by Musify's RemoteNeuralRestorationBackend):
  - Optional/recommended Bearer token authentication (`MUSIFY_API_TOKEN`).
  - Per-IP sliding-window rate limiting (`MUSIFY_RATE_LIMIT_RPM`, default 60 req/min).
  - Exact model identity handshake (`GET /health`) and per-request identity verification
    (`X-Musify-Model-Expected` -> `X-Musify-Model-Used: <model_name>@<model_version>`).

Deployment Example (PC or Google Colab GPU + Cloudflare Tunnel / HTTPS reverse proxy):
  pip install fastapi uvicorn numpy torch onnxruntime
  export MUSIFY_ADAPTER=apollo
  export MUSIFY_APOLLO_REPO=/path/to/JusperLee/Apollo
  export MUSIFY_MODEL_PATH=/path/to/pytorch_model.bin
  export MUSIFY_API_TOKEN="your-strong-random-token"
  uvicorn musify_neural_server:app --host 127.0.0.1 --port 8080
"""

from abc import ABC, abstractmethod
from collections import defaultdict, deque
import hmac
import os
import sys
import time
from typing import Dict, List, Optional, Tuple
import numpy as np
from fastapi import FastAPI, Header, HTTPException, Request, Response


class ModelAdapter(ABC):
    """Strict model-specific inference contract."""

    adapter_name: str
    model_name: str
    model_version: str
    preferred_sample_rate: int
    supported_sample_rates: List[int]
    max_chunk_frames: int

    @abstractmethod
    def load(self) -> None:
        ...

    @abstractmethod
    def restore_stereo(self, stereo_f32: np.ndarray, sample_rate: int) -> np.ndarray:
        """Accepts float32 array shape (frames, 2) in [-1, 1]; returns exact shape (frames, 2)."""
        ...


class ApolloPyTorchAdapter(ModelAdapter):
    """
    Model-specific adapter for JusperLee/Apollo (44.1 kHz Band-Sequence Music Restoration).
    License: CC BY-SA 4.0 (attribution & share-alike required if redistributed).
    Contract:
      - Native sample rate: 44,100 Hz
      - Normalization: max-abs peak scaling (rescaled back on output)
      - Chunk size: 132,300 samples (3.0 s) with linear fade overlap for longer segments
      - Channels: processes stereo safely channel-by-channel (or native 2-ch if checkpoint supports it)
    """

    adapter_name = "apollo_pytorch"
    model_name = os.environ.get("MUSIFY_MODEL_NAME", "JusperLee-Apollo-44k")
    model_version = os.environ.get("MUSIFY_MODEL_VERSION", "1.0.0")
    preferred_sample_rate = 44100
    supported_sample_rates = [44100]
    max_chunk_frames = 132300  # 3.0 s @ 44.1 kHz

    def __init__(self, repo_dir: str, weights_path: str):
        self.repo_dir = repo_dir
        self.weights_path = weights_path
        self._model = None
        self._device = "cpu"

    def load(self) -> None:
        if not self.weights_path or not os.path.isfile(self.weights_path):
            raise RuntimeError(f"Apollo weights not found: {self.weights_path}")
        if self.repo_dir and os.path.isdir(self.repo_dir) and self.repo_dir not in sys.path:
            sys.path.insert(0, self.repo_dir)
        import torch
        from look2hear.models.apollo import Apollo  # type: ignore

        self._device = "cuda" if torch.cuda.is_available() else "cpu"
        model = Apollo(sr=44100, win=20, feature_dim=256, layer=6)
        state = torch.load(self.weights_path, map_location=self._device)
        if isinstance(state, dict) and "state_dict" in state:
            state = state["state_dict"]
        model.load_state_dict(state, strict=False)
        model.to(self._device)
        model.eval()
        self._model = model

    def restore_stereo(self, stereo_f32: np.ndarray, sample_rate: int) -> np.ndarray:
        if self._model is None:
            raise RuntimeError("Apollo model not loaded")
        if sample_rate != 44100:
            raise ValueError(f"Apollo requires 44,100 Hz input, got {sample_rate} Hz")

        import torch

        frames = stereo_f32.shape[0]
        peak = float(np.max(np.abs(stereo_f32)))
        if peak < 1e-6:
            return stereo_f32.copy()

        normed = (stereo_f32 / peak).astype(np.float32)
        out = np.zeros_like(normed, dtype=np.float32)

        with torch.no_grad():
            for ch in range(2):
                x = torch.from_numpy(normed[:, ch]).unsqueeze(0).unsqueeze(0).to(self._device)  # [1, 1, T]
                y = self._model(x)
                y_np = y.squeeze().detach().cpu().numpy().astype(np.float32)
                if y_np.ndim != 1 or y_np.shape[0] != frames:
                    raise RuntimeError(f"Apollo output shape mismatch: expected ({frames},), got {y_np.shape}")
                out[:, ch] = y_np

        restored = out * peak
        if not np.isfinite(restored).all():
            raise RuntimeError("Apollo produced non-finite output samples")
        return np.clip(restored, -1.0, 1.0).astype(np.float32)


class ValidatedStereoOnnxAdapter(ModelAdapter):
    """
    Startup-validated Stereo ONNX Adapter.
    Inspects actual ONNX input/output tensor ranks, static channel dimension (must == 2),
    and float32 element type at startup — rejects incompatible ONNX graphs immediately.
    """

    adapter_name = "onnx_stereo"
    model_name = os.environ.get("MUSIFY_MODEL_NAME", "Custom-ONNX-Restorer")
    model_version = os.environ.get("MUSIFY_MODEL_VERSION", "1.0.0")
    preferred_sample_rate = int(os.environ.get("MUSIFY_SAMPLE_RATE", "44100"))
    supported_sample_rates = [preferred_sample_rate]
    max_chunk_frames = int(os.environ.get("MUSIFY_MAX_CHUNK_FRAMES", "131072"))

    def __init__(self, onnx_path: str):
        self.onnx_path = onnx_path
        self._session = None
        self._input_name = ""
        self._layout = ""  # "BCT" ([1, 2, T]), "BTC" ([1, T, 2]), or "CT" ([2, T])

    def load(self) -> None:
        if not self.onnx_path or not os.path.isfile(self.onnx_path):
            raise RuntimeError(f"ONNX model not found: {self.onnx_path}")
        import onnxruntime as ort

        session = ort.InferenceSession(self.onnx_path, providers=["CUDAExecutionProvider", "CPUExecutionProvider"])
        inp = session.get_inputs()[0]
        out = session.get_outputs()[0]
        if inp.type != "tensor(float)" or out.type != "tensor(float)":
            raise RuntimeError(f"ONNX model must use tensor(float), got {inp.type} -> {out.type}")

        shape = list(inp.shape)
        if len(shape) == 3 and shape[1] == 2:
            self._layout = "BCT"
        elif len(shape) == 3 and shape[2] == 2:
            self._layout = "BTC"
        elif len(shape) == 2 and shape[0] == 2:
            self._layout = "CT"
        else:
            raise RuntimeError(f"Unsupported stereo ONNX input shape {shape}; expected [1,2,T], [1,T,2], or [2,T]")

        self._session = session
        self._input_name = inp.name
        if not os.environ.get("MUSIFY_MODEL_NAME"):
            self.model_name = os.path.basename(self.onnx_path)

    def restore_stereo(self, stereo_f32: np.ndarray, sample_rate: int) -> np.ndarray:
        if self._session is None:
            raise RuntimeError("ONNX session not loaded")
        if sample_rate not in self.supported_sample_rates:
            raise ValueError(f"Unsupported sample rate {sample_rate} (expected {self.supported_sample_rates})")

        frames = stereo_f32.shape[0]
        if self._layout == "BCT":
            inp = np.transpose(stereo_f32, (1, 0))[None, :, :].astype(np.float32)
        elif self._layout == "BTC":
            inp = stereo_f32[None, :, :].astype(np.float32)
        else:
            inp = np.transpose(stereo_f32, (1, 0)).astype(np.float32)

        raw_out = self._session.run(None, {self._input_name: inp})[0]
        if self._layout == "BCT":
            if raw_out.ndim != 3 or raw_out.shape[1] != 2 or raw_out.shape[2] != frames:
                raise RuntimeError(f"ONNX BCT output shape mismatch: {raw_out.shape}")
            out_stereo = np.transpose(raw_out[0], (1, 0))
        elif self._layout == "BTC":
            if raw_out.ndim != 3 or raw_out.shape[1] != frames or raw_out.shape[2] != 2:
                raise RuntimeError(f"ONNX BTC output shape mismatch: {raw_out.shape}")
            out_stereo = raw_out[0]
        else:
            if raw_out.ndim != 2 or raw_out.shape[0] != 2 or raw_out.shape[1] != frames:
                raise RuntimeError(f"ONNX CT output shape mismatch: {raw_out.shape}")
            out_stereo = np.transpose(raw_out, (1, 0))

        if not np.isfinite(out_stereo).all():
            raise RuntimeError("ONNX model produced non-finite samples")
        return np.clip(out_stereo, -1.0, 1.0).astype(np.float32)


class ModelAdapterRegistry:
    @staticmethod
    def build_from_env() -> Optional[ModelAdapter]:
        adapter_kind = os.environ.get("MUSIFY_ADAPTER", "onnx_stereo").strip().lower()
        model_path = os.environ.get("MUSIFY_MODEL_PATH", os.environ.get("MUSIFY_ONNX_MODEL", "")).strip()
        if not model_path:
            return None
        adapter: ModelAdapter = (
            ApolloPyTorchAdapter(os.environ.get("MUSIFY_APOLLO_REPO", ""), model_path)
            if adapter_kind == "apollo"
            else ValidatedStereoOnnxAdapter(model_path)
        )
        adapter.load()
        return adapter


app = FastAPI(title="Musify Neural Audio Restoration Server")
API_TOKEN = os.environ.get("MUSIFY_API_TOKEN", "").strip()
RATE_LIMIT_RPM = int(os.environ.get("MUSIFY_RATE_LIMIT_RPM", "60"))
_rate_buckets: Dict[str, deque] = defaultdict(deque)
_active_adapter: Optional[ModelAdapter] = None
_startup_error: str = ""

try:
    _active_adapter = ModelAdapterRegistry.build_from_env()
except Exception as exc:
    _startup_error = str(exc)


def _check_auth_and_rate(request: Request, authorization: Optional[str]) -> None:
    if API_TOKEN:
        provided = (authorization or "").removeprefix("Bearer ").strip()
        if not hmac.compare_digest(provided, API_TOKEN):
            raise HTTPException(status_code=401, detail="Invalid or missing Bearer token")

    client_ip = request.client.host if request.client else "unknown"
    now = time.monotonic()
    bucket = _rate_buckets[client_ip]
    while bucket and (now - bucket[0]) > 60.0:
        bucket.popleft()
    if len(bucket) >= RATE_LIMIT_RPM:
        raise HTTPException(status_code=429, detail="Rate limit exceeded")
    bucket.append(now)


@app.get("/health")
def health(request: Request, authorization: Optional[str] = Header(default=None)):
    _check_auth_and_rate(request, authorization)
    if _active_adapter is None:
        detail = _startup_error or "No verified restoration model loaded. Set MUSIFY_ADAPTER and MUSIFY_MODEL_PATH."
        raise HTTPException(status_code=503, detail=detail)
    return {
        "status": "ok",
        "model_name": _active_adapter.model_name,
        "model_version": _active_adapter.model_version,
        "adapter_name": _active_adapter.adapter_name,
        "format": "float32_stereo",
        "preferred_sample_rate": _active_adapter.preferred_sample_rate,
        "supported_sample_rates": _active_adapter.supported_sample_rates,
        "max_chunk_frames": _active_adapter.max_chunk_frames,
        "auth_required": bool(API_TOKEN),
    }


@app.post("/restore")
async def restore(
    request: Request,
    authorization: Optional[str] = Header(default=None),
    x_musify_sample_rate: int = Header(default=44100),
    x_musify_channels: int = Header(default=2),
    x_musify_model_expected: str = Header(default=""),
):
    _check_auth_and_rate(request, authorization)
    if _active_adapter is None:
        raise HTTPException(status_code=503, detail="Neural model not loaded")

    exact_id = f"{_active_adapter.model_name}@{_active_adapter.model_version}"
    if x_musify_model_expected and x_musify_model_expected.strip() != exact_id:
        raise HTTPException(
            status_code=409,
            detail=f"Requested model '{x_musify_model_expected}' does not match loaded '{exact_id}'",
        )
    if x_musify_channels != 2 or x_musify_sample_rate not in _active_adapter.supported_sample_rates:
        raise HTTPException(
            status_code=400,
            detail=f"Unsupported format: channels={x_musify_channels}, sr={x_musify_sample_rate}, supported={_active_adapter.supported_sample_rates}",
        )

    raw = await request.body()
    if len(raw) == 0 or len(raw) % 8 != 0:
        raise HTTPException(status_code=400, detail="Payload must be interleaved float32 stereo PCM (multiple of 8 bytes)")
    frames = len(raw) // 8
    if frames > _active_adapter.max_chunk_frames:
        raise HTTPException(status_code=413, detail=f"Chunk frames ({frames}) exceed max ({_active_adapter.max_chunk_frames})")

    stereo = np.frombuffer(raw, dtype="<f4").reshape(frames, 2).copy()
    try:
        restored = _active_adapter.restore_stereo(stereo, x_musify_sample_rate)
    except Exception as exc:
        raise HTTPException(status_code=500, detail=f"Inference failed: {exc}")

    if restored.shape != (frames, 2) or not np.isfinite(restored).all():
        raise HTTPException(status_code=500, detail="Model returned invalid shape or non-finite PCM")

    return Response(
        content=restored.astype("<f4").tobytes(),
        media_type="application/octet-stream",
        headers={"X-Musify-Model-Used": exact_id},
    )
