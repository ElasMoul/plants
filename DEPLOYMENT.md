# plantpal — Deployment

PlantPal is a pre-existing, already-deployed app — this document describes its
real deployment, not a platform-provisioned one (D009: PlantPal keeps its own
deploy, on its own cadence; the platform observes via `app.health`).

## Production

- **Backend** — Spring Boot 3.2 JAR on an **OVH VPS** (replaced Railway
  2026-09-24): Docker Compose under `/opt/plantpal` runs Postgres 15, Redis 7,
  the backend (runtime-only image, `deploy/vps/backend/Dockerfile`) and **Caddy**,
  which terminates TLS for `API_DOMAIN` (a server-side `.env` value, see
  [Production hosts](#production-hosts)) with automatic Let's Encrypt
  certificates. Only ports 22/80/443 are open.
- **Frontend** — classic + atlas Angular builds on **Vercel**; each project's
  `/api/*` and `/photos/*` are rewritten to `BACKEND_PUBLIC_URL`.
- **CI/CD** — `.github/workflows/deploy.yml` on push to `main`: builds the JAR +
  both `dist/`s, then `scp`s `deploy/vps/{docker-compose.yml,Caddyfile,backend/Dockerfile}`
  and the JAR to the VPS as user `deploy` and runs `docker compose up -d --build`,
  failing the job unless the backend container turns `healthy`. Pushing `main`
  is a production deploy — except a push that only touches `demands/**`,
  `.brain/**` or `*.md` files, which `paths-ignore` in `deploy.yml` skips (so a
  documentation-only change, including this file, never deploys on its own).
- **Database** — PostgreSQL 15 (compose volume `plantpal_postgres-data`), schema
  owned by **Liquibase**. Nightly `pg_dump` at 03:30 to `/opt/plantpal/backups`
  (14 days kept, cron in `/etc/cron.d/plantpal-backup`).
- **Cache / rate limiting** — Redis (password-protected, AOF persistence).
- **Photos** — Cloudinary (`STORAGE_TYPE=cloudinary`); `local` also works now
  that the `photos` volume survives redeploys.
- **Async pipeline** — production runs WITHOUT Kafka (owner decision 2026-07-15):
  `app.identification.transport=in-process` in the prod profile.
- **Logs** — each service keeps at most 100 MB of log (5 files of 20 MB), and the oldest lines go first; the limit takes effect when a deploy makes the containers new, including `caddy`, which also serves the other apps on this server, so they are unavailable for a few seconds during that deploy.

### Production hosts

Production is **Planotell**: the production web URL is **`https://www.planotell.com`**
(`app.yaml` `urls.production`). The API host and the VPS address are recorded
below (confirmed by the owner 2026-12-14). Every other host is held outside the
repository, so it is **unknown from the repository** and is not guessed here;
the owner confirms each from the repository variables / the server `.env`.

| Host | Value | Where it lives |
|---|---|---|
| Production web (classic) | `https://www.planotell.com` | `app.yaml` `urls.production` |
| API host (serves `/actuator/health` and `/actuator/info`) | `api.plants.moulworks.com` today; **`api.planotell.com`** after the cutover (see [Moving the API host](#moving-the-api-host)) | `API_DOMAIN` (and the optional `API_DOMAIN_ALIAS`) in the server `/opt/plantpal/.env`, read by `deploy/vps/Caddyfile` and `deploy/vps/docker-compose.yml` (no committed literal), and repository variable `BACKEND_PUBLIC_URL` (the Vercel `/api/*` and `/photos/*` rewrite target written by `deploy.yml`) |
| API server (OVH VPS) | `51.255.166.43` | the `A` record of the API host; GitHub secret `VPS_HOST` |
| Preferred host / alias host (Vercel host redirect) | **unknown** | repository variables `PREFERRED_HOST` and `ALIAS_HOST`; the redirect is emitted only when both are set |
| Atlas web | **unknown** | repository variable `ATLAS_PUBLIC_URL`; the job is gated by `DEPLOY_ATLAS` |
| Classic URL linked from the atlas | **unknown** | repository variable `CLASSIC_PUBLIC_URL` |

`deploy/vps/.env.example` carries an example `API_DOMAIN` (the post-cutover
host), an empty `API_DOMAIN_ALIAS` and an example `CORS_ALLOWED_ORIGINS`; they
are placeholders for a first setup, not evidence of the production values, and
the comment in `deploy.yml` quoting an example `BACKEND_PUBLIC_URL` is likewise
only an example. The browser origins (and so CORS) do not change when the API
host moves: browsers call `https://www.planotell.com/api/v1`, which Vercel
rewrites to `BACKEND_PUBLIC_URL`.

### Releases and rollback

- **Release** — production is released by the platform's Release act: it merges
  `dev` into `main` at an exact revision and tags it `vX.Y.Z`.
- **Deploy** — `.github/workflows/deploy.yml` runs on the push to `main` (and on
  `workflow_dispatch`). Markdown-only, `demands/**` and `.brain/**` pushes are
  skipped by `paths-ignore`.
- **Confirm** — the platform reads `GET /actuator/info` on the production API
  host (see [Production hosts](#production-hosts)) and compares
  `deployment.revision` with the released revision; the same object also carries
  `appIdentity` (`plantpal`), `environment` and `deploymentId`
  (`DeploymentIdentityInfoContributor`). The Deploy workflow stamps
  `APP_REVISION` (the checked-out commit), `APP_DEPLOYMENT_ID` (the run id) and
  `APP_ENVIRONMENT=production` on every deploy, and `deploy/vps/docker-compose.yml`
  passes them to the backend.
- **Sentry** — with `SENTRY_DSN` set in the server `.env` (and the `SENTRY_DSN` repository
  secret for the classic frontend build), backend events carry `APP_REVISION` as `release`
  and `APP_ENVIRONMENT` as `environment` (falling back to `SPRING_PROFILES_ACTIVE`, then `dev`);
  the classic frontend is stamped with the same commit SHA at build time. An empty DSN keeps
  Sentry off; an empty `APP_REVISION` means events carry no release.
- **Rollback** — roll back by dispatching the Deploy workflow (from `main`) with
  its `ref` input set to the previous release tag, e.g. `v1.2.0`. Only `vX.Y.Z`
  tags are accepted; a branch name, sha or malformed value fails the run. The
  tag is checked out, built and deployed, and `deployment.revision` reports that
  tag's commit. The JAR-level rollback under
  [Operating the VPS](#operating-the-vps) restores the previous backend JAR
  without a rebuild.
- **Migrations are forward-only** — Liquibase changesets are never rolled back.
  Rolling back across a release that added migrations leaves the schema ahead of
  the older code, so it needs the owner's written override.

### First-time VPS setup (runbook)

1. **DNS** — add an `A` record for `API_DOMAIN` (the API host, see
   [Production hosts](#production-hosts)) → the VPS IPv4 (and
   `AAAA` → IPv6 if you want it). Caddy cannot get a certificate until it resolves.
2. **Your SSH key on the VPS** (from your PC):
   `ssh-copy-id <ovh-user>@<vps-ip>` (OVH images log in as `ubuntu` or `debian`).
3. **Bootstrap** — copy and run the script:
   `scp deploy/vps/bootstrap.sh <ovh-user>@<vps-ip>:` then on the VPS
   `sudo bash bootstrap.sh`. It installs Docker, updates, 2G swap, `ufw`,
   fail2ban, the `deploy` user, `/opt/plantpal`, the backup cron, and switches
   SSH to key-only (only if your key is already installed).
4. **CI deploy key** (on your PC): `ssh-keygen -t ed25519 -f plantpal-deploy -N "" -C plantpal-ci`;
   append `plantpal-deploy.pub` to `/home/deploy/.ssh/authorized_keys` on the VPS.
5. **Server `.env`** — create `/opt/plantpal/.env` (owner `deploy`, `chmod 600`)
   from `deploy/vps/.env.example`: fresh `openssl rand -hex 32` passwords, a
   new `JWT_SECRET`, the **same** VAPID pair the frontends were built with, and
   the Anthropic / PlantNet / Cloudinary values.
6. **GitHub** — secrets `VPS_HOST` (IP), `VPS_SSH_KEY` (contents of the private
   `plantpal-deploy` file), `VPS_KNOWN_HOSTS` (output of `ssh-keyscan <vps-ip>`);
   variable `BACKEND_PUBLIC_URL=https://<API_DOMAIN>`. `RAILWAY_TOKEN`
   is no longer used. Existing `VERCEL_*`, `VAPID_PUBLIC_KEY`, `SENTRY_DSN`,
   `CONTRACTS_READ_TOKEN` stay.
7. **Deploy** — merge to `main` (or re-run the Deploy workflow). The first boot
   runs every migration on the empty database; the job waits up to 4 minutes.
8. **Verify** — `curl https://<API_DOMAIN>/actuator/health` = UP;
   register/login on `https://www.planotell.com`; one full identification.
9. **Decommission Railway** once verified (delete the project; nothing deploys there).

### Moving the API host

The API moves from `api.plants.moulworks.com` to `api.planotell.com` without
downtime by serving both hosts for a while. `deploy/vps/Caddyfile` serves
`API_DOMAIN` and, only when it is non-empty, `API_DOMAIN_ALIAS`; each host gets
its own Let's Encrypt certificate. With the alias empty (the default) Caddy
serves the single `API_DOMAIN` exactly as before. These are the owner's hand
steps; nothing in the repository changes DNS, the server or GitHub settings.
Do them in this order:

1. **DNS first.** Add the `A` record `api.planotell.com` → `51.255.166.43` and
   wait until it resolves (`nslookup api.planotell.com`). Do not continue before
   that: Caddy cannot get the certificate until the name resolves, and repeated
   failed attempts can hit Let's Encrypt rate limits.
2. **Serve both hosts.** On the server, in `/opt/plantpal/.env`, set
   `API_DOMAIN=api.planotell.com` and `API_DOMAIN_ALIAS=api.plants.moulworks.com`,
   then recreate caddy so it reads the new environment (a plain `restart` keeps the
   old one): `cd /opt/plantpal && docker compose up -d caddy`. Check
   `curl https://api.planotell.com/actuator/health` answers `UP`. The old host
   keeps answering too, so the Vercel rewrite and the release check never lose
   the API.
3. **Point the web app at the new host.** Change the GitHub repository variable
   `BACKEND_PUBLIC_URL` to `https://api.planotell.com` and run the Deploy
   workflow, so the Vercel `/api/*` and `/photos/*` rewrite follows. Check the web
   app through `https://www.planotell.com/api/v1`.
4. **Drop the alias** after a quiet period (no traffic left on the old host):
   empty `API_DOMAIN_ALIAS` in `/opt/plantpal/.env` and run
   `docker compose up -d caddy` again.
5. **Release check URL.** The platform's release check URL becomes
   `https://api.planotell.com/actuator/info`. It can be switched as soon as
   step 2 passes; the old URL works until step 4.

### Operating the VPS

All from `/opt/plantpal` as `deploy`:
- Logs: `docker compose logs -f --tail 200 backend`
- Restart after editing `.env`: `docker compose up -d backend`
- Roll back the JAR: `cp backend/app.jar.prev backend/app.jar && docker compose up -d --build backend`
- Restore a backup: `gunzip -c backups/<file>.sql.gz | docker compose exec -T postgres psql -U plantpal plantpal`
  (into an empty database)
- Copy backups off the box regularly — they live on the same disk as the data.

### Shared reverse proxy

Planotell's Caddy owns ports 80/443 on the VPS, so other apps on the same box are
served by it too, without Planotell knowing anything about them. `deploy/vps/Caddyfile`
ends with `import /etc/caddy/sites/*.caddy`; the `caddy` service mounts the host folder
`/opt/edge/sites` read-only at `/etc/caddy/sites` and joins the external Docker network
`edge` (only `caddy` does; only `caddy` publishes ports).

Docker registers every compose service name as a DNS alias on each network it joins, and
Caddy resolves upstream names across all its networks, so a bare name like `backend` can
land on another app's container. Planotell's own upstreams therefore use the `planotell-`
prefixed alias `planotell-backend` (set on the backend service in `docker-compose.yml`),
and other apps on `edge` must prefix their compose service names with their app name
(`meetreze-backend`, not `backend`). On 2026-12-21 meetreze's `backend` service on `edge`
shadowed Planotell's and `api.plants.moulworks.com` answered 502 until it was disconnected.

- **One-time owner step, before the first release that carries this.** The deploy user
  cannot create folders under `/opt`, so create it once on the VPS:
  `sudo install -d -o deploy -g deploy /opt/edge/sites`. The deploy stops with that
  exact command if the folder is missing. The `edge` network is created by the deploy
  if absent (`docker network inspect edge || docker network create edge`).
- **Adding an app.** The app puts one site file, `<app>.caddy`, in `/opt/edge/sites`
  and attaches its container to the `edge` network (`external: true`, `name: edge`),
  then proxies to it by container/service name. A site file holds one site block and
  no global options (those live in Planotell's Caddyfile only).
- **Reloading.** Validate first, then reload; never restart Caddy (a restart drops
  Planotell's connections):
  `docker compose exec caddy caddy validate --config /etc/caddy/Caddyfile`, then
  `docker compose exec caddy caddy reload --config /etc/caddy/Caddyfile`
  (from `/opt/plantpal`).
- **Ownership.** Planotell's files (`Caddyfile`, `docker-compose.yml`, `.env`) are never
  edited by another app; they are refreshed from the repository on every deploy.
- **Pre-deploy guard.** Before `docker compose up`, `deploy.yml` runs
  `deploy/vps/check-caddy-config.sh` (`caddy validate` in a throwaway container with the
  same image, Caddyfile and environment as the service, plus the real `/opt/edge/sites`).
  A broken site file therefore stops Planotell's deploy before the running stack is
  touched. A file added after a deploy is not covered until you validate it yourself
  (the reload bullet). The guard is tested in CI (`deploy/vps/test-caddy-config.sh`).

### Frontends on Vercel

4. **Atlas frontend (second Vercel project)** — the atlas is a whole second app
   (its own Vercel project, its own domain, the same backend). Live setup:
   project `plants-atlas`, beside the classic `plants-qvj8` project (production
   web `https://www.planotell.com`). The atlas domain is **unknown from the
   repository** (repository variable `ATLAS_PUBLIC_URL`).
   1. In the atlas Vercel project → Settings: **Root Directory empty** and
      **Ignored Build Step = `exit 0`**. Both matter — deploy.yml uploads a
      PREBUILT `dist` and a non-empty Root Directory is appended to the upload
      path (the "provided path does not exist" failure), while any framework
      auto-detect re-runs `ng build` inside the upload and exits 127.
   2. `cd frontend && vercel link --project plants-atlas`, then read
      `.vercel/project.json` → `projectId`. Set it as repo **secret**
      `VERCEL_PROJECT_ID_ATLAS` (`orgId` is the already-set `VERCEL_ORG_ID`).
      Do this BEFORE the next step: `DEPLOY_ATLAS=true` with no project id
      makes the deploy-atlas job fail the whole Deploy run.
   3. Repo **variables**: `DEPLOY_ATLAS=true` (the job's gate),
      `ATLAS_PUBLIC_URL` and `CLASSIC_PUBLIC_URL` — deploy.yml seds these into
      both apps' `environment.prod.ts`, which is what makes the login page's
      "Continue into the Atlas" checkbox and the atlas's "Open in PlantPal"
      links point at each other instead of at localhost.
   4. Add BOTH frontend domains (classic and atlas) to the backend's `CORS_ALLOWED_ORIGINS` in the VPS
      `/opt/plantpal/.env` (comma-separated, no spaces) and run
      `docker compose up -d backend` — Vercel's
      rewrite proxy forwards the browser's Origin header, so Spring sees each
      frontend's own domain and 403s an unlisted one.
   5. DNS for the atlas domain: add the CNAME Vercel shows for it at the
      registrar, same as the classic one.
   Note `VAPID_PUBLIC_KEY` is baked into BOTH apps (each carries its own push
   subscribe); unset, push is refused in words rather than breaking.
   **If a NEW Vercel project deploys with `Error: Project not found` while the
   older one still deploys fine, suspect the token, not the ids.** A Vercel
   token can keep working for projects it already knew while failing to resolve
   an account at all — the tell is `vercel whoami --token=...` answering
   `Error: User not found.` Ids and org can be provably correct (compare a
   sha256 of the stored secret against the dashboard's Project ID) and the
   deploy still fails. Fix: issue a fresh token scoped to the account/team that
   owns the projects and update `VERCEL_TOKEN`; `whoami` naming the user and
   `vercel project ls` listing the project are the proof it is healthy.
5. **Photo storage (Cloudinary)** — create a free Cloudinary account, copy the
   **API Environment variable** (`cloudinary://api_key:api_secret@cloud_name`) and set
   `STORAGE_TYPE=cloudinary` + `CLOUDINARY_URL=<that value>` in the VPS `.env`.
   Same `/photos/{uuid}.{ext}` URL contract and Redis cache as local mode.

## Dev delivery — Planotell dev candidate (D113)

A dev-only environment, separate from both production and the local stack below.
`tools/dev-delivery/dev_delivery.py deploy` builds a revision **already merged into
`origin/dev`** whose required checks passed, runs it as compose project
`plantpal-devdelivery` (`deploy/dev-delivery/`, published on `127.0.0.1:8184` only,
own volumes, generated dev-only secrets, no Kafka) and writes a receipt
(`.dev-delivery/receipts/`). `lookup <id>` returns a contracts v0.31.0
`delivery.producer-result`; `rollback` redeploys the previous passed deployment's
images. The running backend reports its revision at `GET /actuator/info`.
It never touches `main`, `deploy/vps/` or production secrets. The hostname
`planotell.platform.localhost` is routed by `runtime`/`launcher`, not here, and is
only reported as verified when a check through it observes the deployed revision.
Full procedure, checks and remaining prerequisites: `docs/dev-delivery.md`.

## Local (Docker Compose)

`docker-compose.yml` at repo root brings up the full stack: Postgres, Redis,
Zookeeper, Kafka, backend, frontend (Nginx).

### Prerequisites

- Java 21, Maven (backend)
- Node 20 (frontend — Angular 20)
- Docker + Docker Compose (full local stack)
- `contracts` checked out and `mvn install`-ed locally at the version pinned in
  `backend/pom.xml` (authoritative source — currently `0.17.0`; do not trust the
  version number in this doc, it drifts)

### Self-signed dev TLS certs (`frontend/nginx/certs/`, per machine — not in git)

`frontend/Dockerfile` does `COPY nginx/certs /etc/nginx/certs`, so the pair must
exist before building the frontend image. It is gitignored (per-machine dev
artifact); generate it once per machine:

```bash
cd frontend/nginx/certs
openssl req -x509 -newkey rsa:2048 -keyout self.key -out self.crt -days 365 \
  -nodes -subj "/CN=localhost"
```

### Environment variables (`backend/.env`, copy from `backend/.env.example`)

| Variable | Required | Description |
|---|---|---|
| `DB_USERNAME` / `DB_PASSWORD` | Yes | Postgres credentials |
| `REDIS_HOST` / `REDIS_PORT` | Yes | Redis connection |
| `JWT_SECRET` | Yes | Min 64 chars — PlantPal's own auth, unrelated to platform identity |
| `OLLAMA_BASE_URL` / `OLLAMA_MODEL` | Yes (dev default) | Local AI — plant care planning & chat. Text only (default `hf.co/OBLITERATUS/Qwen4-35B-A3B-OBLITERATED:Q4_K_M`); there is no local vision model |
| `PLANTNET_API_KEY` | Yes | PlantNet species identification API |
| `GITHUB_TOKEN` / `GITHUB_BASE_URL` / `GITHUB_*_MODEL` | Yes | GitHub Models (vision identification/annotation, text) |
| `DEEPSEEK_MODEL` | Yes | Care-plan/cure-advice model (via GitHub Models endpoint) |
| `ANTHROPIC_API_KEY` / `ANTHROPIC_BASE_URL` / `ANTHROPIC_MODEL_*` | No | Claude vision/reasoning — blank disables Claude options |
| `KAFKA_BOOTSTRAP_SERVERS` | Yes | Async identification pipeline |
| `VAPID_PUBLIC_KEY` / `VAPID_PRIVATE_KEY` | Yes | Web push notifications |
| `CORS_ALLOWED_ORIGINS` | Yes | Frontend origin(s) |
| `MAIL_TRANSPORT` / `MAIL_HOST` / `MAIL_PORT` / `MAIL_USERNAME` / `MAIL_PASSWORD` / `MAIL_FROM` | Staging/prod: yes. Dev: no (`MAIL_TRANSPORT=log`) | Transactional email over SMTP (Resend: `smtp.resend.com`, user `resend`, password = API key). `MAIL_FROM` must use the verified sending domain. See `docs/transactional-email.md` |
| `APP_PUBLIC_BASE_URL` | Staging/prod: yes (else links point at `http://localhost:4200`) | Public origin used to build links in reminder emails: the app link and `/api/v1/email/unsubscribe?token=...`. `/api/*` must be proxied to the backend on that origin (Vercel already does). No trailing path |

**All of the above are held directly by PlantPal today** (Ollama, PlantNet, GitHub
Models, Anthropic) — these are provider keys PlantPal already owned before joining
the platform, unrelated to `ai-gateway`.

## AI provider keys — current state vs. the gateway swap

Per the owner's ruling (`spec-plantpal.md` §2-1, §5-2): the gateway swap
(Chunk 3, shipped) is **profile-gated**, and as of the platform-profile split it's
gated by a **Spring profile**, not a flag flipped inside a shared profile.
`platform.gateway.*` no longer appears in `application.yml` or
`application-dev.yml` at all — it lives entirely in `application-platform.yml`,
which only takes effect when the `platform` profile is active
(`SPRING_PROFILES_ACTIVE=dev,platform` locally). `GatewayProperties` binds
`enabled=false` by `@DefaultValue` when that prefix is absent, so:

- **No profile / `dev` profile (the default)** — zero `platform.*` keys are read.
  The app boots and serves fully standalone, AI calls go straight to the direct
  provider clients, exactly as pre-platform (D009).
- **`platform` profile** — `platform.gateway.enabled` defaults to `true` (still
  overridable via `PLATFORM_GATEWAY_ENABLED`), and the in-scope AI calls route
  through `ai-gateway` at `platform.gateway.url`.

**Production (OVH VPS) runs with no profile override beyond its own — `platform`
is never activated there, and `ai-gateway` is never publicly exposed, so prod
cannot reach it even if it wanted to.** All of the provider keys above remain
required in every environment: the gateway swap is additive (an
`if (platform.gateway.enabled)` branch at each in-scope call site), not a
replacement — the direct-client path and its keys are unchanged.

New env vars (`backend/.env`, only read when the `platform` profile is active):

| Variable | Required | Description |
|---|---|---|
| `PLATFORM_GATEWAY_ENABLED` | No | Overrides `platform.gateway.enabled` (default `true` when the `platform` profile is active; the key doesn't exist at all otherwise) |
| `PLATFORM_GATEWAY_URL` | No | ai-gateway base URL (default `http://localhost:8085`) |
| `PLATFORM_STATEFEED_ENABLED` | No | Overrides `platform.statefeed.enabled` (default `true` when the `platform` profile is active; the key doesn't exist at all otherwise) |
| `PLATFORM_STATEFEED_URL` | No | state-feed base URL (default `http://localhost:8080` — state-feed's dev host port per the platform port-block ruling, see `PROGRESS.md`'s 2026-07-08 entry: PlantPal's own backend was remapped 8080 → 8180 specifically because 8080 collided with state-feed) |

`com.plantpal.statefeed.StateFeedEmitter` is entirely fire-and-forget: `POST
{PLATFORM_STATEFEED_URL}/events` on a background executor, 2s connect / 5s read
timeouts, any failure logged at WARN and swallowed — PlantPal never blocks on or
cares about the state-feed's availability (spec-state-feed.md §3, read-only
mirror). Emits `app.status` once on startup and `activity.count`
(`identification.completed`) each time an identification finishes.

## Consuming `contracts`

Per D031, the Java binding has no package registry. The pin is **`backend/pom.xml`
is the authoritative source** — this doc only paraphrases it and can drift; check
the pom before trusting any version number written here (currently `0.17.0`).
Before building on the host against the pinned version:

```bash
git -C ../contracts checkout v0.17.0
mvn install -f ../contracts/gen/java/pom.xml
```

`backend/pom.xml` depends on `io.platform:contracts:0.17.0` for the
`ai.request`/`ai.response`/`ai.blocked` types used by
`com.plantpal.gateway.GatewayClient`, the `dimension.event`
(`DimensionEvent`) type used by `com.plantpal.plant.event.PlantCountDimensionEmitter`,
and the `state.event` (`AppStatusEvent`/`ActivityCountEvent`) types used by
`com.plantpal.statefeed.StateFeedEmitter`.

### Docker build — contracts supply

`backend/Dockerfile` cannot build the `contracts` Java codegen inside the image
(jsonschema2pojo NPEs deterministically under Docker — see the Dockerfile's own
comment) even though it builds reliably on the host. Instead the Dockerfile
expects a **named build context** called `contracts-m2` containing the
already-built jar + POM from the host's local `.m2`:

```
COPY --from=contracts-m2 . /root/.m2/repository/io/platform/contracts/0.17.0/
```

Before building the image, run the host-side `mvn install` above once (populates
`~/.m2/repository/io/platform/contracts/0.17.0/`), then supply that path as the
`contracts-m2` context:

```bash
docker build \
  --build-context contracts-m2=$HOME/.m2/repository/io/platform/contracts/0.17.0 \
  -t plantpal-backend ./backend
```

Or via Compose (`docker-compose.yml`'s `backend.build.additional_contexts`,
already wired to read the `CONTRACTS_M2_0_17_0` env var):

```bash
export CONTRACTS_M2_0_17_0=$HOME/.m2/repository/io/platform/contracts/0.17.0   # bash
# $env:CONTRACTS_M2_0_17_0 = "$HOME\.m2\repository\io\platform\contracts\0.17.0"  # PowerShell
docker compose build backend
```

If the pin in `backend/pom.xml` moves, update all three of: the `COPY --from`
path in `backend/Dockerfile`, the `additional_contexts` path in
`docker-compose.yml`'s comment/env var name, and the `mvn install` version above.

## Health check

`GET /actuator/health` — Spring Boot Actuator, public (`SecurityConfig` permits
it unauthenticated). `GET /actuator/info` is public too and reports the running
deployment identity (`deployment.revision` etc., `null` when not stamped; production
stamps it on every deploy, see [Releases and rollback](#releases-and-rollback)). Exposed endpoints: `health,info,metrics`
(`application.yml`).

## App descriptor (`app.yaml`)

`app.yaml` at the repo root (`app.descriptor/1`, validated against contracts v0.43.0
`schemas/app/descriptor.json`) states Planotell's delivery facts for the registry, Factory
and the launcher. The layout is **in-repo** now (`code.layout: in-repo`, `appRoot: "."`);
it will become **wrapped** when the hexagon moves to the elmoul org (owner ruling
2026-10-02), with the code staying in `ElasMoul/plants`. The hand-kept launcher entries
(`review-apps.json`, `command-allowlist.json`) still win over what is derived from it.

## Launcher command entries (plain argv, no inline code)

`tools/dev-delivery/dev_delivery.py` reads launcher's parameters from the environment
when the matching flag is absent (an explicit flag wins): `review start` / `review stop`
read `REVIEW_EXPECTED_REVISION`, `REVIEW_IDEMPOTENCY_KEY`, `REVIEW_PR_NUMBER`,
`REVIEW_BRANCH`; `deploy` reads `COMMAND_PARAM_COMMIT` as the revision. The receipt is
printed to stdout as indented JSON. Launcher entries are therefore just argv
(`<venv python>` = the interpreter with `tools/dev-delivery/requirements.txt` installed):

- `review-apps.json` start: `["<venv python>", "tools/dev-delivery/dev_delivery.py", "review", "start"]`
- `review-apps.json` stop: `["<venv python>", "tools/dev-delivery/dev_delivery.py", "review", "stop"]`
- `command-allowlist.json` deploy: `["<venv python>", "tools/dev-delivery/dev_delivery.py", "deploy"]`

The launcher sends both `REVIEW_PR_NUMBER` and `REVIEW_BRANCH`: `review start` resolves the PR
by number and treats `REVIEW_BRANCH` as an expectation, refusing (exit 2) if the PR's head
branch differs. `--pr` and `--branch` together on the command line stay refused; a `--branch`
flag ignores an environment PR number.

A start that reuses the environment already running for the same revision records the new
idempotency key as an alias, so `review stop` under the newer key stops the running
environment instead of exiting 4 (`review_environment_not_found`).

## SonarQube quality gate (D112)

The `sonar-gate` job of `.github/workflows/ci.yml` runs on every pull request whose base is `dev`
or an epic branch (`epic/**`), after `Backend CI` and `Frontend CI` pass. It scans the PR merge ref
on the self-hosted runner and fails the job when the SonarQube quality gate fails (new-code
conditions). Fork PRs never reach the self-hosted runner and fail by design.

- **Why epics too:** a change that would fail the gate is caught on the task PR into the epic,
  not later on the epic PR into `dev`.
- **Scans are serialized** (one `sonar-gate` concurrency group: Community Edition keeps a single
  analysis history), so PRs into epic branches queue behind PRs into `dev` and each other and wait
  their turn.
- **Forge setting (owner):** the check is only enforced on GitHub when `sonar-gate` is a required
  status check in the branch rules; add it to the `epic/**` rule as well as `dev`.

## Secret scanning (required check)

The `Secret Scanning` workflow (`.github/workflows/secret-scan.yml`, gitleaks) has one job,
`Detect secrets`. It runs on every push and on every pull request into `dev`, `main` and
`epic/**`, and it is a **required check** (`app.yaml` `delivery.requiredChecks`). Do not rename
the job: the name is the check name.

- **A finding is real until proven otherwise.** If it is a real secret, rotate it first (the
  value stays in git history), then remove it.
- **Allowlisting a fixture** that only looks like a secret: add the exact finding fingerprint
  (`<commit>:<file>:<rule>:<line>`, printed by `gitleaks detect -v`) to `.gitleaksignore`, with a
  comment saying why it is not a credential. Never allowlist a directory or a whole rule.
- **Forge setting (owner):** the check is only enforced on GitHub when `Detect secrets` is a
  required status check in the branch rules for `dev`, `main` and `epic/**`.

## Security posture

- JWT-authenticated REST API — PlantPal's own auth, entirely unaffected by the
  platform (D009). `POST /api/v1/auth/register` and `POST /api/v1/auth/login`
  are the only unauthenticated write routes; `/actuator/health`,
  `/v3/api-docs/**`, `/swagger-ui/**`, and `/photos/**` are the other public
  reads.
- No platform-issued credentials are consumed or produced by PlantPal in this
  chunk.

## Host routing and preferred host (PLA-73)

The production build prerenders `/en/` and `/fr/`; every other URL is either a known client route
(served the client-only shell `index.csr.html`) or a real 404 (`404.html`). The route list lives in
`frontend/src/app/client-routes.ts` and must match `frontend/nginx/routes.inc`, `frontend/ngsw-config.json`
and the `vercel.json` heredoc in `.github/workflows/deploy.yml` (`client-routes.spec.ts` checks all four).

- nginx images: env `PREFERRED_HOST` and `HOST_REDIRECT_FROM` (the one alias to redirect); the defaults leave
  the redirect inert. Dev delivery sets them from `DEV_PREFERRED_HOST` / `DEV_HOST_ALIAS`.
- Vercel: optional repository variables `PREFERRED_HOST` and `ALIAS_HOST`; the redirect is emitted only when both are set.
- Check against a built container: `HOST_RULES_BASE_URL=http://localhost:<port> npx playwright test crawlable-routes`
  (add `HOST_RULES_ALIAS` / `HOST_RULES_PREFERRED` for the redirect cases).
