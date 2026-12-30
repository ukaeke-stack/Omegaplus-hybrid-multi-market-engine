import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch

from app.ml_pipeline import (
    EvaluationReport,
    MatchSample,
    ModelArtifact,
    ModelRegistry,
    build_model_catalog_status,
    compute_brier,
    compute_ece,
    compute_log_loss,
    evaluate_artifact,
    evaluate_multiclass_probabilities,
    fit_dixon_coles_rho,
    fit_elo_and_poisson,
    fit_league_goal_baselines,
    fit_home_away_team_strengths,
    predict_expected_goals,
    has_temporal_leakage,
    predict_1x2_probs,
    split_chronologically,
    should_promote,
    walk_forward_evaluate,
)


def _synthetic_matches(n: int = 120):
    teams = ["TeamA", "TeamB", "TeamC", "TeamD", "TeamE", "TeamF"]
    samples = []
    base = 1_700_000_000
    for i in range(n):
        h = teams[i % len(teams)]
        a = teams[(i + 1) % len(teams)]
        hg = 2 if i % 3 == 0 else (1 if i % 2 == 0 else 0)
        ag = 2 if i % 7 == 0 else (1 if i % 4 == 0 else 0)
        samples.append(
            MatchSample(
                match_id=f"m-{i}",
                kickoff_epoch=base + i * 86_400,
                home_team=h,
                away_team=a,
                home_goals=hg,
                away_goals=ag,
                league="TestLeague",
            )
        )
    return samples


