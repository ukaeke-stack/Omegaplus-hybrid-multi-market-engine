FROM python:3.11-slim

WORKDIR /app

COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY app ./app
COPY migrations ./migrations
COPY scripts ./scripts
COPY data/README.md ./data/README.md

# Acquire immutable historical data and fail the image build if its checksum
# or archive structure differs from the reviewed release manifest.
RUN python scripts/acquire_wfd_release.py

ENV OMEGA_REGISTRY_DIR=/data/registry
RUN mkdir -p /data/registry

EXPOSE 8000

CMD ["sh", "-c", "exec uvicorn app.main:app --host 0.0.0.0 --port ${PORT:-8000}"]
