import csv
import json

import pytest

from scripts.import_wfd_canonical import as_int, import_csv


COLUMNS = [
    "match_id",
    "competition_id",
    "competition_name",
    "country",
    "season",
    "round",
    "date",
    "home_team",
    "away_team",
    "home_goals",
    "away_goals",
    "ht_home_goals",
    "ht_away_goals",
    "pen_home",
    "pen_away",
    "notes",
    "upstream_source",
    "upstream_source_url",
    "upstream_licence",
]


def make_source_tree(tmp_path, rows):
    release_dir = tmp_path / "wfd" / "v1.0.0"
    data_dir = release_dir / "data"
    data_dir.mkdir(parents=True)
    csv_path = data_dir / "matches.csv"
    with csv_path.open("w", newline="", encoding="utf-8") as stream:
        writer = csv.DictWriter(stream, fieldnames=COLUMNS)
        writer.writeheader()
        writer.writerows(rows)
    (release_dir / "acquisition-manifest.json").write_text(
        json.dumps({
            "retrieved_at_utc": "2026-12-30T10:00:00+00:00",
            "archive_sha256": "test-sha256"
        }),
        encoding="utf-8",
    )
    return csv_path


def sample_row(match_id):
    return {
        "match_id": match_id,
        "competition_id": "eng-premier-league",
        "competition_name": "Premier League",
        "country": "England",
        "season": "2024/2025",
        "round": "1",
        "date": "2024-08-16",
        "home_team": "Manchester United",
        "away_team": "Fulham",
        "home_goals": "1",
        "away_goals": "0",
        "ht_home_goals": "0",
        "ht_away_goals": "0",
        "pen_home": "",
        "pen_away": "",
        "notes": "",
        "upstream_source": "example-source",
        "upstream_source_url": "https://example.test/match/1",
        "upstream_licence": "CC BY 4.0",
    }


def test_wfd_dry_run_counts_rows_without_connecting_to_database(tmp_path):
    csv_path = make_source_tree(tmp_path, [sample_row("m-1"), sample_row("m-2")])

    result = import_csv(csv_path, "postgresql://not-used:secret@127.0.0.1/unused", dry_run=True)

    assert result == {
        "csv_rows_seen": 2,
        "raw_rows_inserted": 0,
        "canonical_rows_inserted": 0,
        "training_eligible_rows_added": 0,
    }


def test_wfd_importer_rejects_missing_required_columns(tmp_path):
    csv_path = make_source_tree(tmp_path, [sample_row("m-1")])
    with csv_path.open("w", newline="", encoding="utf-8") as stream:
        writer = csv.writer(stream)
        writer.writerow(["match_id", "competition_name"])
        writer.writerow(["m-1", "Premier League"])

    with pytest.raises(ValueError, match="missing columns"):
        import_csv(csv_path, "postgresql://not-used:secret@127.0.0.1/unused", dry_run=True)


def test_as_int_does_not_invent_missing_goal_values():
    assert as_int("2") == 2
    assert as_int("") is None
    assert as_int("unknown") is None
    assert as_int("-1") is None
