"""
Automated security tests verifying the backend-only Google Secret Manager
architecture for API-Football credentials.

Verifies:
1. API-Football key is stored strictly in Google Secret Manager (ciphertext=NULL in DB).
2. Credentials survive simulated Cloud Run container restarts.
3. Rotation destroys prior secret versions cleanly.
4. Revocation destroys all secret versions and deletes telemetry.
5. Failed Secret Manager writes NEVER fall back to DB or local file storage.
6. Unauthorized requests (missing/invalid bearer token or non-HTTPS) are rejected.
7. Plaintext API key NEVER appears in status responses, DB rows, backups, or logs.
"""

from __future__ import annotations

import json
import os
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

from fastapi.testclient import TestClient

import app.main as main_mod
from app.credentials import BackendCredentialVault, GoogleSecretManagerAdapter
from app.db import OmegaDatabase


class _FakeSecretManagerClient:
    """In-memory fake matching google.cloud.secretmanager.SecretManagerServiceClient calls."""

    def __init__(self, fail_on_write: bool = False):
        self.fail_on_write = fail_on_write
        self.secrets: dict[str, list[dict]] = {}

    def get_secret(self, request):
        name = request["name"]
        if name not in self.secrets:
            raise Exception(f"404 Secret [{name}] not found.")
        return SimpleNamespace(name=name)

    def create_secret(self, request):
        full = f"{request['parent']}/secrets/{request['secret_id']}"
        self.secrets.setdefault(full, [])
        return SimpleNamespace(name=full)

    def list_secret_versions(self, request):
        parent = request["parent"]
        if parent not in self.secrets:
            raise Exception(f"404 Secret [{parent}] not found.")
        return [
            SimpleNamespace(name=v["name"], state=v["state"])
            for v in self.secrets[parent]
        ]

    def add_secret_version(self, request):
        if self.fail_on_write:
            raise RuntimeError("Simulated Secret Manager IAM permission denied")
        parent = request["parent"]
        vers = self.secrets.setdefault(parent, [])
        ver_name = f"{parent}/versions/{len(vers) + 1}"
        vers.append({"name": ver_name, "data": request["payload"]["data"], "state": "ENABLED"})
        return SimpleNamespace(name=ver_name)

    def access_secret_version(self, request):
        name = request["name"]
        parent, ver_id = name.rsplit("/versions/", 1)
        vers = self.secrets.get(parent, [])
        if ver_id == "latest":
            enabled = [v for v in vers if v["state"] == "ENABLED"]
            if not enabled:
                raise Exception("404 No enabled secret versions.")
            hit = enabled[-1]
        else:
            matches = [v for v in vers if v["name"] == name and v["state"] == "ENABLED"]
            if not matches:
                raise Exception("404 Version not found or destroyed.")
            hit = matches[0]
        return SimpleNamespace(payload=SimpleNamespace(data=hit["data"]))

    def destroy_secret_version(self, request):
        name = request["name"]
        parent = name.rsplit("/versions/", 1)[0]
        for v in self.secrets.get(parent, []):
            if v["name"] == name:
                v["state"] = "DESTROYED"
                v["data"] = b""


