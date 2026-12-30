# Integrated OMEGAPLUS football engine source

This directory contains the reusable Python engine package transferred from
`ukaeke-stack/omegaplus-hybrid-multimarket-engine` at source branch `main`.

- Source repository: https://github.com/ukaeke-stack/omegaplus-hybrid-multimarket-engine
- Source package: `src/omegaplus_engine/`
- Source tree commit: `5b2dab414d6df1d31b3279cee541466972f00965`
- Destination path: `backend/omegaplus_engine/`

The package transfer does not imply that historical datasets were committed to
the source Git tree, that WFD rows are training-eligible, or that any model has
been trained or approved. The package's provenance, date-precision, licensing,
and chronological-validation controls must remain in force.

The package is included in the backend Docker image. Individual workers and API
routes still require explicit integration and execution tests before they can be
described as operational.
