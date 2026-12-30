FROM python:3.11-slim

WORKDIR /app

COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY app ./app
COPY omegaplus_engine ./omegaplus_engine
COPY migrations ./migrations

ENV OMEGA_REGISTRY_DIR=/data/registry
RUN mkdir -p /data/registry

EXPOSE 8000

CMD ["sh", "-c", "exec uvicorn app.main:app --host 0.0.0.0 --port ${PORT:-8000}"]
