# Identification from several photos (PLA-105)

Up to 5 photos per identification, each tagged leaf, flower, fruit, bark or whole plant
(`habit`, PlantNet's name for it) or auto-detect. The classic identify screen already offers the
multi-photo picker and per-photo "Plant part" selector.

## Behaviour

- `POST /api/v1/identifications/analyze`: `organs` is empty or has one tag per image; tags are
  `leaf|flower|fruit|bark|habit|auto` (`whole plant` is accepted and sent as `habit`). Otherwise 400.
- PlantNet (direct path): one `identify` call carrying all photos and tags in order.
- LLM vision providers and the ai-gateway path stay single-image: only the first photo and its tag
  are sent.
- Only the first photo is stored on the identification row (`photo_url`); photos 2..n are stored
  files used for the provider call, with no new column or migration.
- `app.identification.multi-photo-enabled` (env `APP_IDENTIFICATION_MULTI_PHOTO_ENABLED`, default
  `true`): when `false`, only the first photo and tag are used.
- A one-photo request takes the same path as before (one file, `auto` when untagged).

## Accuracy, quota and cost

Not measured in this change: it needs the PLA-71 photo set and a live PlantNet key on dev.
To record here after the run on dev:

| Mode | Set size | Top-1 | Top-3 | Date | Provider |
|---|---|---|---|---|---|
| single photo | | | | | PlantNet |
| multi photo | | | | | PlantNet |

- Quota per identification: read `PlantNetQuotaDto` remaining before/after (measure whether PlantNet
  counts per request or per image).
- Cost per identification: from the provider's published pricing at the time of the run.
- If PLA-71 has no multi-part photos of the same plant, record that limit and the sample size
  instead of a result.

Owner decision (enable / disable, recorded in a PLA-105 comment): _pending_
