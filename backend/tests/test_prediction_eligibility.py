from datetime import datetime, timezone, timedelta
import unittest

from app.prediction_eligibility import validate_pre_match_fixture


class TestPreMatchPredictionEligibility(unittest.TestCase):
    def setUp(self):
        self.now = datetime(2026, 1, 1, 12, tzinfo=timezone.utc)
        self.fixture = {
            "kickoff_timestamp": "2026-01-01T18:00:00Z",
            "source_observation_timestamp": "2026-01-01T10:00:00Z",
            "match_status": "NS",
            "competition": "Premier League",
            "home_team": "Arsenal",
            "away_team": "Chelsea",
        }
        self.model_time = int((self.now - timedelta(days=5)).timestamp())

    def check(self, **overrides):
        row = dict(self.fixture)
        row.update(overrides)
        return validate_pre_match_fixture(
            row, generated_at_utc=self.now,
            requested_kickoff_timestamp=row["kickoff_timestamp"],
            requested_competition=row["competition"],
            requested_home_team=row["home_team"],
            requested_away_team=row["away_team"],
            model_trained_at_epoch=self.model_time,
        )

    def test_accepts_observed_upcoming_fixture_and_prior_model(self):
        self.assertTrue(self.check()[0])

    def test_rejects_missing_or_naive_source_observation(self):
        self.assertFalse(self.check(source_observation_timestamp=None)[0])
        self.assertFalse(self.check(source_observation_timestamp="2026-01-01T10:00:00")[0])

    def test_rejects_observation_at_or_after_generation(self):
        self.assertFalse(self.check(source_observation_timestamp="2026-01-01T12:00:00Z")[0])
        self.assertFalse(self.check(source_observation_timestamp="2026-01-01T13:00:00Z")[0])

    def test_rejects_generation_at_or_after_kickoff(self):
        self.assertFalse(validate_pre_match_fixture(
            dict(self.fixture, kickoff_timestamp="2026-01-01T12:00:00Z"),
            generated_at_utc=self.now,
            model_trained_at_epoch=self.model_time,
        )[0])

    def test_rejects_non_upcoming_status(self):
        self.assertFalse(self.check(match_status="FT")[0])

    def test_rejects_kickoff_mismatch(self):
        self.assertFalse(validate_pre_match_fixture(
            self.fixture, generated_at_utc=self.now,
            requested_kickoff_timestamp="2026-01-02T18:00:00Z",
            model_trained_at_epoch=self.model_time,
        )[0])

    def test_rejects_fixture_identity_mismatch(self):
        for field, value in (
            ("requested_competition", "La Liga"),
            ("requested_home_team", "Manchester City"),
            ("requested_away_team", "Liverpool"),
        ):
            self.assertFalse(validate_pre_match_fixture(
                self.fixture,
                generated_at_utc=self.now,
                requested_kickoff_timestamp=self.fixture["kickoff_timestamp"],
                requested_competition=value if field == "requested_competition" else "Premier League",
                requested_home_team=value if field == "requested_home_team" else "Arsenal",
                requested_away_team=value if field == "requested_away_team" else "Chelsea",
                model_trained_at_epoch=self.model_time,
            )[0])

    def test_rejects_model_trained_after_generation(self):
        future_model = int((self.now + timedelta(seconds=1)).timestamp())
        self.assertFalse(validate_pre_match_fixture(
            self.fixture, generated_at_utc=self.now,
            model_trained_at_epoch=future_model,
        )[0])

    def test_rejects_missing_model_training_timestamp(self):
        self.assertFalse(validate_pre_match_fixture(
            self.fixture, generated_at_utc=self.now,
            model_trained_at_epoch=None,
        )[0])


if __name__ == "__main__":
    unittest.main()
