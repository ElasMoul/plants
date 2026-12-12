# Identification: uncertain results (PLA-103)

## Baseline (recorded before the change)

Where: species-confirm step (`species-confirm-step` component), backed by
`GET .../identifications/{id}/species-match` (`SpeciesMatchDto`).

- **PlantNet path (candidates present):** all PlantNet candidates are listed, each with a
  confidence chip (`score * 100` %, coloured HIGH/MEDIUM/LOW). Nothing says the result is
  uncertain, however low the top score is. Subtitle: "Tap the species that matches your plant."
  A "None of these — re-scan" button is always present; it resolves with `confirmed=false`
  and navigates to `/identify`. There is no photo guidance.
- **`autoConfirmable`:** `top.score >= app.plantnet.auto-confirm-score` (default 0.90) AND
  (a single candidate OR top minus runner-up > 0.10). It is a *high-confidence* rule that
  collapses the list to one card; it is not an uncertainty rule, so it is not reused.
- **Non-PlantNet path (no candidates):** one species name with Yes / re-scan, or "We couldn't
  identify a species … Try a clearer photo". No confidence is carried in `SpeciesMatchDto`.

## Uncertain state (PLA-103)

- `SpeciesMatchDto.uncertain` (additive boolean), computed server-side from the top PlantNet
  candidate score on the normalised 0–1 scale: `uncertain = topScore < threshold`.
  Without candidates the flag stays `false` (behaviour unchanged).
- Threshold: `app.identification.uncertain-below` (env `IDENTIFICATION_UNCERTAIN_BELOW`),
  default **0.5**, defined once in `application.yml`.
- **Provisional until the PLA-71 evaluation run.** PLA-71 has produced only the harness, no
  evidence yet; 0.5 is a stopgap the owner confirms on dev.
- UI when `uncertain`: notice, top three candidates with confidence, photo guidance
  (close-up of leaf/flower/fruit, whole plant, good light) and a "Scan again" button.
  At or above the threshold the screen is unchanged. Texts: EN, FR (and AR).
