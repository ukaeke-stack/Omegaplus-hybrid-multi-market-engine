from datetime import datetime, timezone
import unittest

from app.training_eligibility import canonical_row_is_trainable


class TestCanonicalTrainingRowEligibility(unittest.TestCase):
    def setUp(self):
        self.cutoff = datetime(2026, 1, 1, tzinfo=timezone.utc)
        self.row = {
            "kickoff_timestamp": "2025-12-01T15:00:00Z",
            "source_observation_timestamp": "2025-12-01T10:00:00Z",
            "result_availability_timestamp": "2025-12-01T17:00:00Z",
        }

    def test_accepts_complete_strict_chronology(self):
        self.assertTrue(canonical_row_is_trainable(self.row, training_cutoff_utc=self.cutoff))

    def test_rejects_missing_observation_or_result_time(self):
        for field in ("source_observation_timestamp", "result_availability_timestamp"):
            row = dict(self.row)
            row[field] = None
            self.assertFalse(canonical_row_is_trainable(row, training_cutoff_utc=self.cutoff))

    def test_rejects_observation_at_or_after_kickoff(self):
        for value in ("2025-12-01T15:00:00Z", "2025-12-01T16:00:00Z"):
            row = dict(self.row, source_observation_timestamp=value)
            self.assertFalse(canonical_row_is_trainable(row, training_cutoff_utc=self.cutoff))

    def test_rejects_result_at_or_before_kickoff(self):
        for value in ("2025-12-01T15:00:00Z", "2025-12-01T14:59:00Z"):
            row = dict(self.row, result_availability_timestamp=value)
            self.assertFalse(canonical_row_is_trainable(row, training_cutoff_utc=self.cutoff))

    def test_rejects_result_not_yet_available_at_fit_cutoff(self):
        row = dict(self.row, result_availability_timestamp="2026-01-01T00:00:00Z")
        self.assertFalse(canonical_row_is_trainable(row, training_cutoff_utc=self.cutoff))

    def test_rejects_naive_or_malformed_timestamps(self):
        for value in ("2025-12-01 10:00:00", "not-a-time", ""):
            row = dict(self.row, source_observation_timestamp=value)
            self.assertFalse(canonical_row_is_trainable(row, training_cutoff_utc=self.cutoff))

    def test_requires_aware_fit_cutoff(self):
        with self.assertRaisesRegex(ValueError, "timezone-aware"):
            canonical_row_is_trainable(self.row, training_cutoff_utc=datetime(2026, 1, 1))


if __name__ == "__main__":
    unittest.main()
