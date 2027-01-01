"""
Real HTTP integration tests for the OMEGAPLUS HYBRID FastAPI backend.

Exercises:
- Real Fernet encryption (cryptography.fernet.Fernet)
- Real FastAPI/Starlette HTTP routing & dependency injection via TestClient
- Authentication (401/403/503)
- HTTPS enforcement (x-forwarded-proto / scheme check)
- Credential submission, replacement, status retrieval, deletion
- Invalid credential format & missing CREDENTIAL_ENC_KEY handling
- API-Football /status connection test & outbound proxy decryption
- Secret redaction in responses, status telemetry, and audit logs

Note: Outbound httpx calls to v3.football.api-sports.io are intercepted with a
mocked AsyncClient transport so tests never require a live API-Football key.
"""

from __future__ import annotations

import json
import os
import tempfile
import unittest
from pathlib import Path
from unittest.mock import AsyncMock, patch

import httpx
from cryptography.fernet import Fernet
from fastapi.testclient import TestClient

import app.main as main_mod
from app.credentials import BackendCredentialVault, FernetCipherAdapter
from app.ml_pipeline import EvaluationReport, MatchSample, ModelRegistry


class _FakeAsyncClient:
    """Minimal httpx.AsyncClient drop-in capturing outbound requests for assertions."""

    last_request: dict = {}
    next_response: httpx.Response | None = None
    next_exception: Exception | None = None

    def __init__(self, *args, **kwargs):
        pass

    async def __aenter__(self):
        return self

    async def __aexit__(self, exc_type, exc, tb):
        return False

    async def get(self, url, params=None, headers=None):
        _FakeAsyncClient.last_request = {
            "url": url,
            "params": params or {},
            "headers": dict(headers or {}),
        }
        if _FakeAsyncClient.next_exception is not None:
            exc = _FakeAsyncClient.next_exception
            _FakeAsyncClient.next_exception = None
            raise exc
        assert _FakeAsyncClient.next_response is not None
        return _FakeAsyncClient.next_response


