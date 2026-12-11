# Personal-data map (PLA-57) — placement, light and region entries

PLA-107 adds four optional fields. All are nullable and unset by default.

| Field | Stored in | Purpose | Notes |
|---|---|---|---|
| Placement (`INDOOR`/`OUTDOOR`/`GREENHOUSE`) | `plants.placement` | Lets care fit where the plant lives | Chosen from a fixed list; owned by the plant's user |
| Light exposure (`LOW`/`MEDIUM`/`BRIGHT`/`DIRECT_SUN`) | `plants.light_exposure` | Lets care fit how much light the plant gets | Chosen from a fixed list |
| Region country | `users.region_country` | Coarse region, so care can later fit the user's area | ISO 3166-1 alpha-2 code, validated server-side against the JDK list |
| Region climate zone (`TROPICAL`/`ARID`/`TEMPERATE`/`CONTINENTAL`/`POLAR`) | `users.region_climate` | Same purpose, climate granularity | Fixed list, validated server-side |

**No precise location is requested or stored.** There are no coordinates, address, free text,
geolocation prompt, geocoding or IP lookup behind these fields. Nothing consumes the values yet
(no care-plan, reminder or AI-prompt use). They are returned only to their owner
(`/plants`, `/users/me/preferences`) and are removed with the plant or account like other rows.

> The canonical PLA-57 map was not found in this repository; this file records the entries so they
> can be merged into it.

## Plant photos — storage location (PLA-135)

| Data | Stored in | Region | Notes |
|---|---|---|---|
| Uploaded plant photos | Private S3-compatible bucket (OVH Object Storage, Paris or Gravelines) when `app.storage.type=s3`; Redis keeps a 30-day byte cache | EU | Reached only through the backend's `/photos/{uuid}.{ext}`; no public bucket access |

Cloudinary (US data centres by default) stops being a storage location once production is
switched to `STORAGE_TYPE=s3`, **after** the one-off copy of existing photos into the bucket.
Until that switch, deployments on `STORAGE_TYPE=cloudinary` still store photos there.
