"""
Structured JSON logging with automatic secret redaction for OMEGAPLUS HYBRID.
"""

from __future__ import annotations

import json
import logging
import os
import re
import time
from typing import Any, Optional

_SECRET_PATTERNS = [
    re.compile(r"(Bearer\s+)[A-Za-z0-9_\-\.]{6,}", re.IGNORECASE),
    re.compile(r"(x-apisports-key[\"']?\s*[:=]\s*[\"']?)[A-Za-z0-9_\-]{6,}", re.IGNORECASE),
    re.compile(r"(api_key[\"']?\s*[:=]\s*[\"']?)[A-Za-z0-9_\-]{6,}", re.IGNORECASE),
    re.compile(r"(CREDENTIAL_ENC_KEY[\"']?\s*[:=]\s*[\"']?)[A-Za-z0-9_\-=]{12,}", re.IGNORECASE),
    re.compile(r"(postgresql://[^:\s]+:)[^@\s]+(@)", re.IGNORECASE),
]


def redact_log_text(text: str, extra_secrets: Optional[list[str]] = None) -> str:
    out = str(text)
    for pat in _SECRET_PATTERNS:
        if pat.groups == 2:
            out = pat.sub(r"\1[REDACTED]\2", out)
        else:
            out = pat.sub(r"\1[REDACTED]", out)
    if extra_secrets:
        for secret in extra_secrets:
            clean = (secret or "").strip()
            if len(clean) >= 4:
                out = out.replace(clean, "[REDACTED]")
    return out


class StructuredJsonFormatter(logging.Formatter):
    def format(self, record: logging.LogRecord) -> str:
        payload: dict[str, Any] = {
            "ts": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime(record.created)),
            "level": record.levelname,
            "logger": record.name,
            "msg": redact_log_text(record.getMessage()),
        }
        if hasattr(record, "extra_fields") and isinstance(record.extra_fields, dict):
            for k, v in record.extra_fields.items():
                payload[k] = redact_log_text(str(v)) if isinstance(v, str) else v
        return json.dumps(payload, ensure_ascii=False)


def get_logger(name: str = "omegaplus") -> logging.Logger:
    logger = logging.getLogger(name)
    if not logger.handlers:
        handler = logging.StreamHandler()
        if os.environ.get("OMEGA_LOG_FORMAT", "json").lower() == "json":
            handler.setFormatter(StructuredJsonFormatter())
        else:
            handler.setFormatter(logging.Formatter("%(asctime)s %(levelname)s %(name)s: %(message)s"))
        logger.addHandler(handler)
        logger.setLevel(os.environ.get("OMEGA_LOG_LEVEL", "INFO").upper())
        logger.propagate = False
    return logger