class TestFastApiIntegration(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.tmp_dir = Path(self.tmp.name)
        self.fernet_key = Fernet.generate_key().decode("utf-8")
        self.admin_token = "omega_admin_test_token_strong_123456"

        self.env_patcher = patch.dict(
            os.environ,
            {
                "OMEGA_BACKEND_TOKEN": self.admin_token,
                "CREDENTIAL_ENC_KEY": self.fernet_key,
                "OMEGA_ALLOW_INSECURE_LOCAL": "false",
                "OMEGA_REGISTRY_DIR": str(self.tmp_dir),
                "OMEGA_PUBLIC_API_FOOTBALL_ENABLED": "false",
            },
            clear=False,
        )
        self.env_patcher.start()
        os.environ.pop("API_FOOTBALL_KEY", None)

        # Isolate vault, registry & db per test using REAL Fernet encryption.
        from app.db import OmegaDatabase

        self.old_vault = main_mod.vault
        self.old_registry = main_mod.registry
        self.old_db = main_mod.db
        main_mod.vault = BackendCredentialVault(
            store_path=self.tmp_dir / "vault.json",
            cipher=FernetCipherAdapter(self.fernet_key),
        )
        main_mod.registry = ModelRegistry(registry_dir=self.tmp_dir)
        main_mod.db = OmegaDatabase(database_url="", sqlite_path=self.tmp_dir / "api_int.db")
        main_mod.db.run_migrations()

        self.client = TestClient(main_mod.app)
        self.https_headers = {
            "Authorization": f"Bearer {self.admin_token}",
            "X-Forwarded-Proto": "https",
        }
        _FakeAsyncClient.last_request = {}
        _FakeAsyncClient.next_response = None
        _FakeAsyncClient.next_exception = None

    def tearDown(self):
        main_mod.vault = self.old_vault
        main_mod.registry = self.old_registry
        main_mod.db = self.old_db
        self.env_patcher.stop()
        self.tmp.cleanup()

    def test_model_catalog_only_marks_promoted_champion_as_production_trained(self):
        samples = []
        teams = ["North", "South", "East", "West", "City", "United"]
        for i in range(800):
            samples.append(
                MatchSample(
                    match_id=f"catalog-{i}",
                    kickoff_epoch=1_700_000_000 + i * 86_400,
                    home_team=teams[i % len(teams)],
                    away_team=teams[(i + 1) % len(teams)],
                    home_goals=2 if i % 3 == 0 else (1 if i % 2 == 0 else 0),
                    away_goals=1 if i % 4 == 0 else 0,
                    league="Catalog League",
                )
            )

        candidate = main_mod.registry.train_and_register(
            samples, model_name="Not-Promoted", walk_forward_folds=2
        )
        self.assertEqual(candidate.status, "Challenger")
        response = self.client.get("/api/v1/models/catalog", headers=self.https_headers)
        self.assertEqual(response.status_code, 200)
        catalog = {row["name"]: row for row in response.json()["catalog"]}
        self.assertFalse(catalog["Poisson"]["trained"])
        self.assertFalse(catalog["Dixon-Coles"]["trained"])

        passing_metrics = EvaluationReport(120, 0.10, 0.20, 75.0, 0.05)
        with patch("app.ml_pipeline.evaluate_artifact", return_value=passing_metrics):
            champion = main_mod.registry.train_and_register(
                samples,
                model_name="Promoted",
                walk_forward_folds=3,
                walk_forward_report={
                    "mean_brier": 0.20,
                    "mean_log_loss": 0.90,
                    "mean_ece": 0.10,
                },
            )
        self.assertEqual(champion.status, "Champion")
        response = self.client.get("/api/v1/models/catalog", headers=self.https_headers)
        catalog = {row["name"]: row for row in response.json()["catalog"]}
        self.assertTrue(catalog["Poisson"]["trained"])
        self.assertTrue(catalog["Dixon-Coles"]["trained"])
        self.assertFalse(catalog["Dynamic Elo"]["trained"])

    def test_health_endpoint(self):
        resp = self.client.get("/health")
        self.assertEqual(resp.status_code, 200)
        body = resp.json()
        self.assertEqual(body["status"], "ok")
        self.assertEqual(body["version"], "2.1.0")
        self.assertTrue(body["encryption_configured"])
        self.assertFalse(body["api_football_configured"])

    def test_authentication_enforcement(self):
        # Missing bearer token -> 401
        resp = self.client.get(
            "/api/v1/admin/providers/api-football/status",
            headers={"X-Forwarded-Proto": "https"},
        )
        self.assertEqual(resp.status_code, 401)

        # Wrong bearer token -> 403
        resp = self.client.get(
            "/api/v1/admin/providers/api-football/status",
            headers={
                "Authorization": "Bearer wrong_token",
                "X-Forwarded-Proto": "https",
            },
        )
        self.assertEqual(resp.status_code, 403)

        # Server token unconfigured -> 503
        with patch.dict(os.environ, {"OMEGA_BACKEND_TOKEN": ""}):
            resp = self.client.get(
                "/api/v1/admin/providers/api-football/status",
                headers=self.https_headers,
            )
            self.assertEqual(resp.status_code, 503)

    def test_https_enforcement(self):
        # Default TestClient scheme is http://testserver with no X-Forwarded-Proto -> 400
        resp = self.client.get(
            "/api/v1/admin/providers/api-football/status",
            headers={"Authorization": f"Bearer {self.admin_token}"},
        )
        self.assertEqual(resp.status_code, 400)
        self.assertIn("HTTPS", resp.json()["detail"])

        # Explicit X-Forwarded-Proto: http -> 400
        resp = self.client.post(
            "/api/v1/admin/providers/api-football/credentials",
            headers={
                "Authorization": f"Bearer {self.admin_token}",
                "X-Forwarded-Proto": "http",
            },
            json={"api_key": "af_live_key_1234567890"},
        )
        self.assertEqual(resp.status_code, 400)

        # Explicit X-Forwarded-Proto: http on proxy -> 400
        resp_proxy = self.client.get(
            "/api/v1/proxy/status",
            headers={
                "Authorization": f"Bearer {self.admin_token}",
                "X-Forwarded-Proto": "http",
            },
        )
        self.assertEqual(resp_proxy.status_code, 400)

        # Explicit X-Forwarded-Proto: https -> passes HTTPS guard
        resp = self.client.get(
            "/api/v1/admin/providers/api-football/status",
            headers=self.https_headers,
        )
        self.assertEqual(resp.status_code, 200)

    def test_submit_encrypt_retrieve_proxy_and_delete_with_real_fernet(self):
        secret_key = "af_real_fernet_secret_key_887766XYZ"
        _FakeAsyncClient.next_response = httpx.Response(
            200,
            headers={
                "x-ratelimit-requests-remaining": "95",
                "x-ratelimit-requests-limit": "100",
            },
            json={
                "errors": [],
                "response": {
                    "subscription": {"plan": "Pro", "active": True},
                    "requests": {"current": 5, "limit_day": 100},
                },
            },
        )

        with patch.object(main_mod.httpx, "AsyncClient", _FakeAsyncClient):
            save_resp = self.client.post(
                "/api/v1/admin/providers/api-football/credentials",
                headers=self.https_headers,
                json={"api_key": secret_key},
            )
            self.assertEqual(save_resp.status_code, 200)
            body = save_resp.json()
            self.assertTrue(body["stored"])
            self.assertTrue(body["test_passed"])
            self.assertEqual(body["status"]["masked_preview"], "••••••••6XYZ")
            self.assertEqual(body["status"]["subscription_plan"], "Pro")
            self.assertEqual(body["status"]["rate_limit_remaining"], 95)
            self.assertEqual(body["status"]["rate_limit_limit"], 100)
            self.assertNotIn(secret_key, json.dumps(body))

            # Verify outbound probe carried decrypted key
            self.assertEqual(
                _FakeAsyncClient.last_request["headers"].get("x-apisports-key"),
                secret_key,
            )

            # Verify ciphertext on disk contains NO plaintext key and decrypts with Fernet
            vault_text = (self.tmp_dir / "vault.json").read_text(encoding="utf-8")
            self.assertNotIn(secret_key, vault_text)
            vault_json = json.loads(vault_text)
            ciphertext = vault_json["api_football_v3"]["ciphertext"].encode("ascii")
            self.assertEqual(Fernet(self.fernet_key.encode("utf-8")).decrypt(ciphertext).decode("utf-8"), secret_key)

            # Status endpoint never leaks secret
            status_resp = self.client.get(
                "/api/v1/admin/providers/api-football/status",
                headers=self.https_headers,
            )
            self.assertEqual(status_resp.status_code, 200)
            self.assertTrue(status_resp.json()["configured"])
            self.assertNotIn(secret_key, status_resp.text)

            # Proxy endpoint decrypts server-side and forwards x-apisports-key
            _FakeAsyncClient.next_response = httpx.Response(
                200, json={"results": 1, "response": {"status": "ok"}}
            )
            proxy_resp = self.client.get(
                "/api/v1/proxy/status",
                headers=self.https_headers,
            )
            self.assertEqual(proxy_resp.status_code, 200)
            self.assertEqual(
                _FakeAsyncClient.last_request["headers"].get("x-apisports-key"),
                secret_key,
            )

            # Unsupported proxy endpoint rejected -> 400
            bad_proxy = self.client.get(
                "/api/v1/proxy/admin/drop-table",
                headers=self.https_headers,
            )
            self.assertEqual(bad_proxy.status_code, 400)

            # Audit log never leaks secret
            audit_resp = self.client.get("/api/v1/audit", headers=self.https_headers)
            self.assertEqual(audit_resp.status_code, 200)
            self.assertNotIn(secret_key, audit_resp.text)

            # Delete removes key from vault
            del_resp = self.client.delete(
                "/api/v1/admin/providers/api-football/credentials",
                headers=self.https_headers,
            )
            self.assertEqual(del_resp.status_code, 200)
            self.assertTrue(del_resp.json()["removed"])
            self.assertFalse(del_resp.json()["status"]["configured"])

            # Subsequent test returns 424 (dependency missing)
            test_after_del = self.client.post(
                "/api/v1/admin/providers/api-football/test",
                headers=self.https_headers,
            )
            self.assertEqual(test_after_del.status_code, 424)

    def test_invalid_credentials_and_missing_enc_key(self):
        # Too short
        resp = self.client.post(
            "/api/v1/admin/providers/api-football/credentials",
            headers=self.https_headers,
            json={"api_key": "abc"},
        )
        self.assertEqual(resp.status_code, 400)

        # Contains whitespace
        resp = self.client.post(
            "/api/v1/admin/providers/api-football/credentials",
            headers=self.https_headers,
            json={"api_key": "bad key with spaces"},
        )
        self.assertEqual(resp.status_code, 400)

        # Missing CREDENTIAL_ENC_KEY -> 503
        main_mod.vault = BackendCredentialVault(store_path=self.tmp_dir / "vault2.json", cipher=None)
        main_mod.vault.cipher = None
        resp = self.client.post(
            "/api/v1/admin/providers/api-football/credentials",
            headers=self.https_headers,
            json={"api_key": "valid_key_without_cipher_1234"},
        )
        self.assertEqual(resp.status_code, 503)

    def test_connection_test_redacts_secret_on_upstream_error_and_exception(self):
        secret_key = "af_secret_error_leak_check_99999"
        _FakeAsyncClient.next_response = httpx.Response(
            200,
            json={"errors": {"token": f"Invalid key provided: {secret_key}"}},
        )

        with patch.object(main_mod.httpx, "AsyncClient", _FakeAsyncClient):
            save_resp = self.client.post(
                "/api/v1/admin/providers/api-football/credentials",
                headers=self.https_headers,
                json={"api_key": secret_key},
            )
            self.assertEqual(save_resp.status_code, 200)
            body = save_resp.json()
            self.assertFalse(body["test_passed"])
            self.assertNotIn(secret_key, json.dumps(body))
            self.assertIn("[REDACTED]", body["message"])
            self.assertIn("[REDACTED]", body["status"]["last_error_redacted"])

            # Upstream exception containing secret
            _FakeAsyncClient.next_exception = RuntimeError(f"Connection reset using header {secret_key}")
            test_resp = self.client.post(
                "/api/v1/admin/providers/api-football/test",
                headers=self.https_headers,
            )
            self.assertEqual(test_resp.status_code, 200)
            tbody = test_resp.json()
            self.assertFalse(tbody["test_passed"])
            self.assertNotIn(secret_key, json.dumps(tbody))
            self.assertIn("[REDACTED]", tbody["message"])

            audit_resp = self.client.get("/api/v1/audit", headers=self.https_headers)
            self.assertNotIn(secret_key, audit_resp.text)


    def test_public_fixture_feed_is_anonymous_and_ingestion_stays_protected(self):
        payload = {
            "response": [],
            "paging": {"current": 1, "total": 1},
            "errors": {},
            "sources": {"SportScore": {"status": "available", "count": 1}},
        }
        with patch("app.main.fetch_public_fixtures", new=AsyncMock(return_value=payload)):
            public = self.client.get(
                "/api/v1/providers/api-football/fixtures?ingest=false",
                headers={"X-Forwarded-Proto": "https"},
            )
        self.assertEqual(public.status_code, 200)
        self.assertIn("SportScore", public.json()["sources"])

        protected = self.client.get(
            "/api/v1/providers/api-football/fixtures?ingest=true",
            headers={"X-Forwarded-Proto": "https"},
        )
        self.assertEqual(protected.status_code, 401)

        leagues = self.client.get(
            "/api/v1/providers/api-football/leagues",
            headers={"X-Forwarded-Proto": "https"},
        )
        self.assertEqual(leagues.status_code, 200)
        self.assertGreater(leagues.json()["count"], 0)

    def test_typed_fixture_adapter_preserves_parser_envelope_and_ingests_canonical_record(self):
        os.environ["OMEGA_PUBLIC_API_FOOTBALL_ENABLED"] = "true"
        main_mod.vault.save_credential("af_fixture_ingestion_test_key_123456")
        provider_fixture = {
            "fixture": {
                "id": 778899,
                "date": "2027-01-15T17:30:00+00:00",
                "status": {"short": "NS"},
                "venue": {"name": "Test Ground"},
            },
            "league": {"id": 39, "name": "Premier League", "season": 2026, "country": "England"},
            "teams": {
                "home": {"id": 10, "name": "Home United"},
                "away": {"id": 20, "name": "Away City"},
            },
            "goals": {"home": None, "away": None},
            "score": {"halftime": {"home": None, "away": None}},
        }
        _FakeAsyncClient.next_response = httpx.Response(
            200,
            headers={"x-ratelimit-requests-remaining": "90", "x-ratelimit-requests-limit": "100"},
            json={
                "get": "fixtures",
                "parameters": {"league": "39", "season": "2026"},
                "errors": [],
                "results": 1,
                "paging": {"current": 1, "total": 1},
                "response": [provider_fixture],
            },
        )

        with patch.object(main_mod.httpx, "AsyncClient", _FakeAsyncClient):
            response = self.client.get(
                "/api/v1/providers/api-football/fixtures?league=39&season=2026&ingest=true",
                headers=self.https_headers,
            )

        self.assertEqual(response.status_code, 200)
        body = response.json()
        # Android's existing parser consumes the standard API-Football response envelope.
        self.assertEqual(body["response"], [provider_fixture])
        self.assertEqual(body["paging"], {"current": 1, "total": 1})
        self.assertEqual(body["count"], 1)
        self.assertEqual(body["ingestion_report"]["canonical_validated"], 1)
        canonical = main_mod.db.fetch_one(
            "SELECT id, provider_match_id, home_team, away_team FROM canonical_matches WHERE provider = ? AND provider_match_id = ?",
            ("API-Football v3", "778899"),
        )
        self.assertIsNotNone(canonical)
        self.assertEqual(canonical["id"], "cm-API-Football v3-778899")


if __name__ == "__main__":
    unittest.main()
