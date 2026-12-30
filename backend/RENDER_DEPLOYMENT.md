# Render deployment and operations notes

## Service layout

- Docker web service: FastAPI backend from `backend/Dockerfile`.
- PostgreSQL: persistent relational records for predictions, settlements, provider credentials, audit logs and bookings.
- Health check: `/ready`.
- The integrated Python engine package is copied into the image at `backend/omegaplus_engine/`.

## Generated and user-supplied configuration

Render generates `OMEGA_BACKEND_TOKEN` and `CREDENTIAL_ENC_KEY`. Keep both in Render's secret environment. Copy the generated backend token into the Android Admin Console together with the deployed HTTPS service URL.

The API-Football key is entered through the app's backend credential flow and stored encrypted by the backend. Never put it in Android source, Gradle files, GitHub, or this Blueprint.

SportyBet uses the existing non-staking public share-slip API flow from the prior OMEGAPLUS app. `SPORTYBET_DIRECT_API_ENABLED=true` enables the restored direct Nigeria API flow; `SPORTYBET_API_BASE_URL` configures the upstream base URL. This is a public share-slip integration, not partner authorization or customer-account access. The backend revalidates live fixture, market and outcome IDs before sending a share request. It does not log into a customer account, place wagers, or bypass WAF challenges. If SportyBet returns a challenge or restriction from Render's network, the app reports the upstream restriction and no code is fabricated.

## Free preview limits

The current Blueprint uses Free plans to avoid initiating paid resources without the owner's approval. This is suitable only for initial deployment smoke tests:

- Free Render Postgres expires 30 days after creation and has no managed backups.
- Free web services spin down after inactivity and have ephemeral filesystems.
- The model registry directory at `/data/registry` is not durable on a Free web service.

Before production use, upgrade the database and web service to suitable paid plans. Attach a persistent disk mounted at `/data` if model artifact files must survive deploys and restarts, or migrate model artifacts to durable object storage. Do not claim model artifacts are durable until that storage is configured and verified.

## Deployment sequence

1. Create the Render Blueprint from this repository and review the resources before applying.
2. Deploy the backend and wait for `/ready` to report a healthy PostgreSQL connection and applied migrations.
3. Copy the generated `OMEGA_BACKEND_TOKEN` from Render to the Android Admin Console; enter the deployed HTTPS backend URL.
4. Enter the API-Football key in the app's backend credential setup and confirm the backend status probe.
5. Check SportyBet status from the app. A reachable status is not a guarantee that every market is bookable; only current provider outcomes are eligible.
6. Run the backend CI suite and a live, non-staking SportyBet check before enabling booking-code use.

## Model and dataset truth

The transferred engine source is present in the backend image, but copying code is not the same as completing its runtime integration or training a model. WFD data readiness must pass the source checksum, row-level licensing, date-precision and chronological evidence gates before rows are promoted to training. No midnight kickoff times or missing result-availability timestamps may be invented.

Training eligibility now requires all of the following: an exact timezone-aware kickoff, a valid final score, a source/feature observation strictly before kickoff, and a separately recorded result-availability timestamp strictly after kickoff. A historical API fetch performed after kickoff is statistically usable at most; it is not a pre-match training snapshot. When a fixture was first observed before kickoff and later reconciled with a result, the original observation timestamp is retained and the later result timestamp is recorded. Public `/api/v1/datasets/ingest` submissions cannot self-assert training eligibility, even if their JSON contains plausible timestamps. Only the backend's own API-Football fetch adapter currently marks its provider observations as trusted. Every distinct payload, including later result updates, is also retained in the append-only `raw_import_events` ledger; the first-seen `raw_imports` row is not overwritten.


## Dixon-Coles API contract

The authenticated HTTPS endpoint `POST /api/v1/engine/dixon-coles/multi-market`
accepts caller-supplied `home_expected_goals`, `away_expected_goals`, and
optional `rho`. It returns the low-score-adjusted probability distribution,
multi-market probabilities and top correct-score candidates.

This endpoint is a statistical calculation component only. It does not fetch
fixture data, estimate expected goals from team/fixture evidence, train a model,
or establish out-of-sample performance. The caller must supply defensible
expected-goal inputs and retain their provenance. The response explicitly
reports `training_status=statistical_component_not_trained` and
`validation_status=not_established_by_this_endpoint`.

Do not describe this endpoint as an autonomous fixture prediction workflow or
use its output as evidence of model accuracy until a verified input pipeline,
Android integration, and chronological evaluation are implemented and tested.

The production `POST /api/v1/predictions/generate` route is stricter: it rejects caller-supplied expected-goal overrides and returns HTTP 424 when no trained champion is promoted. This prevents caller-provided rates or an untrained baseline from being persisted as a production prediction.


## Model fitting and 1X2 evaluation safeguards

