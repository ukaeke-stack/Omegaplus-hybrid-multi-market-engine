#!/usr/bin/env python3
"""Acquire and verify the pinned World Football Database release at image build time.

The source archive is immutable by revision and SHA-256. This script only stages
raw source data; it does not approve records for model training.
"""
from __future__ import annotations

import csv
import hashlib
import json
import os
import tempfile
import urllib.request
import zipfile
from datetime import datetime, timezone
from pathlib import Path, PurePosixPath

DATASET_VERSION = "1.0.0"
SOURCE_REVISION = "4ad335e69bb3b8abe2e01a563486a5c399f9e1dd"
SOURCE_URL = (
    "https://huggingface.co/datasets/mattcrawford/world-football-match-results/"
    f"resolve/{SOURCE_REVISION}/wfd-match-results-v1.0.0.zip?download=true"
)
EXPECTED_SHA256 = "cdaa881c3e5816bc729d7e0f2050644899f4092f007099f55aa418ec11eaddb8"
EXPECTED_MEMBERS = {
    "README.md",
    "data/matches.csv",
    "data/competitions.csv",
    "data/teams.csv",
    "build-summary.json",
    "SHA256SUMS",
}
ROOT = Path(os.environ.get("OMEGA_DATA_DIR", "/app/data"))
DEST = ROOT / "wfd" / f"v{DATASET_VERSION}"


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def download_archive(path: Path) -> None:
    request = urllib.request.Request(
        SOURCE_URL,
        headers={"User-Agent": "OMEGAPLUS-HYBRID-WFD-Acquirer/1.0"},
    )
    with urllib.request.urlopen(request, timeout=90) as response, path.open("wb") as output:
        while True:
            chunk = response.read(1024 * 1024)
            if not chunk:
                break
            output.write(chunk)


def safe_member_path(name: str) -> PurePosixPath:
    member = PurePosixPath(name)
    if member.is_absolute() or ".." in member.parts or not member.parts:
        raise RuntimeError(f"Unsafe archive member path: {name!r}")
    return member


def main() -> None:
    DEST.mkdir(parents=True, exist_ok=True)
    archive_path = DEST / "wfd-match-results-v1.0.0.zip"
    if not archive_path.exists() or sha256_file(archive_path) != EXPECTED_SHA256:
        fd, temporary_name = tempfile.mkstemp(prefix="wfd-", suffix=".zip", dir=DEST)
        os.close(fd)
        temporary_path = Path(temporary_name)
        try:
            download_archive(temporary_path)
            actual = sha256_file(temporary_path)
            if actual != EXPECTED_SHA256:
                raise RuntimeError(
                    f"WFD archive checksum mismatch: expected {EXPECTED_SHA256}, got {actual}"
                )
            temporary_path.replace(archive_path)
        finally:
            temporary_path.unlink(missing_ok=True)

    if sha256_file(archive_path) != EXPECTED_SHA256:
        raise RuntimeError("WFD archive checksum verification failed after download.")

    with zipfile.ZipFile(archive_path) as archive:
        bad_member = archive.testzip()
        if bad_member:
            raise RuntimeError(f"WFD archive CRC check failed for {bad_member}")
        names = set(archive.namelist())
        missing = EXPECTED_MEMBERS - names
        if missing:
            raise RuntimeError(f"WFD archive is missing expected members: {sorted(missing)}")
        for name in sorted(EXPECTED_MEMBERS):
            relative = safe_member_path(name)
            target = DEST.joinpath(*relative.parts)
            target.parent.mkdir(parents=True, exist_ok=True)
            with archive.open(name) as source, target.open("wb") as output:
                while True:
                    chunk = source.read(1024 * 1024)
                    if not chunk:
                        break
                    output.write(chunk)

    matches_path = DEST / "data" / "matches.csv"
    with matches_path.open("r", encoding="utf-8-sig", newline="") as stream:
        record_count = sum(1 for _ in csv.DictReader(stream))

    manifest = {
        "dataset": "World Football Database",
        "dataset_version": DATASET_VERSION,
        "dataset_id": "mattcrawford/world-football-match-results",
        "doi": "10.5281/zenodo.24420784",
        "source_revision": SOURCE_REVISION,
        "source_url": SOURCE_URL,
        "archive_sha256": EXPECTED_SHA256,
        "archive_file": archive_path.name,
        "raw_match_rows": record_count,
        "retrieved_at_utc": datetime.now(timezone.utc).isoformat(),
        "dataset_license": "CC BY 4.0 (declared dataset-level licence; inspect upstream row-level terms)",
        "required_attribution": "Matt Crawford, World Football Database; DOI: 10.5281/zenodo.24420784",
        "processing_status": "raw_source_extracted_training_not_approved",
        "training_eligible_records": 0,
        "training_blocker": (
            "The existing strict audit found no independently evidenced result-publication "
            "timestamps and no reliable kickoff timestamps for these date-only records."
        ),
    }
    (DEST / "acquisition-manifest.json").write_text(
        json.dumps(manifest, indent=2, sort_keys=True) + "\n",
        encoding="utf-8",
    )
    print(
        "WFD source verified: "
        f"{record_count} raw match rows; SHA-256 {EXPECTED_SHA256}; "
        "training remains disabled pending temporal-evidence and licence review."
    )


if __name__ == "__main__":
    main()
