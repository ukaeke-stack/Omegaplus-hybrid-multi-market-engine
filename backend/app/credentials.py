"""
OMEGAPLUS HYBRID — Encrypted Backend Credential Vault for API-Football v3.

Security properties:
- Plaintext API-Football credentials are never written to disk, returned by status
  endpoints, or emitted into audit logs.
- Encryption uses Fernet (AES-128-CBC + HMAC-SHA256) keyed strictly from the
  external CREDENTIAL_ENC_KEY environment variable (never hardcoded or stored
  beside the ciphertext).
- An injectable cipher protocol allows deterministic unit testing without
  external dependencies when cryptography is not installed locally.
"""

from __future__ import annotations

import json
import os
import re
import time
from dataclasses import asdict, dataclass
from pathlib import Path
from typing import Any, Optional, Protocol


class CipherAdapter(Protocol):
    def encrypt(self, data: bytes) -> bytes: ...
    def decrypt(self, token: bytes) -> bytes: ...


class SecretManagerAdapter(Protocol):
    def put_secret(self, raw_key: str) -> str: ...
    def get_secret(self) -> Optional[str]: ...
    def delete_secret(self) -> bool: ...


class GoogleSecretManagerAdapter:
    """
    Production Google Secret Manager backend adapter.
    Uses Cloud Run service-account ADC (Application Default Credentials) and
    stores API-Football credentials strictly outside database rows and disks.
    On rotation or revocation, prior secret versions are destroyed.
    """

    def __init__(self, project_id: str, secret_id: str = "omega-api-football-key", client: Any = None):
        self.project_id = project_id.strip()
        self.secret_id = secret_id.strip()
        self._client = client

    @property
    def _secret_path(self) -> str:
        return f"projects/{self.project_id}/secrets/{self.secret_id}"

    def _get_client(self) -> Any:
        if self._client is None:
            from google.cloud import secretmanager  # lazy import

            self._client = secretmanager.SecretManagerServiceClient()
        return self._client

    def _ensure_secret_exists(self, client: Any) -> None:
        try:
            client.get_secret(request={"name": self._secret_path})
        except Exception as exc:
            msg = str(exc).lower()
            if "not found" in msg or "404" in msg:
                client.create_secret(
                    request={
                        "parent": f"projects/{self.project_id}",
                        "secret_id": self.secret_id,
                        "secret": {"replication": {"automatic": {}}},
                    }
                )
            else:
                raise

    def put_secret(self, raw_key: str) -> str:
        client = self._get_client()
        self._ensure_secret_exists(client)
        existing_versions = list(client.list_secret_versions(request={"parent": self._secret_path}))
        added = client.add_secret_version(
            request={
                "parent": self._secret_path,
                "payload": {"data": raw_key.encode("utf-8")},
            }
        )
        # Destroy prior active/disabled versions so only the latest version exists.
        for ver in existing_versions:
            ver_name = getattr(ver, "name", "")
            ver_state = str(getattr(ver, "state", ""))
            if ver_name and ver_name != getattr(added, "name", "") and "DESTROYED" not in ver_state.upper():
                try:
                    client.destroy_secret_version(request={"name": ver_name})
                except Exception:
                    pass
        return getattr(added, "name", f"{self._secret_path}/versions/latest")

    def get_secret(self) -> Optional[str]:
        client = self._get_client()
        try:
            resp = client.access_secret_version(request={"name": f"{self._secret_path}/versions/latest"})
            data = getattr(getattr(resp, "payload", None), "data", b"")
            val = data.decode("utf-8").strip() if data else ""
            return val or None
        except Exception as exc:
            msg = str(exc).lower()
            if "not found" in msg or "404" in msg or "destroyed" in msg:
                return None
            raise

    def delete_secret(self) -> bool:
        client = self._get_client()
        destroyed_any = False
        try:
            versions = list(client.list_secret_versions(request={"parent": self._secret_path}))
        except Exception as exc:
            msg = str(exc).lower()
            if "not found" in msg or "404" in msg:
                return False
            raise
        for ver in versions:
            ver_name = getattr(ver, "name", "")
            ver_state = str(getattr(ver, "state", ""))
            if ver_name and "DESTROYED" not in ver_state.upper():
                client.destroy_secret_version(request={"name": ver_name})
                destroyed_any = True
        return destroyed_any


