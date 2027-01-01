# PlantNet health-detection evaluation (PLA-19)

**Status: DRAFT. Sections 1 and 2 are done; sections 3 to 5 are waiting for the owner's photo set.**
No photo has been run yet, so this record states no result, no verdict and no recommended role
split. Nothing below sections 1 and 2 may be filled in from memory or from the client Javadoc.

Purpose: decide, before the optional refactor PLA-20, whether PlantNet can detect plant health
problems from a photo, or whether the vision model must still assess condition. Good species
identification does not prove disease diagnosis.

## 1. Provider documentation

Read on **2026-12-16** from PlantNet's own site (the pages were fetched and the quotes below are
transcribed from them; the pages themselves are the authority, re-read them if in doubt).

| Page | URL |
|---|---|
| Disease identification (API) | https://my.plantnet.org/doc/api/diseases |
| Species identification (API) | https://my.plantnet.org/doc/api/identify |
| Quota | https://my.plantnet.org/doc/api/quota |
| Plans and FAQ | https://my.plantnet.org/pricing |
| Home page feature list | https://my.plantnet.org/ |

`https://my.plantnet.org/plans` returns 404 (replaced by `/pricing`). `https://identify.plantnet.org/`
served a bot check with no content, and `https://my.plantnet.org/doc/openapi` has navigation only, so
neither is cited.

### What the disease endpoint does (diseases page)

- "`/v2/diseases/identify` - Identify a disease from one or more pictures"; `/v2/diseases` lists
  the identifiable diseases.
- Output: "a top-list of probable plant diseases, identified by their EPPO code". Each result carries a
  `name` (EPPO code), `score`, `description` and optional related `images`. The example result is an
  insect genus (`APHISP`, "Aphis sp."), so the output is not limited to fungal disease.
- Inputs: up to 5 `images`, `organs` (`leaf`, `flower`, `fruit`, `bark`, `auto`), `lang`,
  `include-related-images`, `no-reject`, `nb-results`. "One request identifies one plant."
- Scores: "Confidence scores are between 0 and 1."

### Scope and limits

- Scope: "This feature currently supports only a limited list of species and pathologies." The home
  page labels it "Disease detection Beta" and says "for a selection of species and pathologies".
- Files: only `image/jpeg` or `image/png`; "total POST size (sum of input image files sizes) cannot
  exceed 50 MB".
- Quota: "Diseases identification debits the same quota as single-species identification and costs
  **1 credit per request**." Free plan: "500 identifications / day, reset at midnight UTC", with
  all features included. Every client is limited to 20 simultaneous requests.
- Over quota: HTTP `429`, with a `Retry-After` header (quota and pricing pages).

### Is it a diagnosis?

The diseases page calls the results "probable" and gives scores. It does not use the word diagnosis
and carries no disclaimer about professional advice. **Not stated** in the pages read: whether a
result is a diagnosis or only a similarity match, the list of covered species and pathologies,
whether scope is cultivated plants only (the client Javadoc says so; that is second-hand and is not
used here), any accuracy figure for diseases, and any HTTP status codes for the disease endpoint.

### Species identification (identify page), relevant to non-plant photos

- Non-plant images "lead to a `404 Species not found` error", and when "no plant species is
  predicted at all... a `404 Species not found` error is returned regardless of `no-reject`".
- "Set `no-reject` to `true` to still get the (less probable) plant species predictions when the most
  probable result is not a plant." The disease endpoint documents the same `no-reject` parameter.
- "Identification performance is not guaranteed for images smaller than 800x800px" (stated for
  species identification, not for diseases).

### Documentation-only reading (not a verdict)

PlantNet documents a beta disease endpoint with a limited, unlisted scope that returns "probable"
diseases with a score. The documentation neither claims nor excludes general plant-health
assessment (nutrient deficiency, watering stress, sunburn, general decline). Whether it is good
enough for PlantPal's photos can only come from section 3.

## 2. Photo set

**Pending.** The owner supplies the photos (healthy, unhealthy, non-plant) and approves sending them to
PlantNet's third-party API with the project key and quota. To fill in once supplied:

| Category | Photos | How chosen |
|---|---|---|
| healthy | _pending_ | _pending_ |
| unhealthy | _pending_ | _pending_ |
| non-plant | _pending_ | _pending_ |

Also to record: organs used, language, whether GPS EXIF was stripped, and that photos are labelled by
neutral ids (the script never writes file names). Photos and keys are never committed.

## 3. Results

**Pending.** Run:

```bash
PLANTNET_API_KEY=<dev key> node tools/plantnet-eval/run-eval.mjs --photos <dir> --confirm-upload
```

then paste `tools/plantnet-eval/out/results.md` here and check that its per-category counts match
`results.json`. 404, 429 and empty results are outcomes and must stay in the table. A run that halted
on a 429 is incomplete and must be labelled so. Add a short interpretation per category: disease hits
on unhealthy photos, false positives on healthy photos, behaviour on non-plant photos.

## 4. Verdict

**Pending.** One of: "PlantNet is good enough to detect problems" or "the vision model must still
assess condition", followed by the evidence (rows of section 3 and quotes of section 1). The verdict
must state its limits: set size, single run, languages and organs used.

## 5. Role split

**Pending.** For reference, the roles today (README, `PlantNetClient`, `PlantNetDiseaseClient`):
PlantNet identifies species, the vision model (gpt-4o by default) assesses health, and the reasoning
models write care advice, with `/v2/diseases/identify` used as a second opinion on the annotation.
The proposal must name an owner for each of identification, condition assessment and care advice, and
tie each assignment to a row of section 3 or a quote of section 1.

## 6. Owner decision

**Pending.** The owner reads this record and comments `accept` or `reject` (with any changes) on PLA-19;
this section is then updated to match. PLA-20 must not start before then. The owner also confirms that the
photo set is representative of real PlantPal use and states how many photos of each kind they supplied.
