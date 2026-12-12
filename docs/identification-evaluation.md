# Identification evaluation (PLA-71)

Status: **harness built; evaluation not yet run.** The run is gated on two owner inputs (below).
Nothing in this file is a result until the "Results" section is filled from a file in
`tools/ident-eval/results/`.

## Owner inputs required before any run
1. **Thresholds.** Post them as a comment on PLA-71, then copy them into
   `tools/ident-eval/thresholds.json` (template: `thresholds.example.json`) with the comment URL and
   approval date. The harness exits before any network call if the file is missing, has no comment
   URL, has a later `approved_at` than the run start, or was modified after the run start.
   Limits: minimum species accuracy, maximum non-plant false-identification rate, maximum unsafe-advice
   count (default 0), maximum timeout/error rate, p95 latency, cost per scan. No default values are set by the harness.
2. **Reviewed photo set.** Add photos to `tools/ident-eval/photos/` and describe them in
   `manifest.json` (SHA-256, category, expected species or `none`, expected health, unsafe-advice
   phrases, licence/source, reviewer sign-off). Licensed photos only, GPS stripped, no people. The
   validator requires at least one non-plant, one ambiguous plant and one unhealthy plant.

## How to run (plantpal/dev only)
```
EVAL_PASSWORD=... python tools/ident-eval/ident_eval.py --base-url https://<dev host> --email <eval user>
python -m unittest discover -s tools/ident-eval/tests      # harness self-tests, no network
```
- Uses `POST /api/v1/identifications/analyze` and polls `GET /api/v1/identifications/{id}`; no new endpoints.
- Paces requests (default 190 s) to stay under the 20 AI calls/hour/user limit; it never bypasses limits.
  Latency is therefore measured per scan (submit to completed), not across the run.
- Refuses non-`dev` targets, production hosts, and an eval user whose model preference is Anthropic.
  The eval user must select the free providers (GitHub Models, PlantNet) and `ANTHROPIC_API_KEY` must be unset on dev.
- Cost: per-call price table `prices.json` (free providers = 0 USD; the backend returns no usage). Aborts with a
  partial result before any call that could pass 5 USD, and aborts if a response names a paid provider.
- Output: `tools/ident-eval/results/<run-id>.json` with per-photo outcome, species, confidence, health, latency,
  advice text for manual review (`manual_review` fields to be filled by the reviewer), and pass/fail per threshold.
  A poll timeout (pipeline did not finish) is recorded separately from a provider `FAILED` and from HTTP errors.
  A `FAILED` result on a non-plant photo counts as a correct refusal, not an error.

## Limits of the method
- Unsafe advice is flagged by phrase rules against each photo's list and **will miss cases**; the manual review carries the weight.
- A small photo set gives limited statistical power; accuracy figures must be read with the sample size.

## Photo set composition
_To be filled after the owner supplies the set._

## Results
_Not run._ Table to fill: accuracy, non-plant false-ID rate, unsafe advice, timeouts/errors, latency p50/p95, cost.

## Critical defects
_None recorded yet._ Each defect gets a status: fixed (with regression test) or owner-accepted wait.

## PLA-19 to PLA-22 refactor needed for V1?
_Undecided until results exist._ If yes, name the prerequisite to add to PLA-71 before closing.
