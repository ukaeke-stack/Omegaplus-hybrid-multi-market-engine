"""
End-to-end integration tests for the complete OMEGAPLUS HYBRID backend pipeline:
DB migrations -> Truth Engine (5-stage separation & dedup) -> Multi-market gating ->
Append-only Prediction Vault -> Settlement & ROI -> 9-Family ML catalog & training ->
Walk-forward evaluation -> Execution locks -> Admin overview -> Backup -> Redaction.
"""

from __future__ import annotations

import json
import os
import tempfile
import unittest
from datetime import datetime, timedelta
from pathlib import Path
from unittest.mock import patch

from cryptography.fernet import Fernet
from fastapi.testclient import TestClient

import app.main as main_mod
from app.credentials import BackendCredentialVault, FernetCipherAdapter
from app.db import OmegaDatabase
from app.logging_utils import redact_log_text
from app.markets import AuxiliaryStatsInput, generate_multi_market_predictions, monte_carlo_1x2
from app.ml_pipeline import EvaluationReport, ModelRegistry
from app.settlement import evaluate_selection
from app.truth_engine import RawMatchInput, ingest_matches


class TestEndToEndPipeline(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.tmp_dir = Path(self.tmp.name)
        self.fernet_key = Fernet.generate_key().decode("utf-8")
        self.admin_token = "omega_e2e_admin_token_strong_987654"
        self.env_patcher = patch.dict(
            os.environ,
            {
                "OMEGA_BACKEND_TOKEN": self.admin_token,
                "CREDENTIAL_ENC_KEY": self.fernet_key,
                "OMEGA_ALLOW_INSECURE_LOCAL": "false",
                "OMEGA_REGISTRY_DIR": str(self.tmp_dir),
                "DATABASE_URL": "",
            },
            clear=False,
        )
        self.env_patcher.start()

        self.old_vault = main_mod.vault
        self.old_registry = main_mod.registry
        self.old_db = main_mod.db

        main_mod.vault = BackendCredentialVault(
            store_path=self.tmp_dir / "vault.json",
            cipher=FernetCipherAdapter(self.fernet_key),
        )
        main_mod.registry = ModelRegistry(registry_dir=str(self.tmp_dir))
        main_mod.db = OmegaDatabase(database_url="", sqlite_path=self.tmp_dir / "omega_test.db")
        assert main_mod.db.run_migrations()

        self.client = TestClient(main_mod.app)
        self.headers = {
            "Authorization": f"Bearer {self.admin_token}",
            "X-Forwarded-Proto": "https",
        }

    def tearDown(self):
        main_mod.vault = self.old_vault
        main_mod.registry = self.old_registry
        main_mod.db = self.old_db
        self.env_patcher.stop()
        self.tmp.cleanup()

    def test_ready_probe_reports_sqlite_local_and_migrations(self):
        resp = self.client.get("/ready")
        self.assertEqual(resp.status_code, 200)
        body = resp.json()
        self.assertEqual(body["status"], "ready")
        self.assertEqual(body["database"]["engine"], "sqlite_local")
        self.assertFalse(body["database"]["postgres_connected"])
        self.assertIn("001_initial_schema", body["database"]["migrations"])
        self.assertIn("003_raw_import_events", body["database"]["migrations"])

    def test_public_dataset_ingest_cannot_self_assert_training_chronology(self):
        response = self.client.post(
            "/api/v1/datasets/ingest",
            headers=self.headers,
            json={
                "source_name": "UntrustedUpload",
                "source_version": "1.0",
                "matches": [
                    {
                        "provider": "ClaimedProvider",
                        "provider_match_id": "claimed-match-1",
                        "competition": "Premier League",
                        "season": "2026",
                        "home_team": "Arsenal",
                        "away_team": "Chelsea",
                        "match_status": "FT",
                        "kickoff_timestamp": "2026-06-01T15:00:00Z",
                        "ft_home": 2,
                        "ft_away": 1,
                        "source_observation_timestamp": "2026-06-01T10:00:00Z",
                        "result_availability_timestamp": "2026-06-01T17:02:00Z",
                    }
                ],
            },
        )
        self.assertEqual(response.status_code, 200)
        report = response.json()["truth_engine_report"]
        self.assertEqual(report["training_eligible"], 0)
        self.assertEqual(report["statistically_usable"], 1)

        # An untrusted upload also cannot attach a fabricated result to a
        # fixture previously observed by the trusted provider adapter.
        ingest_matches(
            main_mod.db,
            [
                RawMatchInput(
                    provider="API-Football v3",
                    provider_match_id="trusted-upcoming-1",
                    competition="Premier League",
                    season="2026",
                    home_team="Liverpool",
                    away_team="Arsenal",
                    match_status="NS",
                    kickoff_timestamp="2026-06-02T15:00:00Z",
                    source_observation_timestamp="2026-06-01T10:00:00Z",
                )
            ],
            trusted_server_observation=True,
        )
        forged_update = self.client.post(
            "/api/v1/datasets/ingest",
            headers=self.headers,
            json={
                "source_name": "UntrustedUpload",
                "matches": [
                    {
                        "provider": "API-Football v3",
                        "provider_match_id": "trusted-upcoming-1",
                        "competition": "Premier League",
                        "season": "2026",
                        "home_team": "Liverpool",
                        "away_team": "Arsenal",
                        "match_status": "FT",
                        "kickoff_timestamp": "2026-06-02T15:00:00Z",
                        "ft_home": 9,
                        "ft_away": 0,
                        "source_observation_timestamp": "2026-06-02T18:00:00Z",
                        "result_availability_timestamp": "2026-06-02T18:01:00Z",
                    }
                ],
            },
        )
        self.assertEqual(forged_update.status_code, 200)
        self.assertEqual(forged_update.json()["duplicate_count"], 1)
        canonical = main_mod.db.fetch_one(
            "SELECT ft_home, ft_away FROM canonical_matches WHERE provider = ? AND provider_match_id = ?",
            ("API-Football v3", "trusted-upcoming-1"),
        )
        self.assertIsNone(canonical["ft_home"])
        self.assertIsNone(canonical["ft_away"])

        train_response = self.client.post(
            "/api/v1/models/train",
            headers=self.headers,
            json={"model_name": "Must-Remain-Untrained"},
        )
        self.assertEqual(train_response.status_code, 400)
        self.assertIn("At least 20 chronologically ordered eligible matches", train_response.json()["detail"])

    def test_003_migration_downgrades_legacy_rows_once_and_backfills_raw_events(self):
        main_mod.db.execute(
            "INSERT INTO raw_imports (id, source_provider, source_record_id, source_version, payload_json, sha256_hash, retrieved_timestamp, source_observation_timestamp, validation_status, validation_errors) "
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            (
                "raw-legacy-1", "LegacyProvider", "legacy-1", "1.0", "{}",
                "legacy-hash-1", "2025-01-01T20:00:00Z", "2025-01-01T18:00:00Z",
                "VALIDATED", "",
            ),
        )
        main_mod.db.execute(
            "INSERT INTO canonical_matches (id, provider, provider_match_id, fingerprint, competition, season, home_team, away_team, kickoff_timestamp, kickoff_epoch, match_status, ft_home, ft_away, retrieved_timestamp, validation_status, chronology_status, data_provenance) "
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            (
                "cm-legacy-1", "LegacyProvider", "legacy-1", "home__vs__away__2025-01-01",
                "Test League", "2025", "Home", "Away", "2025-01-01T15:00:00Z",
                1735743600, "FT", 2, 1, "2025-01-01T20:00:00Z",
                "VALIDATED", "TRAINING_ELIGIBLE", "legacy import",
            ),
        )
        main_mod.db.execute(
            "DELETE FROM schema_migrations WHERE version = ?",
            ("003_raw_import_events",),
        )

        self.assertTrue(main_mod.db.run_migrations())
        migrated = main_mod.db.fetch_one(
            "SELECT chronology_status FROM canonical_matches WHERE id = ?",
            ("cm-legacy-1",),
        )
        self.assertEqual(migrated["chronology_status"], "STATISTICALLY_USABLE")
        legacy_event = main_mod.db.fetch_one(
            "SELECT result_availability_timestamp, trusted_server_observation FROM raw_import_events WHERE source_provider = ? AND source_record_id = ?",
            ("LegacyProvider", "legacy-1"),
        )
        self.assertIsNone(legacy_event["result_availability_timestamp"])
        self.assertEqual(legacy_event["trusted_server_observation"], 0)

        main_mod.db.execute(
            "INSERT INTO canonical_matches (id, provider, provider_match_id, fingerprint, competition, season, home_team, away_team, match_status, retrieved_timestamp, validation_status, chronology_status, data_provenance) "
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            (
                "cm-new-eligible", "TrustedProvider", "new-eligible", "new-fingerprint",
                "Test League", "2026", "Home", "Away", "FT", "2026-06-01T18:00:00Z",
                "VALIDATED", "TRAINING_ELIGIBLE", "trusted server observation",
            ),
        )
        self.assertTrue(main_mod.db.run_migrations())
        still_eligible = main_mod.db.fetch_one(
            "SELECT chronology_status FROM canonical_matches WHERE id = ?",
            ("cm-new-eligible",),
        )
        self.assertEqual(still_eligible["chronology_status"], "TRAINING_ELIGIBLE")

    def test_full_lifecycle_ingest_predict_settle_train_and_admin_overview(self):
        # 1. Ingest 800 synthetic historical matches (only inside temp test DB!)
        #    so the chronological holdout exceeds the 100-record promotion minimum,
        #    plus a date-only row, a duplicate, and an invalid negative-score row.
        matches = []
        teams = ["Arsenal", "Chelsea", "Liverpool", "ManCity", "Spurs", "Villa"]
        for i in range(800):
            kickoff = datetime(2024, 1, 1, 15, 0) + timedelta(days=i)
            kickoff_iso = kickoff.strftime("%Y-%m-%dT%H:%M:%SZ")
            observed_iso = (kickoff - timedelta(hours=5)).strftime("%Y-%m-%dT%H:%M:%SZ")
            result_iso = (kickoff + timedelta(hours=2)).strftime("%Y-%m-%dT%H:%M:%SZ")
            h = teams[i % len(teams)]
            a = teams[(i + 1) % len(teams)]
            matches.append(
                {
                    "provider": "API-Football v3",
                    "provider_match_id": f"fx-hist-{i}",
                    "competition": "Premier League",
                    "season": "2025",
                    "home_team": h,
                    "away_team": a,
                    "match_status": "FT",
                    "kickoff_timestamp": kickoff_iso,
                    "ft_home": 0 if i % 7 == 0 else (2 if i % 2 == 0 else 1),
                    "ft_away": 2 if i % 7 == 0 else (1 if i % 3 == 0 else 0),
                    "ht_home": 1 if i % 2 == 0 else 0,
                    "ht_away": 0,
                    "source_observation_timestamp": observed_iso,
                    "result_availability_timestamp": result_iso,
                }
            )
        # Date-only (no kickoff time) -> STATISTICALLY_USABLE, NEVER TRAINING_ELIGIBLE
        matches.append(
            {
                "provider": "Football-Data.co.uk",
                "provider_match_id": "fd-date-only-1",
                "competition": "Premier League",
                "season": "2025",
                "home_team": "Arsenal",
                "away_team": "Everton",
                "match_status": "FT",
                "match_date": "2025-03-10",
                "ft_home": 2,
                "ft_away": 0,
            }
        )
        # Cross-provider fingerprint duplicate of fx-hist-0
        matches.append(
            {
                "provider": "SecondProvider",
                "provider_match_id": "sp-dup-0",
                "competition": "Premier League",
                "season": "2025",
                "home_team": "Arsenal FC",
                "away_team": "Chelsea FC",
                "match_status": "FT",
                "kickoff_timestamp": "2024-01-01T15:00:00Z",
                "ft_home": 2,
                "ft_away": 1,
                "source_observation_timestamp": "2024-01-01T17:00:00Z",
            }
        )
        # Invalid negative score -> REJECTED
        matches.append(
            {
                "provider": "BadProvider",
                "provider_match_id": "bad-1",
                "competition": "Premier League",
                "season": "2025",
                "home_team": "Arsenal",
                "away_team": "Chelsea",
                "match_status": "FT",
                "kickoff_timestamp": "2025-04-01T15:00:00Z",
                "ft_home": -1,
                "ft_away": 0,
            }
        )
        # Upcoming match to predict and then reconcile & settle
        matches.append(
            {
                "provider": "API-Football v3",
                "provider_match_id": "fx-upcoming-1",
                "competition": "Premier League",
                "season": "2026",
                "home_team": "Arsenal",
                "away_team": "Chelsea",
                "match_status": "NS",
                "kickoff_timestamp": "2027-01-30T15:00:00Z",
                "source_observation_timestamp": "2026-12-30T10:00:00Z",
            }
        )

        # This test invokes the internal trusted-ingestion boundary directly.
        # Public /datasets/ingest callers cannot self-assert trusted timestamps.
        rep = ingest_matches(
            main_mod.db,
            [RawMatchInput(**row) for row in matches],
            trusted_server_observation=True,
        )
        self.assertEqual(rep.training_eligible, 800)
        self.assertEqual(rep.statistically_usable, 1)
        self.assertEqual(rep.imported_only, 1)
        self.assertEqual(rep.duplicates_skipped, 1)
        self.assertEqual(rep.rejected, 1)

        # 2. Check honest 9-family catalog before training
        cat_before = self.client.get("/api/v1/models/catalog", headers=self.headers).json()["catalog"]
        self.assertEqual(len(cat_before), 9)
        xgb = next(m for m in cat_before if m["name"] == "XGBoost")
        self.assertFalse(xgb["trained"])

        # 3. Train directly from DB TRAINING_ELIGIBLE rows (no samples passed in payload!)
        walk_forward_fixture = {
            "folds_executed": 3,
            "mean_brier": 0.20,
            "mean_log_loss": 0.90,
            "mean_ece": 0.10,
        }
        passing_metrics = EvaluationReport(120, 0.10, 0.20, 75.0, 0.05)
        with patch("app.main.walk_forward_evaluate", return_value=walk_forward_fixture), patch(
            "app.ml_pipeline.evaluate_artifact", return_value=passing_metrics
        ):
            train_resp = self.client.post(
                "/api/v1/models/train",
                headers=self.headers,
                json={"model_name": "Omega-E2E-DC"},
            )
        self.assertEqual(train_resp.status_code, 200)
        tbody = train_resp.json()
        self.assertEqual(tbody["status"], "Champion")
        self.assertGreaterEqual(tbody["walk_forward"]["folds_executed"], 2)
        self.assertTrue(0.0 <= tbody["brier_score"] <= 1.0)

        # 4. Generate multi-market predictions for upcoming match (strict aux gating)
        pred_resp = self.client.post(
            "/api/v1/predictions/generate",
            headers=self.headers,
            json={
                "fixture_id": "cm-API-Football v3-fx-upcoming-1",
                "competition": "Premier League",
                "home_team": "Arsenal",
                "away_team": "Chelsea",
                "kickoff_timestamp": "2027-01-30T15:00:00Z",
                "odds_home": 1.90,
                "odds_draw": 3.40,
                "odds_away": 4.20,
                "sample_count": 80,
                "persist": True,
                "include_monte_carlo": True,
            },
        )
        self.assertEqual(pred_resp.status_code, 200)
        pbody = pred_resp.json()
        self.assertGreater(pbody["persisted_count"], 15)
        self.assertEqual(len(pbody["skipped_markets"]), 5)  # 1H, Corners, Cards, Shots, SoT strictly blocked!
        self.assertIsNotNone(pbody["monte_carlo_summary"])
        markets_generated = {p["market"] for p in pbody["predictions"]}
        self.assertNotIn("Corners O/U", markets_generated)
        self.assertNotIn("Cards O/U", markets_generated)
        self.assertNotIn("Shots O/U", markets_generated)

        # Snapshot original Home Win probability to verify append-only preservation after settlement
        orig_preds = self.client.get("/api/v1/predictions", headers=self.headers).json()["predictions"]
        orig_home = next(p for p in orig_preds if p["market"] == "1X2" and p["selection"] == "Home Win")
        orig_prob = orig_home["probability"]

        # Re-running generate with persist=True must be idempotent (0 new duplicates)
        pred_dup = self.client.post(
            "/api/v1/predictions/generate",
            headers=self.headers,
            json={
                "fixture_id": "cm-API-Football v3-fx-upcoming-1",
                "competition": "Premier League",
                "home_team": "Arsenal",
                "away_team": "Chelsea",
                "sample_count": 80,
                "persist": True,
            },
        ).json()
        self.assertEqual(pred_dup["persisted_count"], 0)

        # 5. Reconcile match result (Arsenal 2 - 1 Chelsea)
        # Simulate a later result response observed by the trusted server provider adapter.
        ingest_matches(
            main_mod.db,
            [
                RawMatchInput(
                    provider="API-Football v3",
                    provider_match_id="fx-upcoming-1",
                    competition="Premier League",
                    season="2026",
                    home_team="Arsenal",
                    away_team="Chelsea",
                    match_status="FT",
                    kickoff_timestamp="2027-01-30T15:00:00Z",
                    ft_home=2,
                    ft_away=1,
                    source_observation_timestamp="2027-01-30T17:00:00Z",
                    result_availability_timestamp="2027-01-30T17:02:00Z",
                )
            ],
            trusted_server_observation=True,
        )
        evidence_events = main_mod.db.fetch_all(
            "SELECT source_observation_timestamp, result_availability_timestamp, trusted_server_observation "
            "FROM raw_import_events WHERE source_provider = ? AND source_record_id = ?",
            ("API-Football v3", "fx-upcoming-1"),
        )
        self.assertEqual(len(evidence_events), 2)
        initial_event = next(e for e in evidence_events if e["result_availability_timestamp"] is None)
        result_event = next(e for e in evidence_events if e["result_availability_timestamp"] is not None)
        self.assertEqual(initial_event["source_observation_timestamp"], "2026-12-30T10:00:00Z")
        self.assertEqual(result_event["source_observation_timestamp"], "2027-01-30T17:00:00Z")
        self.assertEqual(result_event["result_availability_timestamp"], "2027-01-30T17:02:00Z")
        self.assertEqual(result_event["trusted_server_observation"], 1)

        # 6. Automatic settlement pass & idempotency check
        s1 = self.client.post("/api/v1/settlements/run", headers=self.headers).json()
        self.assertGreater(s1["settled_count"], 15)
        self.assertGreater(s1["won_count"], 0)

        s2 = self.client.post("/api/v1/settlements/run", headers=self.headers).json()
        self.assertEqual(s2["settled_count"], 0)  # idempotent!

        # Verify original prediction probability was NOT overwritten
        after_preds = self.client.get("/api/v1/predictions?settlement_status=WON", headers=self.headers).json()["predictions"]
        after_home = next(p for p in after_preds if p["market"] == "1X2" and p["selection"] == "Home Win")
        self.assertEqual(after_home["probability"], orig_prob)
        self.assertEqual(after_home["payout_roi_unit"], 0.9)

        # 7. Admin overview reports real counts & ROI
        ov = self.client.get("/api/v1/admin/overview", headers=self.headers).json()
        self.assertEqual(ov["counts"]["raw_imported_records"], 804)
        self.assertEqual(ov["counts"]["validated_canonical_records"], 802)
        self.assertEqual(ov["counts"]["chronologically_eligible_training_records"], 801)
        self.assertIsNotNone(ov["roi_pct"])
        self.assertEqual(ov["last_training"]["status"], "Champion")

        # 8. Backup snapshot contains no secrets
        snap = self.client.get("/api/v1/admin/backup/snapshot", headers=self.headers).json()
        self.assertNotIn(self.admin_token, json.dumps(snap))
        self.assertNotIn(self.fernet_key, json.dumps(snap))

        # 9. Admin jobs (validate & provider_health)
        jval = self.client.post("/api/v1/admin/jobs/validate", headers=self.headers).json()
        self.assertEqual(jval["status"], "COMPLETED")
        jprov = self.client.post("/api/v1/admin/jobs/provider_health", headers=self.headers).json()
        self.assertEqual(jprov["status"], "SKIPPED")

    def test_multi_market_aux_unlock_and_settlement_rules(self):
        preds, skipped = generate_multi_market_predictions(
            fixture_id="fx-aux",
            competition="EPL",
            home_team="Home",
            away_team="Away",
            kickoff_timestamp="2026-06-01T15:00:00Z",
            home_xg=1.8,
            away_xg=1.1,
            model_id="m",
            model_version="v1",
            data_provenance="test",
            sample_count=25,
            aux=AuxiliaryStatsInput(
                ht_home_xg=0.8, ht_away_xg=0.5, ht_sample_count=10,
                corners_home_avg=5.5, corners_away_avg=4.2, corners_sample_count=10,
                cards_home_avg=2.1, cards_away_avg=2.3, cards_sample_count=10,
                shots_home_avg=13.0, shots_away_avg=10.5, shots_sample_count=10,
                sot_home_avg=4.5, sot_away_avg=3.5, sot_sample_count=10,
            ),
        )
        self.assertEqual(len(skipped), 0)
        mc = monte_carlo_1x2(1.8, 1.1)
        self.assertAlmostEqual(mc["home_win"] + mc["draw"] + mc["away_win"], 1.0, places=2)

        self.assertEqual(evaluate_selection("Draw No Bet", "Home DNB", 1, 1)[0], "PUSH")
        self.assertEqual(evaluate_selection("First-Half Goals", "1H Over 0.5 Goals", 2, 1, ht_home=1, ht_away=0)[0], "WON")
        self.assertEqual(evaluate_selection("Corners O/U", "Over 8.5 Corners", 0, 0, corners_total=10)[0], "WON")
        self.assertEqual(evaluate_selection("Cards O/U", "Over 3.5 Cards", 0, 0, cards_total=2)[0], "LOST")
        self.assertEqual(evaluate_selection("Asian Handicap", "Home -1.5", 3, 1)[0], "WON")

    def test_execution_lock_prevents_concurrent_duplicate_jobs(self):
        self.assertTrue(main_mod.db.acquire_lock("lock_settle", "worker-A", ttl_seconds=60))
        self.assertFalse(main_mod.db.acquire_lock("lock_settle", "worker-B", ttl_seconds=60))
        resp = self.client.post("/api/v1/admin/jobs/settle", headers=self.headers)
        self.assertEqual(resp.status_code, 409)
        main_mod.db.release_lock("lock_settle", "worker-A")
        self.assertTrue(main_mod.db.acquire_lock("lock_settle", "worker-B", ttl_seconds=60))

    def test_structured_log_redaction(self):
        raw = "Authorization: Bearer super_secret_tok postgresql://omega:topsecretpw@db.internal:5432/app x-apisports-key=mysecretkey123"
        redacted = redact_log_text(raw)
        self.assertNotIn("super_secret_tok", redacted)
        self.assertNotIn("topsecretpw", redacted)
        self.assertNotIn("mysecretkey123", redacted)
        self.assertIn("[REDACTED]", redacted)


    def test_db_backed_credential_vault_survives_restart(self):
        raw_secret = "af_live_secret_persistence_check_999"
        cipher = FernetCipherAdapter(self.fernet_key)
        vault1 = BackendCredentialVault(cipher=cipher, db=main_mod.db)
        st1 = vault1.save_credential(raw_secret)
        self.assertTrue(st1.configured)
        # Verify raw secret is NEVER stored in plaintext in database
        row = main_mod.db.get_provider_credential(BackendCredentialVault.PROVIDER_API_FOOTBALL)
        self.assertIsNotNone(row)
        self.assertNotIn(raw_secret, str(row))
        # Simulate fresh Cloud Run container restart with new vault instance (no JSON file)
        vault2 = BackendCredentialVault(store_path=self.tmp_dir / "nonexistent.json", cipher=cipher, db=main_mod.db)
        self.assertTrue(vault2.get_status().configured)
        self.assertEqual(vault2.get_decrypted_key(), raw_secret)
        self.assertTrue(vault2.remove_credential())
        self.assertFalse(vault2.get_status().configured)

    def test_postgres_boolean_helpers(self):
        pg = OmegaDatabase(database_url="postgresql://user:pass@localhost:5432/db")
        self.assertIs(pg.bool_param(True), True)
        self.assertIs(pg.bool_param(False), False)
        self.assertEqual(pg.bool_literal(True), "TRUE")
        self.assertEqual(pg.bool_literal(False), "FALSE")
        self.assertEqual(main_mod.db.bool_param(True), 1)
        self.assertEqual(main_mod.db.bool_param(False), 0)
        self.assertEqual(main_mod.db.bool_literal(True), "1")
        self.assertEqual(main_mod.db.bool_literal(False), "0")

    def test_public_competition_discovery_without_api_football_key(self):
        resp = self.client.get("/api/v1/providers/api-football/leagues", headers=self.headers)
        self.assertEqual(resp.status_code, 200)
        body = resp.json()
        self.assertGreater(body["count"], 0)
        self.assertEqual(body["leagues"][0]["_source"], "Public Fixture Sources")
        stored = main_mod.db.fetch_all(
            "SELECT provider, provider_league_id FROM competitions ORDER BY provider_league_id"
        )
        self.assertTrue(any(row["provider"] == "Public Fixture Sources" for row in stored))

    def test_scheduler_tick_and_honest_skipped_jobs(self):
        with patch.dict(os.environ, {"OMEGA_SCHEDULER_TOKEN": "sched_tok_secret_123"}):
            sched_headers = {"Authorization": "Bearer sched_tok_secret_123", "X-Forwarded-Proto": "https"}
            # Reject invalid token
            bad = self.client.post("/api/v1/admin/scheduler/tick", headers={"Authorization": "Bearer wrong", "X-Forwarded-Proto": "https"})
            self.assertEqual(bad.status_code, 403)
            async def _empty_public_fallback(**kwargs):
                return {
                    "response": [],
                    "paging": {"current": 1, "total": 1},
                    "errors": {},
                    "sources": {
                        "OpenLigaDB": {"status": "no_matching_fixtures", "count": 0},
                        "OpenFootball": {"status": "no_matching_fixtures", "count": 0},
                    },
                }

            # Without API-Football, scheduled sync attempts public fixture sources.
            with patch.object(main_mod, "fetch_public_fixtures", side_effect=_empty_public_fallback):
                sync_r = self.client.post("/api/v1/admin/scheduler/tick?job=sync_fixtures", headers=sched_headers)
                self.assertEqual(sync_r.status_code, 200)
                self.assertEqual(sync_r.json()["status"], "WARNING")
                full_r = self.client.post("/api/v1/admin/scheduler/tick", headers=sched_headers)
            self.assertEqual(full_r.status_code, 200)
            results = full_r.json()["results"]
            self.assertEqual(results["provider_health"]["status"], "SKIPPED")
            self.assertEqual(results["sync_fixtures"]["status"], "WARNING")
            self.assertEqual(results["generate_predictions"]["status"], "SKIPPED")
            self.assertEqual(results["settle"]["status"], "COMPLETED")
            self.assertEqual(results["evaluate_retrain"]["status"], "INSUFFICIENT_DATA")


    def test_provider_health_redacts_raw_key_on_failure(self):
        raw_key = "af_super_secret_raw_key_never_leak_777"
        main_mod.vault = BackendCredentialVault(
            cipher=FernetCipherAdapter(self.fernet_key),
            db=main_mod.db,
        )
        main_mod.vault.save_credential(raw_key)

        async def _fake_status(*args, **kwargs):
            return (False, f"Upstream error echoing {raw_key}", None, None, None)

        with patch.object(main_mod, "_probe_api_football_status", side_effect=_fake_status):
            resp = self.client.post("/api/v1/admin/jobs/provider_health", headers=self.headers)
        self.assertEqual(resp.status_code, 200)
        self.assertEqual(resp.json()["status"], "WARNING")
        self.assertNotIn(raw_key, resp.text)
        cred_row = main_mod.db.get_provider_credential(BackendCredentialVault.PROVIDER_API_FOOTBALL)
        self.assertIsNotNone(cred_row)
        self.assertNotIn(raw_key, str(cred_row.get("last_error_redacted", "")))
        jobs = main_mod.db.fetch_all("SELECT * FROM background_jobs")
        self.assertNotIn(raw_key, json.dumps(jobs))

    def test_sync_fixtures_uses_fetch_helper_and_ingests_cleanly(self):
        raw_key = "af_live_key_for_sync_test_888"
        main_mod.vault.save_credential(raw_key)
        main_mod.db.upsert_competition(
            "comp-af-39",
            "API-Football v3",
            "39",
            "england_premier_league",
            "Premier League",
            "England",
            "League",
            "2026",
        )
        main_mod.db.execute(
            "UPDATE competitions SET sync_enabled = ? WHERE id = ?",
            (main_mod.db.bool_param(True), "comp-af-39"),
        )

        fake_payload = {
            "response": [
                {
                    "fixture": {
                        "id": 999001,
                        "date": "2026-12-30T15:00:00Z",
                        "status": {"short": "NS"},
                    },
                    "league": {"name": "Premier League", "season": 2026},
                    "teams": {
                        "home": {"name": "Arsenal"},
                        "away": {"name": "Liverpool"},
                    },
                    "goals": {"home": None, "away": None},
                }
            ]
        }

        async def _fake_fetch(path, params=None):
            return (fake_payload, 99, 100)

        with patch.object(main_mod, "_fetch_api_football_json", side_effect=_fake_fetch):
            resp = self.client.post("/api/v1/admin/jobs/sync_fixtures", headers=self.headers)
        self.assertEqual(resp.status_code, 200)
        body = resp.json()
        self.assertEqual(body["status"], "COMPLETED")
        rows = main_mod.db.fetch_all("SELECT * FROM canonical_matches")
        self.assertIn("999001", json.dumps(rows))

    def test_https_enforced_on_authenticated_prediction_endpoints(self):
        plain_http_headers = {
            "Authorization": f"Bearer {self.admin_token}",
            "X-Forwarded-Proto": "http",
        }
        resp = self.client.get("/api/v1/predictions", headers=plain_http_headers)
        self.assertEqual(resp.status_code, 400)
        self.assertIn("HTTPS", resp.text)


if __name__ == "__main__":
    unittest.main()
