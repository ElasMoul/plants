# PlantNet evaluation script (PLA-19)

One-off tool that runs a photo set through PlantNet's `POST /v2/identify/all` and
`POST /v2/diseases/identify` (the two endpoints the backend calls) and records the raw
outcome of each call. It feeds `docs/plantnet-health-evaluation.md`. It does not touch the
backend, the frontend or the vision model.

## Run

```bash
export PLANTNET_API_KEY=...        # the dev key; read from the environment only
node tools/plantnet-eval/run-eval.mjs --photos <dir> --confirm-upload
```

Needs Node 18+ (built-in `fetch`, `FormData`, `Blob`); no `npm install`.

| Flag | Default | Meaning |
|---|---|---|
| `--photos <dir>` | required | Directory holding the photos and, by default, `manifest.json` |
| `--manifest <file>` | `<dir>/manifest.json` | Manifest path |
| `--out <dir>` | `tools/plantnet-eval/out/` | Receives `results.json` and `results.md` (git-ignored) |
| `--lang` | `en` | Language code sent to PlantNet |
| `--nb-results` | `6` | Results requested per call |
| `--delay-ms` | `1000` | Pause between calls |
| `--confirm-upload` | off | Required. States that the owner approved sending the photos to PlantNet |
| `--allow-gps` | off | Allow JPEGs that carry EXIF GPS data (refused by default) |

Everything is validated before the first network call: missing key, directory, manifest,
manifest entry or photo file exit non-zero (code 2) with a readable message and no request.

## Manifest

```json
{
  "photos": [
    { "id": "h01", "file": "a.jpg", "category": "healthy",   "organ": "leaf", "expected": "Monstera deliciosa" },
    { "id": "u01", "file": "b.jpg", "category": "unhealthy", "organ": "leaf", "expected": "powdery mildew" },
    { "id": "n01", "file": "c.png", "category": "non-plant" }
  ]
}
```

- `file`: `.jpg`, `.jpeg` or `.png`, relative to the photo directory (PlantNet accepts only JPEG and PNG).
- `category`: `healthy`, `unhealthy` or `non-plant`.
- `organ`: optional, `leaf`, `flower`, `fruit`, `bark` or `auto` (default).
- `id`: optional label used in the outputs. Use neutral ids: output never carries file names.
- `expected`: optional free-text species or disease the owner believes is shown.

## Output

`results.json` and `results.md` hold, per photo and per endpoint: the raw HTTP status, an
outcome (`ok`, `empty`, `no-match-404`, `rate-limited`, `http-error`, `network-error`,
`not-run`), the top results with scores, and the remaining quota. A 404, a 429 or an empty
result is recorded as an outcome, never skipped and never confused with a transport failure.
On a 429 the run halts, the remaining photos are `not-run`, and the exit code is 3: treat
that run as incomplete.

## Rules

- **Never commit photos or API keys.** Only manifest labels, aggregate results and conclusions go in the record. `out/` is git-ignored.
- Each photo costs one identify credit and one disease credit from the same daily PlantNet quota. Keep the set small and check the quota first (the script prints the quota call status and writes the body to `results.json`).
- Photos are uploaded to a third party and this script bypasses the backend's GPS stripping. Strip GPS data first, or pass `--allow-gps` knowingly.
- The key is sent as a URL query parameter (PlantNet requires it); the script redacts it from every error text and never writes it to disk.