def build_default_secret_manager() -> Optional[SecretManagerAdapter]:
    mode = os.environ.get("CREDENTIAL_STORAGE_BACKEND", "").strip().lower()
    project = (
        os.environ.get("GCP_SECRET_MANAGER_PROJECT", "").strip()
        or os.environ.get("GOOGLE_CLOUD_PROJECT", "").strip()
    )
    if mode == "secret_manager" or (project and mode != "database" and mode != "file"):
        if not project:
            raise RuntimeError(
                "CREDENTIAL_STORAGE_BACKEND=secret_manager requires GCP_SECRET_MANAGER_PROJECT."
            )
        secret_id = os.environ.get("API_FOOTBALL_SECRET_ID", "omega-api-football-key").strip()
        return GoogleSecretManagerAdapter(project_id=project, secret_id=secret_id)
    return None


class FernetCipherAdapter:
    """Production cipher backed by cryptography.fernet.Fernet."""

    def __init__(self, fernet_key: str):
        from cryptography.fernet import Fernet  # imported lazily for testability

        self._fernet = Fernet(fernet_key.encode("utf-8"))

    def encrypt(self, data: bytes) -> bytes:
        return self._fernet.encrypt(data)

    def decrypt(self, token: bytes) -> bytes:
        return self._fernet.decrypt(token)


def build_default_cipher() -> Optional[CipherAdapter]:
    key = os.environ.get("CREDENTIAL_ENC_KEY", "").strip()
    if not key:
        return None
    try:
        return FernetCipherAdapter(key)
    except Exception:
        return None


def mask_key(raw_key: str) -> str:
    clean = raw_key.strip()
    if len(clean) <= 4:
        return "••••"
    return "••••••••" + clean[-4:]


def redact_secret(message: str, secret: Optional[str]) -> str:
    if not secret:
        return message
    clean = secret.strip()
    if len(clean) < 4:
        return message
    return message.replace(clean, "[REDACTED]")


def validate_api_key_format(raw_key: str) -> tuple[bool, str]:
    clean = (raw_key or "").strip()
    if len(clean) < 8:
        return False, "API key must be at least 8 characters."
    if re.search(r"\s", clean):
        return False, "API key must not contain whitespace."
    if len(clean) > 256:
        return False, "API key exceeds maximum allowed length."
    return True, "ok"


@dataclass
class CredentialStatus:
    provider: str
    configured: bool
    storage_mode: str
    masked_preview: Optional[str] = None
    last_success_iso: Optional[str] = None
    last_failure_iso: Optional[str] = None
    last_error_redacted: Optional[str] = None
    subscription_plan: Optional[str] = None
    rate_limit_remaining: Optional[int] = None
    rate_limit_limit: Optional[int] = None
    encryption_available: bool = False
    updated_epoch: Optional[int] = None

    def to_public_dict(self) -> dict:
        return asdict(self)


def _now_iso() -> str:
    return time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())


