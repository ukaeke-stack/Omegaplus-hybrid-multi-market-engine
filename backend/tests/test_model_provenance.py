from datetime import datetime, timezone
import unittest

from app.model_provenance import (
    build_training_lineage, encode_training_lineage, prediction_provenance,
)


class TestModelProvenance(unittest.TestCase):
    def setUp(self):
        self.rows = [{
            "id": "m-1",
            "kickoff_timestamp": "2025-12-01T12:00:00Z",
            "source_observation_timestamp": "2025-12-01T09:00:00Z",
            "result_availability_timestamp": "2025-12-01T14:00:00Z",
            "home_team": "Arsenal",
            "away_team": "Chelsea",
            "ft_home": 2,
            "ft_away": 1,
            "competition": "Premier League",
        }]
        self.cutoff = datetime(2026, 1, 1, tzinfo=timezone.utc)

    def test_dataset_digest_is_deterministic_and_changes_with_source_rows(self):
        first = build_training_lineage(self.rows, training_cutoff_utc=self.cutoff)
        same = build_training_lineage(self.rows, training_cutoff_utc=self.cutoff)
        changed = [dict(self.rows[0], ft_home=3)]
        self.assertEqual(first["dataset_sha256"], same["dataset_sha256"])
        self.assertNotEqual(first["dataset_sha256"], build_training_lineage(changed, training_cutoff_utc=self.cutoff)["dataset_sha256"])
        self.assertEqual(first["dataset_rows"], 1)
        second_row = dict(self.rows[0], id="m-2", kickoff_timestamp="2025-12-02T12:00:00Z")
        forward = build_training_lineage([self.rows[0], second_row], training_cutoff_utc=self.cutoff)
        reverse = build_training_lineage([second_row, self.rows[0]], training_cutoff_utc=self.cutoff)
        self.assertEqual(forward["dataset_sha256"], reverse["dataset_sha256"])

    def test_prediction_provenance_requires_valid_training_lineage(self):
        lineage = build_training_lineage(self.rows, training_cutoff_utc=self.cutoff)
        encoded = encode_training_lineage(lineage, rho=0.0, walk_forward_folds=3)
        provenance = prediction_provenance(encoded, source="Production Champion")
        self.assertIn(lineage["dataset_sha256"], provenance)
        self.assertIn("training_rows=1", provenance)

    def test_legacy_or_invalid_notes_fail_closed(self):
        for notes in (None, "", "rho=0.1", "{}", '{"schema":"wrong"}'):
            with self.assertRaises(ValueError):
                prediction_provenance(notes, source="test")

    def test_empty_dataset_is_rejected(self):
        with self.assertRaises(ValueError):
            build_training_lineage([], training_cutoff_utc=self.cutoff)


if __name__ == "__main__":
    unittest.main()