The champion/challenger registry fits Dixon-Coles rho only from the chronological training partition. A rho value calculated from the complete dataset is not accepted as a fitted model parameter; validation and test outcomes remain outside parameter fitting.

The 1X2 evaluation now scores home win, draw and away win as three mutually exclusive classes. Brier score is the three-class score normalized to a 0–1 range; log loss uses the probability assigned to the actual class; accuracy uses the highest-probability class; ECE is top-label calibration error. These metrics must not be interpreted as binary home-win-versus-not-home-win scores.

The walk-forward report remains a separate expanding-window evaluation. A model is not production-validated merely because it trained or obtained a registry status; sample size, chronological evidence, out-of-sample metrics and promotion rules still apply. Challenger promotion compares the incumbent and challenger on the same current chronological holdout; stored scores from different dataset versions are not compared directly.


## Champion promotion minimum evidence

A fitted candidate is not automatically a production champion. Promotion requires all three expanding-window walk-forward folds to execute and at least 100 records in the final chronological holdout. If either gate is missing, the artifact remains a Challenger and the production prediction endpoint continues to use only an existing Champion (or returns its no-champion response).

The current fitted production predictor is a Poisson goal-rate model with a Dixon-Coles low-score adjustment. Elo ratings are currently retained as metadata and are not used in the production probability calculation; the artifact family is therefore labelled `Poisson-DixonColes`, not Hybrid Elo. This is an explicit capability boundary, not a claim that the Elo predictor is complete.

The authenticated model catalogue marks a family as production-trained only when it has an active Champion artifact. A Challenger may have completed fitting and evaluation, but it is not reported as a production-ready family. The current catalogue therefore does not mark Dynamic Elo as trained because Elo is not yet part of the production probability calculation.


## Competition-specific prediction readiness

The champion stores separate home/away scoring baselines for each competition. Team attack and defence strengths are keyed by both competition and team, preventing a club's record in one competition from leaking into another competition's model features.

Competition baselines use empirical-Bayes shrinkage toward the training-set scoring environment, with a 30-match prior weight. A competition is eligible for production prediction only after at least 30 chronologically eligible training matches exist for that competition. Unsupported or sparse competitions are rejected by manual prediction requests and skipped by scheduled generation; the engine does not silently substitute another competition's rates.

Walk-forward and holdout scoring exclude competitions that do not meet the same 30-match evidence threshold. A walk-forward fold counts only when its supported holdout contains at least 30 matches; empty or tiny folds cannot satisfy the three-fold promotion gate. Older registry artifacts without competition-specific baselines remain readable through an explicit legacy compatibility path; newly trained artifacts use competition-scoped features.


## Venue-specific, opponent-adjusted team form

Newly trained artifacts also store four competition-scoped strengths: home attack, away attack, home defence and away defence. They are estimated from the training partition only, using alternating opponent-adjusted updates so a team's scoring is interpreted in the context of the opposition's defensive strength, and vice versa.

Historical observations receive exponential time-decay with a 180-day half-life, while a five-match prior shrinks sparse team estimates toward neutral strength. Strength values are bounded to avoid unstable multipliers. These parameters are used in both Dixon-Coles fitting and production expected-goal calculation. The fitting implementation indexes matches by team to keep its repeated updates approximately linear in the number of training matches per iteration, rather than rescanning the entire league for every team.

These are fitted statistical features, not proof of predictive performance. They must still pass the existing chronological holdout and walk-forward promotion gates. Legacy artifacts without these fields remain loadable and use the older aggregate-strength fallback.


## Champion promotion quality gates

A model is not promoted merely because a training job completed or three walk-forward folds were attempted. Every fold must produce at least 30 supported holdout observations, and the three-fold aggregate must beat the non-informative uniform 1X2 reference (normalized multiclass Brier below 1/3 and log loss below ln(3)), with top-label ECE no greater than 0.20. The final chronological holdout must independently contain at least 100 supported observations and pass the same skill and calibration limits.

When an incumbent exists, the challenger and incumbent are scored on the exact same holdout. The challenger must improve Brier by at least 0.005 and must not worsen log loss. If the candidate fails any gate, it remains a Challenger and the existing Champion is retained. The model-training API passes the measured walk-forward report into the registry; a caller-supplied fold count alone cannot authorize promotion.


## Simultaneous kickoff isolation

Chronological train/validation/test partitions and expanding-window folds now treat every match sharing the exact same kickoff epoch as one indivisible time group. This prevents simultaneous fixtures from being split across training and evaluation, where one match's result could otherwise influence the fitted team strengths used to evaluate another match at the same kickoff instant. Temporal leakage checks reject equal as well as reversed partition boundaries. Training is rejected when there are not at least three distinct kickoff-time groups to form independent train, validation and test partitions.