class BackendCredentialVault:
    """
    Persists encrypted provider credentials and non-secret telemetry metadata.
    """

    PROVIDER_API_FOOTBALL = "api_football_v3"

    def __init__(
        self,
        store_path: Optional[Path] = None,
        cipher: Optional[CipherAdapter] = None,
        db: Optional[Any] = None,
        secret_manager: Optional[SecretManagerAdapter] = None,
    ):
        self.db = db
        self.secret_manager = (
            secret_manager if secret_manager is not None else build_default_secret_manager()
        )
        default_dir = Path(
            os.environ.get("OMEGA_REGISTRY_DIR")
            or os.environ.get("OMEGA_DATA_DIR")
            or "/tmp/omega_registry"
        )
        self.store_path = store_path or (default_dir / "credentials_vault.json")
        self.cipher = cipher if cipher is not None else build_default_cipher()
        if self.db is None and self.secret_manager is None:
            self.store_path.parent.mkdir(parents=True, exist_ok=True)
        self._records: dict[str, dict] = {}
        self._load()

    def _load(self) -> None:
        if self.db is not None:
            try:
                rec = self.db.get_provider_credential(self.PROVIDER_API_FOOTBALL)
                self._records = {self.PROVIDER_API_FOOTBALL: dict(rec)} if rec else {}
            except Exception:
                self._records = {}
            return
        if not self.store_path.exists():
            self._records = {}
            return
        try:
            data = json.loads(self.store_path.read_text(encoding="utf-8"))
            if isinstance(data, dict):
                self._records = data
        except Exception:
            self._records = {}

    def _persist(self, provider: Optional[str] = None) -> None:
        if self.db is not None:
            targets = [provider] if provider else list(self._records.keys())
            for prov in targets:
                rec = self._records.get(prov)
                if rec is not None:
                    self.db.upsert_provider_credential(rec)
            return
        self.store_path.parent.mkdir(parents=True, exist_ok=True)
        tmp_path = self.store_path.with_suffix(".tmp")
        tmp_path.write_text(json.dumps(self._records, indent=2), encoding="utf-8")
        try:
            os.chmod(tmp_path, 0o600)
        except OSError:
            pass
        os.replace(tmp_path, self.store_path)

    def save_credential(
        self,
        raw_key: str,
        provider: str = PROVIDER_API_FOOTBALL,
    ) -> CredentialStatus:
        ok, reason = validate_api_key_format(raw_key)
        if not ok:
            raise ValueError(reason)

        clean_key = raw_key.strip()
        existing = self._records.get(provider, {})

        # Priority 1: Google Secret Manager (zero ciphertext stored in DB or disk, zero fallback!)
        if self.secret_manager is not None and provider == self.PROVIDER_API_FOOTBALL:
            self.secret_manager.put_secret(clean_key)
            self._records[provider] = {
                "provider": provider,
                "ciphertext": None,
                "masked_preview": mask_key(clean_key),
                "storage_mode": "Google Secret Manager (IAM-Restricted)",
                "last_success_iso": existing.get("last_success_iso"),
                "last_failure_iso": existing.get("last_failure_iso"),
                "last_error_redacted": None,
                "subscription_plan": existing.get("subscription_plan"),
                "rate_limit_remaining": existing.get("rate_limit_remaining"),
                "rate_limit_limit": existing.get("rate_limit_limit"),
                "updated_epoch": int(time.time()),
            }
            self._persist(provider)
            return self.get_status(provider)

        if self.cipher is None:
            raise RuntimeError(
                "CREDENTIAL_ENC_KEY must be configured on the server to encrypt provider credentials."
            )

        ciphertext = self.cipher.encrypt(clean_key.encode("utf-8")).decode("ascii")
        if self.db is not None:
            mode = (
                "PostgreSQL Encrypted Vault (Fernet)"
                if getattr(self.db, "is_postgres", False)
                else "Database Encrypted Vault (Fernet)"
            )
        else:
            mode = "Encrypted Backend Vault (Fernet)"
        self._records[provider] = {
            "provider": provider,
            "ciphertext": ciphertext,
            "masked_preview": mask_key(clean_key),
            "storage_mode": mode,
            "last_success_iso": existing.get("last_success_iso"),
            "last_failure_iso": existing.get("last_failure_iso"),
            "last_error_redacted": None,
            "subscription_plan": existing.get("subscription_plan"),
            "rate_limit_remaining": existing.get("rate_limit_remaining"),
            "rate_limit_limit": existing.get("rate_limit_limit"),
            "updated_epoch": int(time.time()),
        }
        self._persist(provider)
        return self.get_status(provider)

    def get_decrypted_key(self, provider: str = PROVIDER_API_FOOTBALL) -> Optional[str]:
        """Internal server-side helper for authenticated outbound proxy requests only."""
        if self.secret_manager is not None and provider == self.PROVIDER_API_FOOTBALL:
            return self.secret_manager.get_secret()
        if self.db is not None and provider not in self._records:
            rec_db = self.db.get_provider_credential(provider)
            if rec_db:
                self._records[provider] = dict(rec_db)
        rec = self._records.get(provider)
        if rec and rec.get("ciphertext") and self.cipher is not None:
            try:
                raw = self.cipher.decrypt(rec["ciphertext"].encode("ascii"))
                return raw.decode("utf-8")
            except Exception:
                return None
        if provider == self.PROVIDER_API_FOOTBALL:
            env_key = os.environ.get("API_FOOTBALL_KEY", "").strip()
            return env_key or None
        return None

    def remove_credential(self, provider: str = PROVIDER_API_FOOTBALL) -> bool:
        existed = provider in self._records
        sm_existed = False
        if self.secret_manager is not None and provider == self.PROVIDER_API_FOOTBALL:
            sm_existed = self.secret_manager.delete_secret()
        if self.db is not None:
            db_existed = self.db.delete_provider_credential(provider)
            self._records.pop(provider, None)
            return existed or sm_existed or db_existed
        if existed:
            del self._records[provider]
            self._persist()
        return existed or sm_existed

    def update_test_telemetry(
        self,
        success: bool,
        provider: str = PROVIDER_API_FOOTBALL,
        error_message: Optional[str] = None,
        secret_to_redact: Optional[str] = None,
        subscription_plan: Optional[str] = None,
        rate_limit_remaining: Optional[int] = None,
        rate_limit_limit: Optional[int] = None,
    ) -> CredentialStatus:
        rec = self._records.get(provider)
        if rec is None:
            # Track telemetry even when key is supplied via environment variable.
            rec = {
                "provider": provider,
                "ciphertext": None,
                "masked_preview": None,
                "storage_mode": "Environment Secret" if self.get_decrypted_key(provider) else "Not Configured",
            }
            self._records[provider] = rec

        if success:
            rec["last_success_iso"] = _now_iso()
            rec["last_error_redacted"] = None
        else:
            rec["last_failure_iso"] = _now_iso()
            safe_err = redact_secret(error_message or "Connection test failed.", secret_to_redact)
            rec["last_error_redacted"] = safe_err

        if subscription_plan is not None:
            rec["subscription_plan"] = subscription_plan
        if rate_limit_remaining is not None:
            rec["rate_limit_remaining"] = rate_limit_remaining
        if rate_limit_limit is not None:
            rec["rate_limit_limit"] = rate_limit_limit
        rec["updated_epoch"] = int(time.time())
        self._persist(provider)
        return self.get_status(provider)

    def get_status(self, provider: str = PROVIDER_API_FOOTBALL) -> CredentialStatus:
        if self.db is not None:
            try:
                db_rec = self.db.get_provider_credential(provider)
                if db_rec:
                    self._records[provider] = dict(db_rec)
                else:
                    self._records.pop(provider, None)
            except Exception:
                pass
        rec = self._records.get(provider)
        env_key = (
            os.environ.get("API_FOOTBALL_KEY", "").strip()
            if provider == self.PROVIDER_API_FOOTBALL
            else ""
        )
        has_sm_key = bool(
            self.secret_manager is not None
            and provider == self.PROVIDER_API_FOOTBALL
            and rec
            and rec.get("masked_preview")
            and "Secret Manager" in (rec.get("storage_mode") or "")
        )
        has_vault_key = bool(rec and rec.get("ciphertext")) or has_sm_key
        has_env_key = bool(env_key)
        configured = has_vault_key or has_env_key

        if has_sm_key:
            mode = "Google Secret Manager (IAM-Restricted)"
            masked = rec.get("masked_preview")
        elif has_vault_key:
            mode = rec.get("storage_mode") or "Encrypted Backend Vault (Fernet)"
            masked = rec.get("masked_preview")
        elif has_env_key:
            mode = "Server Environment Secret"
            masked = mask_key(env_key)
        else:
            mode = "Not Configured"
            masked = None

        return CredentialStatus(
            provider=provider,
            configured=configured,
            storage_mode=mode,
            masked_preview=masked,
            last_success_iso=rec.get("last_success_iso") if rec else None,
            last_failure_iso=rec.get("last_failure_iso") if rec else None,
            last_error_redacted=rec.get("last_error_redacted") if rec else None,
            subscription_plan=rec.get("subscription_plan") if rec else None,
            rate_limit_remaining=rec.get("rate_limit_remaining") if rec else None,
            rate_limit_limit=rec.get("rate_limit_limit") if rec else None,
            encryption_available=(self.secret_manager is not None) or (self.cipher is not None),
            updated_epoch=rec.get("updated_epoch") if rec else None,
        )
