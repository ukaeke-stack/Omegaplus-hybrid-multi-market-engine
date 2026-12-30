from datetime import date, datetime, timedelta, timezone
import unittest

from omegaplus_engine.data.feature_dataset import build_v2_feature_dataset
from omegaplus_engine.data.feature_temporal_evidence import FeatureTemporalEvidence
from omegaplus_engine.data.schema_v2 import CanonicalMatchV2


UTC = timezone.utc
BASE = datetime(2025, 1, 1, 12, tzinfo=UTC)


def record(match_id, day, home, away, hg, ag):
    kickoff = BASE + timedelta(days=day)
    return CanonicalMatchV2(
        match_id=match_id, competition_id="league-1",
        competition_name="League One", country="Test", season="2025",
        round=None, match_date=kickoff.date(), kickoff_utc=kickoff,
        date_precision="timestamp", home_team=home, away_team=away,
        home_goals=hg, away_goals=ag, source="provider",
        retrieved_at_utc=kickoff - timedelta(hours=2),
        upstream_source="provider", upstream_source_url="https://example.test",
        upstream_licence="test",
    )


def evidence(match_id, kickoff, observed_offset=-2, result_offset=3):
    return FeatureTemporalEvidence(
        source_observation_id=f"pre-{match_id}",
        result_observation_id=f"result-{match_id}",
        source_observed_at_utc=kickoff + timedelta(hours=observed_offset),
        result_available_at_utc=kickoff + timedelta(hours=result_offset),
    )


class TestFeatureDatasetTemporalEvidence(unittest.TestCase):
    def setUp(self):
        self.rows = [
            record("m1", 0, "A", "B", 2, 1),
            record("m2", 1, "B", "C", 0, 0),
            record("m3", 2, "A", "C", 1, 0),
        ]

    def test_evidence_is_mandatory_and_missing_targets_are_excluded(self):
        ev = {"m1": evidence("m1", self.rows[0].kickoff_utc)}
        result = build_v2_feature_dataset(self.rows, evidence_by_match=ev)
        self.assertEqual([x.match_id for x in result.examples], ["m1"])
        self.assertEqual(result.evidence_excluded, 2)

    def test_target_requires_pre_kickoff_snapshot_and_post_kickoff_result(self):
        bad_pre = evidence("m1", self.rows[0].kickoff_utc, observed_offset=0)
        bad_result = evidence("m2", self.rows[1].kickoff_utc, result_offset=0)
        ev = {"m1": bad_pre, "m2": bad_result}
        result = build_v2_feature_dataset(self.rows[:2], evidence_by_match=ev)
        self.assertEqual(result.examples, ())
        self.assertEqual(result.evidence_excluded, 2)

    def test_history_result_must_be_available_before_target_kickoff(self):
        ev = {
            "m1": evidence("m1", self.rows[0].kickoff_utc, result_offset=30),
            "m2": evidence("m2", self.rows[1].kickoff_utc),
            "m3": evidence("m3", self.rows[2].kickoff_utc),
        }
        result = build_v2_feature_dataset(self.rows, evidence_by_match=ev)
        m2 = next(x for x in result.examples if x.match_id == "m2")
        m3 = next(x for x in result.examples if x.match_id == "m3")
        self.assertEqual(m2.features["home_team"]["overall"]["matches"], 0)
        self.assertEqual(m3.features["home_team"]["overall"]["matches"], 1)
        self.assertGreater(result.unavailable_history_excluded, 0)

    def test_aware_timestamp_is_required(self):
        with self.assertRaisesRegex(ValueError, "timezone-aware"):
            FeatureTemporalEvidence(
                "pre", "result", datetime(2025, 1, 1),
                BASE + timedelta(hours=1),
            )


if __name__ == "__main__":
    unittest.main()
