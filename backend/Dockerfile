FROM python:3.11-slim

WORKDIR /app

# LightGBM (and other optional native ML engines) needs the OpenMP runtime.
# Keep the runtime image minimal while providing the shared library required
# by the optional model-engine capability probe.
RUN apt-get update \
    && apt-get install -y --no-install-recommends libgomp1 \
    && rm -rf /var/lib/apt/lists/*

COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY app ./app
COPY omegaplus_engine ./omegaplus_engine
COPY migrations ./migrations
COPY scripts ./scripts
COPY data/README.md ./data/README.md

# Verify the transferred engine package is present and importable in the deployed image.
RUN python -c "from omegaplus_engine.data.adapters_wfd import WorldFootballDatabaseCsvAdapter; from omegaplus_engine.models.dixon_coles import dixon_coles_probabilities; from omegaplus_engine.strategy.workflow import generate_and_evaluate_registered_cohort; from omegaplus_engine.validation.walk_forward import evaluate_over25_walk_forward"

# Acquire immutable historical data and fail the image build if its checksum
# or archive structure differs from the reviewed release manifest.
RUN python scripts/acquire_wfd_release.py

ENV OMEGA_REGISTRY_DIR=/data/registry
RUN mkdir -p /data/registry

EXPOSE 8000

CMD ["sh", "-c", "exec uvicorn app.main:app --host 0.0.0.0 --port ${PORT:-8000}"]
