# Bundled WFD historical source data

The Render backend image acquires and verifies the World Football Database
release **v1.0.0** during Docker build. The source archive is pinned to an
immutable Hugging Face revision and an independently recorded SHA-256 digest.

- Dataset: Matt Crawford, World Football Database
- DOI: https://doi.org/10.5281/zenodo.24420784
- Revision: `4ad335e69bb3b8abe2e01a563486a5c399f9e1dd`
- Archive SHA-256: `cdaa881c3e5816bc729d7e0f2050644899f4092f007099f55aa418ec11eaddb8`
- Declared dataset-level licence: CC BY 4.0
- Required attribution: Matt Crawford, World Football Database; DOI: 10.5281/zenodo.24420784

The archive is extracted to `/app/data/wfd/v1.0.0` inside the backend image.
The exact acquisition manifest is generated at build time as
`/app/data/wfd/v1.0.0/acquisition-manifest.json`.

## Important model-training restriction

The previous strict MODEL-12 audit successfully acquired and parsed the
canonical snapshot containing **114,465 records across 48 competitions and
341 competition-season groups**, but found **zero strict chronological
training-eligible records**. The dataset has date-only match dates and lacks
independently evidenced result-publication timestamps; retrieval time is not
publication-time evidence. The audit also records upstream row-level licence
strings that must be reviewed before training.

Therefore this build step only makes the verified raw source available. It
does not enable training from WFD, claim predictive accuracy, or treat the
dataset-level CC BY 4.0 declaration as overriding upstream row-level terms.