class TestSecretManagerSecurity(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.tmp_dir = Path(self.tmp.name)
        self.admin_token = "omega_sm_admin_token_strong_555666"
        self.env_patcher = patch.dict(
            os.environ,
            {
                "OMEGA_BACKEND_TOKEN": self.admin_token,
                "OMEGA_ALLOW_INSECURE_LOCAL": "false",
                "DATABASE_URL": "",
                "API_FOOTBALL_KEY": "",
            },
            clear=False,
        )
        self.env_patcher.start()

        self.old_vault = main_mod.vault
        self.old_db = main_mod.db

        self.fake_sm_client = _FakeSecretManagerClient()
        self.sm_adapter = GoogleSecretManagerAdapter(
            project_id="omega-test-proj",
            secret_id="omega-api-football-key",
            client=self.fake_sm_client,
        )
        main_mod.db = OmegaDatabase(database_url="", sqlite_path=self.tmp_dir / "sm_test.db")
        assert main_mod.db.run_migrations()
        main_mod.vault = BackendCredentialVault(
            store_path=self.tmp_dir / "must_not_exist.json",
            db=main_mod.db,
            secret_manager=self.sm_adapter,
        )
        self.client = TestClient(main_mod.app)
        self.headers = {
            "Authorization": f"Bearer {self.admin_token}",
            "X-Forwarded-Proto": "https",
        }

    def tearDown(self):
        main_mod.vault = self.old_vault
        main_mod.db = self.old_db
        self.env_patcher.stop()
        self.tmp.cleanup()

    def test_store_rotate_survive_restart_and_revoke_without_db_or_file_secret(self):
        key_v1 = "af_secret_manager_key_v1_1111"
        key_v2 = "af_secret_manager_key_v2_2222"

        # 1. Submit v1 over HTTPS + Bearer
        with patch.object(main_mod, "_probe_api_football_status", return_value=(True, "Connected", "Pro", 99, 100)):
            r1 = self.client.post(
                "/api/v1/admin/providers/api-football/credentials",
                headers=self.headers,
                json={"api_key": key_v1},
            )
        self.assertEqual(r1.status_code, 200)
        self.assertNotIn(key_v1, r1.text)
        self.assertEqual(r1.json()["status"]["masked_preview"], "••••••••1111")
        self.assertIn("Google Secret Manager", r1.json()["status"]["storage_mode"])

        # Confirm NO local JSON file and NO ciphertext/plaintext in database
        self.assertFalse((self.tmp_dir / "must_not_exist.json").exists())
        db_row = main_mod.db.get_provider_credential(BackendCredentialVault.PROVIDER_API_FOOTBALL)
        self.assertIsNotNone(db_row)
        self.assertIsNone(db_row["ciphertext"])
        self.assertNotIn(key_v1, json.dumps(db_row))

        # 2. Simulate Cloud Run restart (fresh vault instance)
        restarted_vault = BackendCredentialVault(
            store_path=self.tmp_dir / "also_must_not_exist.json",
            db=main_mod.db,
            secret_manager=self.sm_adapter,
        )
        self.assertTrue(restarted_vault.get_status().configured)
        self.assertEqual(restarted_vault.get_decrypted_key(), key_v1)

        # 3. Rotate to v2 -> v1 must be destroyed in Secret Manager
        with patch.object(main_mod, "_probe_api_football_status", return_value=(True, "Connected", "Pro", 98, 100)):
            r2 = self.client.post(
                "/api/v1/admin/providers/api-football/credentials",
                headers=self.headers,
                json={"api_key": key_v2},
            )
        self.assertEqual(r2.status_code, 200)
        self.assertNotIn(key_v2, r2.text)
        self.assertEqual(restarted_vault.get_decrypted_key(), key_v2)
        vers = self.fake_sm_client.secrets["projects/omega-test-proj/secrets/omega-api-football-key"]
        self.assertEqual(vers[0]["state"], "DESTROYED")
        self.assertEqual(vers[1]["state"], "ENABLED")

        # 4. Status, backup snapshot, and audit logs never contain plaintext secrets
        st = self.client.get("/api/v1/admin/providers/api-football/status", headers=self.headers)
        self.assertEqual(st.status_code, 200)
        self.assertNotIn(key_v2, st.text)
        self.assertNotIn(key_v1, st.text)

        snap = self.client.get("/api/v1/admin/backup/snapshot", headers=self.headers)
        self.assertEqual(snap.status_code, 200)
        self.assertNotIn(key_v2, snap.text)
        self.assertNotIn(self.admin_token, snap.text)

        audits = main_mod.db.fetch_all("SELECT message_redacted FROM audit_logs")
        self.assertNotIn(key_v1, str(audits))
        self.assertNotIn(key_v2, str(audits))

        # 5. Revoke -> destroys all versions & removes DB telemetry
        rev = self.client.delete("/api/v1/admin/providers/api-football/credentials", headers=self.headers)
        self.assertEqual(rev.status_code, 200)
        self.assertEqual(vers[1]["state"], "DESTROYED")
        self.assertIsNone(main_mod.vault.get_decrypted_key())
        self.assertFalse(main_mod.vault.get_status().configured)

    def test_failed_secret_manager_never_falls_back_to_local_or_db(self):
        secret = "af_should_never_fallback_8888"
        failing_client = _FakeSecretManagerClient(fail_on_write=True)
        failing_adapter = GoogleSecretManagerAdapter("omega-test-proj", client=failing_client)
        main_mod.vault = BackendCredentialVault(
            store_path=self.tmp_dir / "never_created.json",
            db=main_mod.db,
            secret_manager=failing_adapter,
        )
        resp = self.client.post(
            "/api/v1/admin/providers/api-football/credentials",
            headers=self.headers,
            json={"api_key": secret},
        )
        self.assertEqual(resp.status_code, 503)
        self.assertNotIn(secret, resp.text)
        self.assertFalse((self.tmp_dir / "never_created.json").exists())
        self.assertIsNone(main_mod.db.get_provider_credential(BackendCredentialVault.PROVIDER_API_FOOTBALL))

    def test_unauthorized_and_http_requests_rejected(self):
        secret = "af_blocked_unauth_key_7777"
        # Missing bearer token
        r_no_auth = self.client.post(
            "/api/v1/admin/providers/api-football/credentials",
            headers={"X-Forwarded-Proto": "https"},
            json={"api_key": secret},
        )
        self.assertEqual(r_no_auth.status_code, 401)
        # Wrong bearer token
        r_bad_auth = self.client.post(
            "/api/v1/admin/providers/api-football/credentials",
            headers={"Authorization": "Bearer wrong", "X-Forwarded-Proto": "https"},
            json={"api_key": secret},
        )
        self.assertEqual(r_bad_auth.status_code, 403)
        # Insecure HTTP rejected
        r_http = self.client.post(
            "/api/v1/admin/providers/api-football/credentials",
            headers={"Authorization": f"Bearer {self.admin_token}", "X-Forwarded-Proto": "http"},
            json={"api_key": secret},
        )
        self.assertEqual(r_http.status_code, 400)
        self.assertIsNone(main_mod.vault.get_decrypted_key())


if __name__ == "__main__":
    unittest.main()
