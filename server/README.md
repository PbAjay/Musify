# Musify Remote Neural Restoration Server (Optional)

This folder (`server/`) contains Musify's **optional** companion Python server (`musify_neural_server.py`).

## What Is It?
Heavy neural music-restoration models like **JusperLee/Apollo** (66.5 MB PyTorch band-sequence model trained on compressed music at 44.1 kHz) require far more RAM and compute than a mid-range Android phone can run quickly.

Instead of slowing down or overheating your phone, you can optionally run `musify_neural_server.py` on a **PC** or a **free Google Colab GPU**, expose it via an `https://` tunnel (such as Cloudflare Tunnel), and paste that URL into:

> **Musify → Settings → Media quality → Advanced: Neural AI Model & Remote Server (Optional)**

When connected and verified, Musify sends chunks in **Lossless** mode to your own Apollo/ONNX server and encodes the restored PCM into a verified **24-bit / 44.1 kHz FLAC** file.

If you do **not** run this server, Musify works 100% independently using its built-in **Adaptive DSP Engine + 24-bit / 44.1 kHz FLAC** pipeline.

---

## Quick Start (Apollo on PC or Google Colab GPU)

```bash
# 1. Install dependencies
pip install -r server/requirements.txt torch

# 2. Clone JusperLee/Apollo & download pytorch_model.bin (CC BY-SA 4.0)
#    from https://huggingface.co/JusperLee/Apollo
git clone https://github.com/JusperLee/Apollo.git

# 3. Start the authenticated Musify server
export MUSIFY_ADAPTER=apollo
export MUSIFY_APOLLO_REPO=./Apollo
export MUSIFY_MODEL_PATH=./Apollo/pytorch_model.bin
export MUSIFY_API_TOKEN="pick-any-strong-random-token"
uvicorn server.musify_neural_server:app --host 127.0.0.1 --port 8080
```

## Expose Over HTTPS (Cloudflare Quick Tunnel)
```bash
cloudflared tunnel --url http://127.0.0.1:8080
```
Paste the printed `https://....trycloudflare.com` URL and your `MUSIFY_API_TOKEN` into Musify Settings and tap **Verify & Save Server**.

## Protocol Endpoints
- `GET /health` — Verifies Bearer token, model identity (`model_name`, `model_version`), `adapter_name`, `format: "float32_stereo"`, `preferred_sample_rate`, and `supported_sample_rates`.
- `POST /restore` — Accepts interleaved `float32` stereo PCM bytes, verifies `X-Musify-Model-Expected`, runs model-specific inference, and returns restored `float32` stereo PCM bytes with `X-Musify-Model-Used`.


## Production security requirements

Authentication is enabled by default and the server fails closed when
`MUSIFY_API_TOKEN` is not configured. Set a high-entropy secret before starting
the service:

```bash
export MUSIFY_API_TOKEN="$(python -c 'import secrets; print(secrets.token_urlsafe(48))')"
```

Do not expose the service directly to the public internet without HTTPS and a
reverse proxy that also enforces request-body limits. The application enforces
a per-request PCM size limit while streaming the body, validates finite
float32 samples in the range `[-1.0, 1.0]`, and returns generic inference
errors to clients.

For local development only, authentication can be bypassed by setting
`MUSIFY_ALLOW_INSECURE_LOCAL=true`; this bypass is accepted only for loopback
clients (`127.0.0.1`, `::1`, or `localhost`). Never enable this setting in a
public deployment. The built-in rate limiter is process-local; multi-worker or
multi-instance deployments should additionally use a shared rate limiter at
the reverse proxy or gateway.

Run server security tests with:

```bash
python -m pip install -r server/requirements-dev.txt
pytest -q server/tests
```