class TestMlPipeline(unittest.TestCase):
    def test_chronological_split_has_no_leakage(self):
        samples = list(reversed(_synthetic_matches(100)))
        train, val, test = split_chronologically(samples)
        self.assertEqual(len(train), 70)
        self.assertEqual(len(val), 15)
        self.assertEqual(len(test), 15)
        self.assertFalse(has_temporal_leakage(train, val, test))

    def test_simultaneous_kickoffs_never_cross_chronological_partitions(self):
        samples = []
        for day in range(30):
            for slot in range(2):
                samples.append(
                    MatchSample(
                        match_id=f"same-time-{day}-{slot}",
                        kickoff_epoch=1_700_000_000 + day * 86_400,
                        home_team=f"Home-{slot}",
                        away_team=f"Away-{slot}",
                        home_goals=1,
                        away_goals=0,
                        league="SameKickoffLeague",
                    )
                )
        train, val, test = split_chronologically(samples)
        self.assertFalse(has_temporal_leakage(train, val, test))
        for partition in (train, val, test):
            self.assertEqual(len(partition) % 2, 0)
        train_epochs = {m.kickoff_epoch for m in train}
        val_epochs = {m.kickoff_epoch for m in val}
        test_epochs = {m.kickoff_epoch for m in test}
        self.assertFalse(train_epochs & val_epochs)
        self.assertFalse(val_epochs & test_epochs)
        self.assertFalse(train_epochs & test_epochs)

    def test_temporal_leakage_rejects_equal_kickoff_boundary(self):
        samples = _synthetic_matches(3)
        train = [samples[0]]
        val = [samples[0], samples[1]]
        test = [samples[2]]
        self.assertTrue(has_temporal_leakage(train, val, test))

    def test_predict_probabilities_sum_to_one(self):
        ph, pd, pa = predict_1x2_probs(1.6, 1.1)
        self.assertAlmostEqual(ph + pd + pa, 1.0, places=5)
        self.assertGreater(ph, pa)

    def test_metrics_ranges(self):
        probs = [0.8, 0.2, 0.6, 0.4]
        outcomes = [1, 0, 1, 0]
        self.assertGreaterEqual(compute_brier(probs, outcomes), 0.0)
        self.assertLessEqual(compute_brier(probs, outcomes), 1.0)
        self.assertGreater(compute_log_loss(probs, outcomes), 0.0)
        self.assertGreaterEqual(compute_ece(probs, outcomes), 0.0)

    def test_rho_grid_search_scores_home_draw_away_classes(self):
        samples = _synthetic_matches(40)
        _, attack, defense, avg_home, avg_away = fit_elo_and_poisson(samples)
        with patch(
            "app.ml_pipeline.evaluate_multiclass_probabilities",
            return_value=SimpleNamespace(log_loss=0.5),
        ) as score:
            fit_dixon_coles_rho(samples, attack, defense, avg_home, avg_away)
        self.assertEqual(score.call_count, 26)
        outcomes = score.call_args_list[0].args[1]
        self.assertEqual(set(outcomes), {0, 1, 2})

    def test_walk_forward_does_not_count_tiny_holdout_folds(self):
        result = walk_forward_evaluate(_synthetic_matches(31), folds=3)
        self.assertEqual(result["folds_executed"], 0)
        self.assertIsNone(result["mean_brier"])

    def test_competition_goal_baselines_and_team_strengths_are_isolated(self):
        samples = []
        for league, home_goals, away_goals in [
            ("League A", 1, 0),
            ("League B", 3, 2),
        ]:
            for i in range(60):
                samples.append(
                    MatchSample(
                        match_id=f"{league}-{i}",
                        kickoff_epoch=1_700_000_000 + i * 86_400,
                        home_team="Club One" if i % 2 == 0 else "Club Two",
                        away_team="Club Two" if i % 2 == 0 else "Club One",
                        home_goals=home_goals,
                        away_goals=away_goals,
                        league=league,
                    )
                )

        _, attack, defense, avg_home, avg_away = fit_elo_and_poisson(samples)
        baselines = fit_league_goal_baselines(samples)
        self.assertGreater(baselines["League B"]["home"], baselines["League A"]["home"])
        self.assertEqual(baselines["League A"]["matches"], 60)
        self.assertEqual(baselines["League B"]["matches"], 60)
        self.assertIn("league a::club one", attack)
        self.assertIn("league b::club one", attack)
        self.assertNotEqual(attack["league a::club one"], attack["league b::club one"])

        artifact = ModelArtifact(
            version_id="league-test",
            model_name="League-Isolated",
            family="Poisson-DixonColes",
            trained_at_epoch=1_700_000_000,
            train_size=len(samples),
            val_size=0,
            test_size=0,
            home_advantage_elo=65.0,
            rho_dixon_coles=-0.11,
            league_avg_home_goals=avg_home,
            league_avg_away_goals=avg_away,
            league_goal_rates=baselines,
            team_attack=attack,
            team_defense=defense,
            team_elo={},
            test_metrics=EvaluationReport(0, 0.0, 0.0, 0.0, 0.0),
            status="Challenger",
        )
        league_a_xg = predict_expected_goals(artifact, "League A", "Club One", "Club Two")
        league_b_xg = predict_expected_goals(artifact, "League B", "Club One", "Club Two")
        self.assertGreater(league_b_xg[0], league_a_xg[0])
        self.assertGreater(league_b_xg[1], league_a_xg[1])
        with self.assertRaises(ValueError):
            predict_expected_goals(artifact, "Unseen League", "Club One", "Club Two")

        sparse_samples = samples[:20]
        _, sparse_attack, sparse_defense, sparse_home, sparse_away = fit_elo_and_poisson(sparse_samples)
        sparse_artifact = ModelArtifact(
            version_id="sparse-league-test",
            model_name="Sparse-League",
            family="Poisson-DixonColes",
            trained_at_epoch=1_700_000_000,
            train_size=len(sparse_samples),
            val_size=0,
            test_size=0,
            home_advantage_elo=65.0,
            rho_dixon_coles=-0.11,
            league_avg_home_goals=sparse_home,
            league_avg_away_goals=sparse_away,
            league_goal_rates=fit_league_goal_baselines(sparse_samples),
            team_attack=sparse_attack,
            team_defense=sparse_defense,
            team_elo={},
            test_metrics=EvaluationReport(0, 0.0, 0.0, 0.0, 0.0),
            status="Challenger",
        )
        with self.assertRaisesRegex(ValueError, "30 are required"):
            predict_expected_goals(sparse_artifact, "League A", "Club One", "Club Two")

    def test_venue_specific_strengths_are_competition_scoped_and_bounded(self):
        samples = []
        base = 1_700_000_000
        for i in range(40):
            samples.append(
                MatchSample(
                    match_id=f"venue-a-{i}",
                    kickoff_epoch=base + i * 86_400,
                    home_team="North FC",
                    away_team="South FC",
                    home_goals=3 if i >= 20 else 2,
                    away_goals=0,
                    league="Premier Example",
                )
            )
            samples.append(
                MatchSample(
                    match_id=f"venue-b-{i}",
                    kickoff_epoch=base + i * 86_400 + 1,
                    home_team="South FC",
                    away_team="North FC",
                    home_goals=1,
                    away_goals=0 if i >= 20 else 1,
                    league="Premier Example",
                )
            )
        rates = fit_league_goal_baselines(samples)
        home_attack, away_attack, home_defense, away_defense = fit_home_away_team_strengths(samples, rates)
        north = "premier example::north fc"
        south = "premier example::south fc"
        for strengths in (home_attack, away_attack, home_defense, away_defense):
            self.assertIn(north, strengths)
            self.assertIn(south, strengths)
            self.assertTrue(all(0.35 <= value <= 2.5 for value in strengths.values()))
        self.assertNotEqual(home_attack[north], away_attack[north])

        _, aggregate_attack, aggregate_defense, avg_home, avg_away = fit_elo_and_poisson(samples)
        artifact = ModelArtifact(
            version_id="venue-strength-test",
            model_name="Venue-Strength-Test",
            family="Poisson-DixonColes",
            trained_at_epoch=base + 40 * 86_400,
            train_size=len(samples),
            val_size=0,
            test_size=0,
            home_advantage_elo=65.0,
            rho_dixon_coles=-0.11,
            league_avg_home_goals=avg_home,
            league_avg_away_goals=avg_away,
            league_goal_rates=rates,
            team_attack=aggregate_attack,
            team_defense=aggregate_defense,
            team_elo={},
            test_metrics=EvaluationReport(0, 0.0, 0.0, 0.0, 0.0),
            status="Challenger",
            team_home_attack=home_attack,
            team_away_attack=away_attack,
            team_home_defense=home_defense,
            team_away_defense=away_defense,
        )
        predicted_home, predicted_away = predict_expected_goals(
            artifact, "Premier Example", "North FC", "South FC"
        )
        self.assertAlmostEqual(
            predicted_home,
            max(0.25, rates["Premier Example"]["home"] * home_attack[north] * away_defense[south]),
        )
        self.assertAlmostEqual(
            predicted_away,
            max(0.25, rates["Premier Example"]["away"] * away_attack[south] * home_defense[north]),
        )

    def test_registry_fits_rho_on_training_partition_only(self):
        with tempfile.TemporaryDirectory() as tmp:
            reg = ModelRegistry(registry_dir=tmp)
            with patch("app.ml_pipeline.fit_dixon_coles_rho", return_value=-0.07) as fit_rho:
                artifact = reg.train_and_register(
                    _synthetic_matches(800),
                    model_name="No-Future-Rho-Leakage",
                    rho=0.42,
                )
            fit_rho.assert_called_once()
            fitted_rows = fit_rho.call_args.args[0]
            self.assertEqual(len(fitted_rows), 560)
            self.assertEqual(artifact.rho_dixon_coles, -0.07)
            self.assertNotEqual(artifact.rho_dixon_coles, 0.42)
            self.assertEqual(artifact.status, "Challenger")
            self.assertEqual(artifact.family, "Poisson-DixonColes")

    def test_1x2_metrics_score_home_draw_and_away_as_three_classes(self):
        report = evaluate_multiclass_probabilities(
            [
                (0.80, 0.10, 0.10),
                (0.20, 0.70, 0.10),
                (0.10, 0.20, 0.70),
            ],
            [0, 1, 2],
        )
        self.assertEqual(report.sample_size, 3)
        self.assertEqual(report.accuracy, 100.0)
        self.assertAlmostEqual(report.brier_score, 0.0567, places=4)
        self.assertGreater(report.log_loss, 0.0)
        self.assertGreaterEqual(report.ece, 0.0)
        self.assertLessEqual(report.ece, 1.0)

    def test_1x2_metrics_reject_invalid_probability_rows(self):
        with self.assertRaises(ValueError):
            evaluate_multiclass_probabilities([(0.6, 0.3, 0.3)], [0])
        with self.assertRaises(ValueError):
            evaluate_multiclass_probabilities([(0.6, 0.4, 0.0)], [3])

    def test_challenger_and_incumbent_use_identical_holdout(self):
        with tempfile.TemporaryDirectory() as tmp:
            reg = ModelRegistry(registry_dir=tmp)
            passing_metrics = EvaluationReport(150, 0.10, 0.20, 75.0, 0.05)
            with patch("app.ml_pipeline.evaluate_artifact", return_value=passing_metrics):
                first = reg.train_and_register(
                    _synthetic_matches(800), model_name="Incumbent", walk_forward_folds=3,
                    walk_forward_report={"mean_brier": 0.20, "mean_log_loss": 0.90, "mean_ece": 0.10}
                )
            self.assertEqual(first.status, "Champion")
            with patch("app.ml_pipeline.evaluate_artifact", return_value=passing_metrics) as evaluate:
                reg.train_and_register(
                    _synthetic_matches(900), model_name="Challenger", walk_forward_folds=3,
                    walk_forward_report={"mean_brier": 0.20, "mean_log_loss": 0.90, "mean_ece": 0.10}
                )
            self.assertEqual(evaluate.call_count, 2)
            challenger_holdout = evaluate.call_args_list[0].args[1]
            incumbent_holdout = evaluate.call_args_list[1].args[1]
            self.assertEqual(challenger_holdout, incumbent_holdout)
            self.assertEqual(len(challenger_holdout), 135)

    def test_hybrid_artifact_does_not_claim_dynamic_elo_prediction(self):
        catalog = {
            row["name"]: row
            for row in build_model_catalog_status({"DixonColes", "Poisson"})
        }
        self.assertTrue(catalog["Poisson"]["trained"])
        self.assertTrue(catalog["Dixon-Coles"]["trained"])
        self.assertFalse(catalog["Dynamic Elo"]["trained"])

    def test_promotion_requires_100_unseen_holdout_records(self):
        small = SimpleNamespace(sample_size=99, brier_score=0.1, log_loss=0.2, ece=0.05)
        enough = SimpleNamespace(sample_size=100, brier_score=0.1, log_loss=0.2, ece=0.05)
        weak = SimpleNamespace(sample_size=100, brier_score=0.40, log_loss=1.20, ece=0.30)
        self.assertFalse(should_promote(None, small))
        self.assertTrue(should_promote(None, enough))
        self.assertFalse(should_promote(None, weak))

    def test_registry_rejects_poor_walk_forward_quality_even_with_three_folds(self):
        with tempfile.TemporaryDirectory() as tmp:
            reg = ModelRegistry(registry_dir=tmp)
            artifact = reg.train_and_register(
                _synthetic_matches(800),
                model_name="Poor-Walk-Forward-Quality",
                walk_forward_folds=3,
                walk_forward_report={"mean_brier": 0.40, "mean_log_loss": 1.20, "mean_ece": 0.30},
            )
            self.assertEqual(artifact.status, "Challenger")
            self.assertIsNone(reg.get_champion())

    def test_registry_rejects_single_kickoff_training_dataset(self):
        samples = _synthetic_matches(40)
        same_kickoff = [
            MatchSample(
                match_id=sample.match_id,
                kickoff_epoch=1_700_000_000,
                home_team=sample.home_team,
                away_team=sample.away_team,
                home_goals=sample.home_goals,
                away_goals=sample.away_goals,
                league=sample.league,
            )
            for sample in samples
        ]
        with tempfile.TemporaryDirectory() as tmp:
            reg = ModelRegistry(registry_dir=tmp)
            with self.assertRaisesRegex(ValueError, "three distinct kickoff-time groups"):
                reg.train_and_register(same_kickoff, model_name="No-Holdout-Time-Groups")

    def test_registry_never_promotes_without_three_walk_forward_folds(self):
        with tempfile.TemporaryDirectory() as tmp:
            reg = ModelRegistry(registry_dir=tmp)
            artifact = reg.train_and_register(
                _synthetic_matches(800),
                model_name="No-Walk-Forward-Evidence",
                walk_forward_folds=2,
            )
            self.assertEqual(artifact.status, "Challenger")
            self.assertIsNone(reg.get_champion())

    def test_registry_train_and_rollback(self):
        with tempfile.TemporaryDirectory() as tmp:
            reg = ModelRegistry(registry_dir=tmp)
            passing_metrics = EvaluationReport(150, 0.10, 0.20, 75.0, 0.05)
            with patch("app.ml_pipeline.evaluate_artifact", return_value=passing_metrics):
                first = reg.train_and_register(
                    _synthetic_matches(800), model_name="Model-v1", walk_forward_folds=3,
                    walk_forward_report={"mean_brier": 0.20, "mean_log_loss": 0.90, "mean_ece": 0.10}
                )
                self.assertEqual(first.status, "Champion")
                second = reg.train_and_register(
                    _synthetic_matches(900), model_name="Model-v2", walk_forward_folds=3,
                    walk_forward_report={"mean_brier": 0.20, "mean_log_loss": 0.90, "mean_ece": 0.10}
                )
            self.assertIn(second.status, {"Champion", "Challenger"})
            self.assertTrue(reg.rollback_to(first.version_id))
            champ = reg.get_champion()
            self.assertIsNotNone(champ)
            self.assertEqual(champ.version_id, first.version_id)
            self.assertGreaterEqual(len(reg.list_jobs()), 2)
            self.assertGreaterEqual(len(reg.list_audit()), 2)


if __name__ == "__main__":
    unittest.main()
