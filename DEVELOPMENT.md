# BahariMRV Development Setup Guide

**Last Updated:** December 2024  
**Target:** Local development environment with demo data

---

## Table of Contents

1. [Quick Start](#quick-start)
2. [Prerequisites](#prerequisites)
3. [Backend Setup](#backend-setup)
4. [Android Setup](#android-setup)
5. [Running with Demo Data](#running-with-demo-data)
6. [Testing SSO Locally](#testing-sso-locally)
7. [Development Workflow](#development-workflow)
8. [Troubleshooting](#troubleshooting)

---

## Quick Start

Get up and running in 5 minutes:

```bash
# 1. Clone and navigate
git clone https://github.com/komarov3/baharimrv.git
cd baharimrv

# 2. Start backend with demo data
cd backend
cp .env.example .env
# Edit .env: Set SEED_DEMO_DATA=true and DEMO_SEED_PASSWORD=demo123
go run cmd/server/main.go

# 3. In another terminal, run Android app
cd ../android
cp local.properties.example local.properties
# Edit local.properties: Set BAHARIMRV_API_BASE_URL=http://10.0.2.2:8080
# Open in Android Studio and run
```

---

## Prerequisites

### Required Software

**Backend:**
- Go **1.25 or later** — `backend/go.mod:3` declares `go 1.25`, so an older toolchain fails with a module error rather than a warning. CI resolves it through `go-version-file: backend/go.mod`, and with `GOTOOLCHAIN=auto` Go downloads the pinned version for you ([install](https://go.dev/doc/install))
- PostgreSQL 14+ (optional, SQLite used by default for development)
- Git

**Android:**
- Android Studio that supports **AGP 8.7.3** (`android/build.gradle.kts:2`), which ships with Kotlin 2.1.0 (`:3`), Gradle 8.9 (`android/gradle/wrapper/gradle-wrapper.properties:3`) and JDK 17 (`app/build.gradle.kts:68,72`). Hedgehog predates AGP 8.7 and will not sync it
- JDK 17
- Android SDK with API level 35
- Android device or emulator (API 26+)

**Tools:**
- curl or Postman (API testing)
- ngrok or localhost.run (for testing OAuth callbacks)

### System Setup

**macOS:**

```bash
# Install Homebrew if needed
/bin/bash -c "$(curl -fsSL https://raw.githubusercontent.com/Homebrew/install/HEAD/install.sh)"

# Install Go
brew install go

# Install PostgreSQL (optional)
brew install postgresql@14
brew services start postgresql@14
```

**Ubuntu/Debian:**

```bash
# Install Go
sudo add-apt-repository ppa:longsleep/golang-backports
sudo apt update
sudo apt install golang-go

# Install PostgreSQL (optional)
sudo apt install postgresql postgresql-contrib

# Install JDK 17
sudo apt install openjdk-17-jdk
```

**Windows:**

- Install [Go for Windows](https://go.dev/dl/)
- Install [Android Studio](https://developer.android.com/studio)
- Install [PostgreSQL for Windows](https://www.postgresql.org/download/windows/) (optional)

---

## Backend Setup

### 1. Clone Repository

```bash
git clone https://github.com/komarov3/baharimrv.git
cd baharimrv/backend   # the Go module lives here; steps 2-4 all run from this directory
```

> **On the two `baharilink` names you will see here.** The Go module path is
> `github.com/baharilink/baharimrv` (`backend/go.mod:1`) and the Android applicationId is
> `ke.co.baharilink.baharimrv`. Neither is a hosting URL: `github.com/baharilink/baharimrv`
> returns 404 from the GitHub API, and the repository this checkout pushes to is
> `github.com/komarov3/baharimrv` (`git remote -v`). Renaming the module path would touch every
> import in the backend for no functional gain, so the mismatch is documented rather than erased.

### 2. Install Dependencies

```bash
go mod download
```

### 3. Configure Environment

```bash
cp .env.example .env
```

Edit `.env` for local development:

```bash
# Development defaults
APP_ENV=development
PORT=8080
PUBLIC_BASE_URL=http://localhost:8080

# SQLite for development (no PostgreSQL needed)
DATABASE_URL=file:baharimrv-local.db?_busy_timeout=5000&_journal_mode=WAL

# CORS for local web clients
CORS_ORIGINS=http://localhost:3000,http://localhost:5173

# Sandbox modes (no real integrations needed)
CHAIN_MODE=sandbox
SATELLITE_MODE=sandbox
REGISTRY_MODE=sandbox
PAYMENT_MODE=sandbox

# Demo data
SEED_DEMO_DATA=true
DEMO_SEED_PASSWORD=demo123

# KEK auto-generated in development if not set
# No OIDC signing key required for local development
```

Those are development values, and production is not this list with the labels changed. Thirteen sites in
`backend/internal/config/config.go:111-179` refuse to return a production config: `CHAIN_MODE=iota`, a
`postgres`-schemed `DATABASE_URL` that does not disable SSL, a base64 32-byte `KMS_KEK`, non-wildcard
`CORS_ORIGINS`, `PAYMENT_MODE=live`, an HTTPS `PUBLIC_BASE_URL`, and both OIDC signing values.
`backend/internal/config/config_test.go` pins the payment guard, the order the guards fire in, and the
inference that makes an unpinned `MPESA_ENVIRONMENT` mean production; the 28 payment variables are
documented in `backend/.env.example`. A deployment with no provider credentials still boots fine outside
production — the rail simply answers `ErrUnavailable` when an order needs it, and nothing settles.

### 4. Run the Server

```bash
go run cmd/server/main.go
```

There is no start-up banner and the seeder prints nothing when it succeeds. The API logs one
structured line (`backend/cmd/server/main.go:65-68`) on stderr and nothing else. Nothing in
`backend/` calls `slog.SetDefault` or installs a handler (the only handler reference is
`internal/database/database.go:29`, which borrows the default for GORM at warn level), so the output
carries the standard library `log` format rather than `key=value` pairs. Captured from a local run at
`PORT=8098 SEED_DEMO_DATA=true CHAIN_MODE=sandbox`:

```
2027-01-01 00:08:19 INFO baharimrv api listening address=:8098 environment=development chain_mode=sandbox satellite_mode=sandbox satellite_provider=sandbox registry_mode=sandbox payment_mode=sandbox
```

Four background loops start with it (`main.go:52,55,58,62`): satellite refresh, export rendering,
revocation republication, and evidence pruning. **A server that is up but idle is doing work you
can see in the logs**; export jobs and anchors only advance while this process runs, which is why
item 4 of `TODO.md` needs a worker tick rather than a request.

Demo accounts are whatever `backend/internal/seed/seed.go` creates; the password is the value of
`DEMO_SEED_PASSWORD` (`backend/internal/config/config.go:178-179` refuses to boot seeding with it
empty — `demo123` below is only an example):

| Login (all `@demo.baharimrv.local`) | Role code the API returns | Display name | `seed.go` |
|---|---|---|---|
| `manager` | `project_manager` | Halima Rasid | `:89` |
| `amina`, `juma` | `field_monitor` | Amina Thurei, Juma Mbacke | `:58,60` |
| `verifier` | `independent_verifier` | Dr. Peter Mwaka | `:94` |
| `buyer` | `carbon_buyer` | Kaskazi Coast Ltd | `:95` |
| `finance` | `finance_operator` | Zawadi Omar | `:96` |
| `admin` | `platform_administrator` | BahariMRV Administrator | `:97` |
| `hamisi.manager` | `project_manager` | Hamisi Mwangi — the Gazi Bay project | `:266` |
| `said`, `fatuma` | `field_monitor` | Said Bakari, Fatuma Ali | `:65,67` |

These are not labels read off a model file: the server above was seeded and every one of these
accounts was signed in with `POST /api/v1/auth/login`, which returned 200 and the role code shown —
once the seed had finished, which is not the same moment the server became reachable.
Note the codes are not the prose names — a client that matches on `"admin"` or `"manager"` instead of
`platform_administrator`/`project_manager` will silently treat an administrator as an ordinary user.

### 5. Test the API

Seeding does not block start-up: `internal/app/app.go:144-152` runs `seed.Run` in a goroutine so the
listener passes health checks while identities are provisioned, and a failure surfaces only as a
`slog.Warn("demo seed failed")` line. Measured on a fresh database with `SEED_DEMO_DATA=true`,
`GET /healthz` answered 200 at **0.17 s**, and `POST /api/v1/auth/login` for the last account the
seeder writes — `fatuma` — returned 401 at 0.17 s and 0.33 s and 200 only at **0.76 s**. The comment
there budgets **10-30 s** for the `CHAIN_MODE=iota` path, where every account is a testnet transaction. A script that logs in the moment health turns green therefore gets `401 invalid_credentials` on
whichever account the seeder has not written yet, and a boot with no log noise can still have no data.
Poll a demo login rather than trusting `/healthz`.

The same script then hits the second limit: auth routes are IP-throttled at `AUTH_RATE_PER_MINUTE`,
which defaults to **10** (`config.go:250`), and the throttle answers `429 rate_limited` with
`Retry-After: 60` (`internal/httpx/middleware.go:132-133`). Signing in as all ten demo accounts in one
minute is already ten requests — measured as requests 1-10 returning 200 and 11-14 returning 429. Raise `AUTH_RATE_PER_MINUTE` for a test harness; do not raise it in a
deployment, because it is the only thing between a script and the password hasher.

```bash
# Health check — the root route is /healthz; /api/v1/health is the same handler under v1
# (`backend/internal/api/router.go:118` and `:130`). Plain `/health` answers 404.
curl http://localhost:8080/healthz

# Login with demo account
curl -X POST http://localhost:8080/api/v1/auth/login \
  -H "Content-Type: application/json" \
  -d '{"email":"manager@demo.baharimrv.local","password":"demo123"}'
```

---

## Android Setup

### 1. Open Project

```bash
cd android
```

Open Android Studio → Open → Select the `android` folder.

### 2. Configure local.properties

```bash
cp local.properties.example local.properties
```

Edit `local.properties`:

```properties
# For Android Emulator (10.0.2.2 maps to host's localhost)
BAHARIMRV_API_BASE_URL=http://10.0.2.2:8080

# For Physical Device on same network
# BAHARIMRV_API_BASE_URL=http://192.168.1.100:8080

# SSO (leave empty for development, native login only)
JAHAZI_ISSUER_URL=
JAHAZI_CLIENT_ID=
JAHAZI_REDIRECT_URI=

# No map key. The satellite basemap renders OpenStreetMap raster tiles through osmdroid and the
# NDVI tiles come from BAHARIMRV_API_BASE_URL above. `grep -rn "GOOGLE_MAPS\|gms" android/`
# (excluding build output) finds no Maps SDK dependency, no manifest placeholder, and no key
# reference — matching the MAPPING note in local.properties.example.
```

**Finding your local IP (for physical device testing):**

```bash
# macOS/Linux
ifconfig | grep "inet " | grep -v 127.0.0.1

# Windows
ipconfig | findstr IPv4
```

### 3. Sync Gradle

Android Studio will prompt you to sync. Click "Sync Now".

If there are issues:

```bash
./gradlew clean
./gradlew build --refresh-dependencies
```

### 4. Run the App

1. Create an Android emulator (if you don't have one):
   - Tools → Device Manager → Create Device
   - Choose Pixel 5 or similar
   - System Image: API 35 to match `compileSdk`/`targetSdk = 35` (`app/build.gradle.kts:25,31`); `minSdk = 26` (`:30`) is the oldest device that installs

2. Click Run (green play button) or press `Shift+F10`

3. Login with demo account:
   - Email: `manager@demo.baharimrv.local`
   - Password: `demo123`

---

## Running with Demo Data

### What Demo Data Includes

When `SEED_DEMO_DATA=true`, the backend creates:

**Users (all password: `demo123`):**
- `manager@demo.baharimrv.local` - Project Manager
- `amina@demo.baharimrv.local` - Field Monitor (Plot 1)
- `juma@demo.baharimrv.local` - Field Monitor (Plot 2)
- `verifier@demo.baharimrv.local` - Independent Verifier
- `buyer@demo.baharimrv.local` - Carbon Credit Buyer
- `finance@demo.baharimrv.local` - Finance Operator
- `admin@demo.baharimrv.local` - Platform Administrator

**Project:**
- "Mikoko Park mangrove restoration (demo)"
- 2 sites, 2 plots with GPS coordinates (Kenyan coast)
- Demo methodology with survival threshold

**Monitoring Records:**
- Plot 1: 388/420 alive, Rhizophora mucronata
- Plot 2: 302/310 alive, Avicennia marina
- Photo evidence (placeholder images)
- GPS coordinates with realistic accuracy

**Activities:**
- Plot 1: Completed and awaiting verification
- Plot 2: Still under monitoring

**Marketplace:**
- 1 credit batch of 100 tCO2e (`seed.go:368-386`), created through the **sandbox** adapter:
  `RegistryName: "Sandbox registry (no external confirmation)"`, `AdapterMode: "sandbox"`,
  serials `SANDBOX-000001`–`SANDBOX-000100`, status `issued`.
- Listed at **35.00 USD** per tonne, `ProductType: "registry_issued"`, status `active`.
  It was never USD-per-tonne-vs-KES ambiguous in code — `Currency: "USD"` is written by the seeder —
  but say it plainly, because a marketplace demo whose price unit is misread becomes a price claim.
- The batch stays **unreconciled** on purpose. Nothing confirms it against a registry, so the
  marketplace treats it as unverifiable inventory rather than an issued credit; a demo walk-through
  that reports it as sold has exercised the wrong path. `GET /api/v1/marketplace/listings` returns it
  as `mode: "sandbox"`, `registry.status: "pending"`, `availableTonnes: "100.000000"`.

**Wallet:**
- 2 tourism revenue imports, 18,500.00 + 9,240.50 = **27,740.50 KES** (`seed.go:389-409`), each with
  a real `PayloadHash` (SHA-256 of external id + amount) so the integrity check has something to bite.
  `GET /api/v1/projects/{id}/wallet` as the manager returns `tourismContributions: 27740.50 KES` with
  `carbonCreditSales` and `communityShare` both `0.00` — the demo has money coming in from tourism and
  nothing from a credit sale, which is the honest state of the marketplace.

**Not in the original list, but seeded:** a second project, **Gazi Bay Mangrove Restoration (demo)**
— manager `hamisi.manager`, monitors `said` and `fatuma` (`seed.go:64-69`), project and plots `GAZI-P1`/`GAZI-P2` (`seed.go:226-236`),
`:226-236`). It reuses the Mikoko methodology — the comment at `seed.go:273` still names `MED-MANGROVE-DEMO` while the query at `:276` asks for `MED-MANGROVE-STD`, and `:276` is the code that runs — so **Mikoko must seed first**, and
its block runs separately and is allowed to fail: a transient IOTA testnet error logs
`Gazi Bay demo seed incomplete — will retry on next startup` (`seed.go:154-158`) instead of aborting boot.

**A seeding run is not purely local.** Every account goes through `identities.Initialize` and
`identities.EnsureProvision` (`seed.go:170-173`). With the default `CHAIN_MODE=sandbox` that is
in-process and offline. With `CHAIN_MODE=iota` it publishes to the testnet, so a developer who
copies a deployment `.env` into `backend/.env` will provision ten demo identities against the
testnet — the ten `demoEmail` logins, one `account` call each — and may see seeding stall on network
errors. Keep `CHAIN_MODE=sandbox` unless you are testing the chain path.

### Exploring Demo Data

**As Manager:**
1. Login: `manager@demo.baharimrv.local` / `demo123`
2. View dashboard with project metrics
3. Navigate to Monitor tab
4. See monitoring records from field staff
5. Go to Credits tab → Verification section
6. Review the completed activity
7. Check Wallet for tourism revenue

**As Monitor:**
1. Login: `amina@demo.baharimrv.local` / `demo123`
2. View assigned plots
3. Capture new monitoring record
4. Test offline capture (enable Airplane mode)
5. Test sync when back online

**As Verifier:**
1. Login: `verifier@demo.baharimrv.local` / `demo123`
2. Review evidence packages
3. Approve or request corrections
4. Sign attestation

**As Buyer:**
1. Login: `buyer@demo.baharimrv.local` / `demo123`
2. Browse marketplace listings
3. Purchase credits
4. Retire credits for offset claims
5. Download retirement certificate

### Resetting Demo Data

```bash
# Stop the backend
# Delete the database
rm backend/baharimrv-local.db

# Restart the backend
cd backend
go run cmd/server/main.go
# Demo data will be re-seeded
```

---

## Testing SSO Locally

OAuth redirects require publicly reachable URLs, which localhost isn't. Use a tunneling service:

### Option 1: ngrok (Recommended)

1. Install ngrok: [https://ngrok.com/download](https://ngrok.com/download)

2. Start ngrok tunnel:

```bash
ngrok http 8080
```

You'll get a URL like: `https://abc123.ngrok.io`

**Note:** The Android app is configured to use HTTP/1.1 for ngrok compatibility (some ngrok versions have HTTP/2 framing issues). This is set in `AppModule.kt` with `.protocols(listOf(Protocol.HTTP_1_1))`.

3. Update backend `.env`:

```bash
PUBLIC_BASE_URL=https://abc123.ngrok.io
OIDC_ISSUER=https://abc123.ngrok.io
```

4. Restart backend

5. Update Android `local.properties`:

```properties
BAHARIMRV_API_BASE_URL=https://abc123.ngrok.io
JAHAZI_ISSUER_URL=https://abc123.ngrok.io  # Or real Jahazi URL
JAHAZI_CLIENT_ID=dev_client_id
JAHAZI_REDIRECT_URI=baharimrv://auth/callback
```

6. Register redirect URI with Jahazi (or your test OAuth server)

7. Test SSO flow in the app

### Option 2: localhost.run

```bash
ssh -R 80:localhost:8080 localhost.run
```

Similar process as ngrok.

### Mock SSO Server

For testing without real Jahazi integration:

```bash
# Mock OAuth2/OIDC provider
docker run -p 8080:8080 ghcr.io/navikt/mock-oauth2-server:latest
# issuer: http://localhost:8080/default
```

`ghcr.io/oauth2-proxy/mockoidc` was the image named here before, and it is not pullable from GHCR:
the anonymous token endpoint answers `403 DENIED` for that repository while it grants a pull token for
`ghcr.io/navikt/mock-oauth2-server`, whose `manifests/latest` then answers 200 with a real manifest list
(measured 2026-12-31 against the registry APIs). Read that as "this namespace is not served there", not
as proof the repository never existed — `ghcr.io/library/redis` answers the same 403, and the Docker Hub
API returns 404 for both names, so neither is reachable by its documented path either. **The pull itself
is unverified from this machine: there is no Docker daemon here**, so the replacement image was confirmed
to exist, not to run.
`navikt/mock-oauth2-server` serves tokens under a per-realm path, hence `/default` in the issuer.

Point the backend at it with `OIDC_ISSUER=http://localhost:8080/default` — `config.go:246` defaults
the issuer to `PUBLIC_BASE_URL` when unset, which is why a tunnel without it silently issues tokens
against the wrong host. On the handset, all four of `BAHARIMRV_API_BASE_URL`, `JAHAZI_ISSUER_URL`,
`JAHAZI_CLIENT_ID`, `JAHAZI_REDIRECT_URI` must be non-blank for `BuildConfig.AUTH_CONFIGURED`
(`app/build.gradle.kts:37-42,48`); one empty value and the app falls back to native login only.
Note that `SEED_DEMO_DATA` also registers a client id `baharimrv-local-web` for the local web sibling
(`seed.go:412-414`) — that is BahariMRV acting as the *provider*, not the Jahazi client.

---

## Development Workflow

### Backend Development

**Project Structure:**

```
backend/
├── cmd/server/main.go   # Entry point: config, app.Build, four background loops, graceful stop
├── internal/
│   ├── api/             # gin router + handlers (the only route documentation; see TODO)
│   ├── app/             # composition root: wires every service, largest test package
│   ├── auth/            # sessions, OIDC, Jahazi federation + silent refresh
│   ├── config/          # env loading and the production refusals
│   ├── database/        # gorm open + the migration runners
│   │   └── migrations/  #   postgres/ (26 .sql) and sqlite/ (25 .sql), paired 34d6119
│   ├── models/          # gorm models
│   ├── identity/        # DID provisioning over HTTP against the identity hub, not this chain package
│   ├── chain/           # chain adapter + sandbox/iota modes
│   ├── provenance/      # anchors, attempts, revocation run loop, canRetry
│   ├── mrv/             # projects, plots, activities, project boundary
│   ├── verification/    # verification requests ("in_review" is written at verification/service.go:655)
│   ├── evidence/ proof/ # uploads, manifests, integrity, PDF/SVG rendering
│   ├── satellite/       # pass window placeholder + NDVI tiles (10 test files)
│   ├── market/ money/   # listings, retirement, decimal quantities
│   ├── payments/        # M-Pesa / Stripe + sandbox
│   ├── notifications/   # in-app feed + SMS/email log stubs (TODO item 7)
│   ├── exports/         # CSV artefact jobs (rendered off the request path)
│   ├── jahazi/ geo/ canon/ domain/ environment/ httpx/ seed/
└── tmp-mrv-server       # 26 MB Mach-O build artifact; untracked in `a5002e0`, now
#                      ignored by `.gitignore:26` — the blob is still in history (item 19)
```

Migration SQL lives under `internal/database/migrations/{postgres,sqlite}` and is compiled into the
binary (`//go:embed migrations/postgres/*.sql migrations/sqlite/*.sql`, `internal/database/database.go:17`),
so it is never read from a `backend/migrations/` directory — that path is not in this repository.
The two sets hold 24 and 23 files, and the gap is one file rather than a different schema: Postgres
carries `000010_satellite_tile_zoom.sql`, an `ADD COLUMN IF NOT EXISTS` for `tile_min_zoom`/`tile_max_zoom`
that SQLite has no use for because its `000009_satellite_ndvi_overlay.sql:47` already creates those
columns in the `CREATE TABLE`. From 000010 onward every Postgres number sits one higher than its SQLite
twin (`000024_account_closure.sql` ↔ `000023_account_closure.sql`), only the first nine filenames match,
and none of those nine is byte-identical — the dialects are separate files, not a shared one. So a
migration for one driver has to be written again for the other using the next number in *that* sequence;
that parity is TODO item 14, and Postgres is only exercised on demand.

**Hot Reload:**

```bash
# Install air for hot reload
go install github.com/cosmtrek/air@latest

# Run with hot reload
air
```

**Testing:**

```bash
# Run all tests
go test ./...

# Run with coverage
go test -cover ./...

# Run specific test
go test ./internal/auth -v
```

### Android Development

**Project Structure:**

```
android/app/src/main/java/ke/co/baharilink/baharimrv/
├── data/
│   ├── local/           # Room (baharimrv.db, MIGRATION_1_2 … MIGRATION_4_5), DataStore, per-account scoping
│   ├── remote/          # Retrofit Api.kt + DTOs
│   └── repository/      # ProjectRepository, MonitoringRepository, ...
├── domain/              # Pure functions the unit tests target (AnchorState, ListingEdit, ...)
├── di/                  # Hilt modules; AppModule.kt pins HTTP/1.1 on the OkHttp clients
├── ui/
│   ├── auth/ home/ monitor/ credits/ wallet/ profile/      # as before
│   ├── planting/        # activity list, detail report, new-activity form
│   ├── marketplace/ verification/ notifications/ satellite/
│   ├── onboarding/ projects/ components/ theme/ moduleentry/
│   └── AppRoot.kt RoleNavigation.kt ShellViewModel.kt UiText.kt
└── sync/                # WorkManager sync
```

`domain/` is where the honest-state rules live, because it is the only layer the JVM tests can
reach without a device: `AnchorState.kt` refuses to read a platform row state as a chain
confirmation, `ListingEdit.kt` refuses to send a no-op patch, `VerifierAssignment.kt` refuses a
non-UUID verifier id. New business rules belong there, not in a composable.

**Run Tests:**

```bash
# Unit tests (JVM + Robolectric) — this is the whole automated test surface
./gradlew test

# The gate CI and this repository actually use: compile + unit tests, forced re-run
./gradlew :app:compileDebugKotlin :app:compileDebugUnitTestKotlin :app:testDebugUnitTest --rerun-tasks

# Specific test
./gradlew testDebugUnitTest --tests '*SyncMappingTest'
```

**Do not run `./gradlew connectedAndroidTest`.** There is no `android/app/src/androidTest` source
set — `ls android/app/src/androidTest` → No such file or directory, re-checked at `9e26523` — so the
task builds an empty apk and the only honest outcome is that nothing was verified, which is easy to
mistake for a pass. `testInstrumentationRunner` is still configured
(`app/build.gradle.kts:34`), which is what made the old instruction look plausible. Instrumented
coverage is TODO item 15; it needs both a source set and a device or emulator, and neither exists
here.

**Lint and Format:**

```bash
# Android Lint — the only style/static check wired into this module
./gradlew lintDebug
```

There is **no** formatter task. `ktlint` and `spotless` appear nowhere in
`android/build.gradle.kts`, `android/settings.gradle.kts` or `android/gradle/libs.versions.toml`,
so `./gradlew ktlintFormat` fails with "task not found" rather than formatting anything. Kotlin
style in this repo is matched to the surrounding file by hand; the same gap on the two web packages
is TODO item 13.

### Database Inspection

**SQLite (development):**

```bash
# Install sqlite3
brew install sqlite  # macOS
sudo apt install sqlite3  # Ubuntu

# Open database
sqlite3 backend/baharimrv-local.db

# List tables
.tables

# Query users
SELECT id, email, role, status FROM users;

# Exit
.quit
```

**Room Database (Android):**

```bash
# Pull from emulator
adb exec-out run-as ke.co.baharilink.baharimrv cat \
  /data/data/ke.co.baharilink.baharimrv/databases/baharimrv.db \
  > baharimrv-android.db

# Open with sqlite3
sqlite3 baharimrv-android.db
```

### API Testing

**Postman Collection:**

Create a collection with common requests:

```json
{
  "info": { "name": "BahariMRV API" },
  "item": [
    {
      "name": "Login",
      "request": {
        "method": "POST",
        "url": "{{baseUrl}}/api/v1/auth/login",
        "body": {
          "mode": "raw",
          "raw": "{\"email\":\"manager@demo.baharimrv.local\",\"password\":\"demo123\"}"
        }
      }
    },
    {
      "name": "Get Profile",
      "request": {
        "method": "GET",
        "url": "{{baseUrl}}/api/v1/auth/me",
        "header": [{"key": "Authorization", "value": "Bearer {{token}}"}]
      }
    }
  ]
}
```

**curl Examples:**

```bash
# Login and save token
TOKEN=$(curl -s -X POST http://localhost:8080/api/v1/auth/login \
  -H "Content-Type: application/json" \
  -d '{"email":"manager@demo.baharimrv.local","password":"demo123"}' \
  | jq -r '.sessionToken')

# Get the signed-in user — the read route is /auth/me (`router.go:157`).
# /users/me exists only as PATCH (`router.go:158`); a GET there answers 404, not 405, because
# `gin.New()` (`router.go:85`) leaves `HandleMethodNotAllowed` off and the custom `NoRoute` handler
# (`router.go:334-337`) owns every unmatched path. Measured against the running server.
curl -H "Authorization: Bearer $TOKEN" \
  http://localhost:8080/api/v1/auth/me

# Get project dashboard
curl -H "Authorization: Bearer $TOKEN" \
  http://localhost:8080/api/v1/projects/{project-id}/dashboard
```


### How a change gets verified here

Three evidence gates run in CI and are the only verification machinery in this repository:
`scripts/check-npm-advisories.py` with `scripts/npm-advisory-baseline.json` (the `advisories` job in
`web.yml`), `scripts/check-migration-parity.py` (`go.yml`, and again in `repo-hygiene.yml`), and
`scripts/check-tracked-artifacts.sh` (`repo-hygiene.yml`). ESLint runs through `npm run lint` in both web
jobs. Everything else that certified a change here — a per-slice `/tmp/bmrv-<name>/{gen.py,apply.py,verify.sh,before/}`
harness — lives on one laptop under `/tmp` and disappears on the next restart.

That split is deliberate (TODO item 20). A verifier whose assertions compare a line count, a hash, a step
census or a file's bytes to a working tree is true on the day it ran and silently false afterwards: when
item 13's ESLint install and item 21's advisory job rewrote `TODO.md` and `web.yml`, six of those scripts
reported failures in slices that had not changed. Checked in, they would read tomorrow as a passing test
suite for a tree that no longer exists — worse than absent. What is durable is the measurement, so
`TODO.md` publishes every figure with the commit it was taken at, and this file says plainly that the
scripts behind those figures cannot be reproduced.

Two rules make the next harness worth writing:

1. Never replay a patch against the checkout once the slice has landed. Seed a copy —
   `git archive <commit> | tar -x -C "$SEED"` — and run the patch with `BMRV_ROOT="$SEED"`, then assert that
   `git status --porcelain` reports the same paths before and after. That last claim is the one that matters:
   a verifier should not be able to edit the thing it is measuring.
2. When a later slice invalidates a published figure, re-point the old assertion at the blob that carried it
   (`git show <commit>:TODO.md`) and add the live equivalent next to it. Deleting the check, or widening its
   equality to accept whatever the tree now says, destroys the only record of what was measured when.
   If the blob cannot be found, degrade to a named SKIP that says what is unknown.

---

## Troubleshooting

### Backend Issues

**"Port 8080 already in use"**

```bash
# Find process using port 8080
lsof -i :8080  # macOS/Linux
netstat -ano | findstr :8080  # Windows

# Kill the process
kill -9 <PID>  # macOS/Linux
taskkill /PID <PID> /F  # Windows

# Or use a different port
PORT=8081 go run cmd/server/main.go
```

**"Database locked"**

SQLite is single-writer. Close other connections or use PostgreSQL:

```bash
# Install PostgreSQL
brew install postgresql@14

# Create database
createdb baharimrv-dev

# Update .env
DATABASE_URL=postgresql://localhost:5432/baharimrv-dev?sslmode=disable
```

**"Demo seed password required"**

Set in `.env`:

```bash
DEMO_SEED_PASSWORD=demo123
```

### Android Issues

**"BuildConfig.AUTH_CONFIGURED is false"**

Check `local.properties` has all four SSO variables set (or leave all empty for native-only auth).

**"API call failed: Unable to resolve host"**

- Emulator: Use `http://10.0.2.2:8080`, not `localhost`
- Physical device: Use your computer's local IP, ensure same WiFi network
- Check backend is running: `curl http://localhost:8080/healthz` (root) or `curl http://localhost:8080/api/v1/health`

**"Map not loading"**

There is no Google Maps in this app, so there is no key to set and no SDK to enable. The basemap is
OpenStreetMap raster tiles fetched by osmdroid, which needs the handset to reach `tile.openstreetmap.org`;
the NDVI overlay is authenticated and comes from the backend, so a blank overlay with a working
basemap means the session or the tile route, not a missing key.
- Check internet on the device/emulator (`adb shell ping -c 1 tile.openstreetmap.org`).
- Check the tile endpoint on the host: `curl -I https://tile.openstreetmap.org/12/3413/2166.png`.
- Check `BAHARIMRV_API_BASE_URL` points at a reachable backend — NDVI tiles are served by it.

**"Room migration error"**

`Room.databaseBuilder` declares all four migrations (`MIGRATION_1_2` through `MIGRATION_4_5`) and **no**
`fallbackToDestructiveMigration()` (`di/AppModule.kt:50-54`), so an unmigrated schema version throws
rather than silently wiping the database. That crash is the safety feature: unsynced field captures
live only in this file.

For a development handset, discarding it is usually fine — but it is a choice, not a fix:

```bash
adb uninstall ke.co.baharilink.baharimrv   # destroys any capture still in the outbox
# Then run from Android Studio again
```

If the device has unsynced evidence, pull it first
(`adb exec-out run-as ke.co.baharilink.baharimrv cat databases/baharimrv.db > before.db`), or write
the missing `Migration` instead. Schema JSON is exported to `app/schemas` via the KSP
`room.schemaLocation` argument (`app/build.gradle.kts:54-58`, the argument at `:55`), so a migration can be reviewed against
the committed previous version rather than guessed.

**"WorkManager sync not triggering"**

Force sync from UI or manually:

```bash
adb shell am broadcast \
  -a androidx.work.impl.background.systemjob.SystemJobService.ACTION_SCHEDULE_WORK \
  -n ke.co.baharilink.baharimrv/androidx.work.impl.background.systemjob.SystemJobService
```

### Common Build Errors

**"Cannot resolve symbol 'BuildConfig'"**

```bash
./gradlew clean
./gradlew build
# Or Build → Clean Project → Rebuild Project in Android Studio
```

**"Execution failed for task ':app:kspDebugKotlin'"**

Room schema issue. Check entity classes for errors.

```bash
./gradlew clean
# Fix entity annotations
./gradlew build
```

---

## Next Steps

- Read [DEPLOYMENT.md](./DEPLOYMENT.md) for production deployment
- Read [SSO_INTEGRATION.md](./SSO_INTEGRATION.md) for Jahazi SSO setup
- Read [SPEC.md](./SPEC.md) for product specification
- Read [chain/CHAIN.md](./chain/CHAIN.md) for what the eight Move modules actually do and
  [chain/CHAIN_SPEC.md](./chain/CHAIN_SPEC.md) §13.1 for the testnet ledger state, measured rather
  than intended — including the fact that every counter on this package is still 0
- Check [TODO.md](./TODO.md) for enhancement roadmap

---

## Support

For development questions:
- GitHub Issues: [komarov3/baharimrv](https://github.com/komarov3/baharimrv/issues) — the repository
  this checkout pushes to (`git remote -v`). The `baharilink` organisation has no `baharimrv`
  repository yet, so an issues link pointing there 404s for anyone following the guide.
- Email: dev@baharilink.co.ke

There is no chat workspace to link, so the previous placeholder ("[Slack/Discord link]") has been
dropped rather than left for someone to fill in later: a guide that ships a template placeholder is a
guide that will still contain one at the next review.
