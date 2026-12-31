# BahariMRV TODO & Enhancement Tracker

**Last verified:** 2026-12-31 against commit `7afef3a feat(notifications): persist the in-app feed and expose it over the API`, re-read the same day against `159fa51`, again against `8e74ba5`, again against `9e26523`, and again against `a5002e0`, and again against `bf31015` — the current `main` head. Items 14, 16, 18 and 19 were re-measured at `a5002e0` rather than carried forward, and the `DEVELOPMENT.md` claims this file makes about that document were re-checked against the document itself, and the test counts in this file are counts from that tree with the command that produced them, not from the December 2024 revision this document replaced.

**Landed after the review below** (each was committed with the checks it could actually run):
`07a5501` export jobs render into downloadable CSV artefacts · `5208e33` disputes and
corrections close from the console · `4fc8092` stopped tracking the duplicated
`web/node_modules 5.56.17 AM/` · `e4ca73f` the web verification panel reads the API
instead of the mockup · `e9d44b9` both consoles get Dockerfiles + fly.toml ·
`ae92795` revocation is real in both directions and the console shows ledger state ·
`b4adf5a` the alert feed surfaces on Android Home with an unread badge ·
`c813204` the admin console can actually perform those admin actions ·
`7d59f5d` CI workflows + reproducible `chain/` · `159fa51` a committed KMS key was untracked ·
and since that list was first written: `644eac3` stale TODO rewrite · `71706a8` gofmt sweep ·
`f8f3ec6` subject data export, account closure and admin suspension on the backend ·
`0a8e615` the same export and closure on the web profile page · `9dbeb3b` a real contributor Merkle root plus
evidence/tile pruning · `d09dc1e` Android caches scoped per account and purged on sign-out ·
`9cc716d` the console Users page distinguishes suspension from closure ·
`c54a741` admin config/alert/anchor mutations refuse silent no-ops · `8e74ba5` anchor retry re-submits
for real and the console grew its action column · `f8a105f` this file's own gofmt and CI claims
corrected against the workflow files · `2ef1248` the Android detail screen reads anchor state from
the server's `readback` instead of a stored flag · `9fa640e` the chain docs describe the eight modules
that exist · `e18c8bc` the deployment status quotes the live ledger instead of guessing · `9e26523` items 16 and 18 restated from measurements taken on that tree · `4d86945` `DEVELOPMENT.md` rewritten against the server's measured behaviour instead of remembered defaults · `a5002e0` the tracked 26 MB build binary untracked (item 19) · `bf31015` item 19 and the `DEVELOPMENT.md` pointer closed against their own commits.

**Supersedes:** the December 2024 revision, which was materially wrong (it described "2 test files" for Android and "4 test files" for the backend; the tree has 42 Android unit-test files (`find android/app/src/test -name '*Test.kt'`) and 51 Go test files (`git ls-files 'backend/***_test.go'`), and it claimed a Google Maps API key was wired into `build.gradle.kts` when no Maps dependency, manifest placeholder, or `GOOGLE_MAPS_API_KEY` reference exists anywhere under `android/`).

Every line below carries the path (and where useful the line) that was actually read on 2026-12-31. Status markers:
**[done]** verified working · **[partial]** works in some modes or is unwired · **[not started]** nothing implements it · **[in flight]** someone is editing it right now.

---

## ⚠️ What could not be machine-verified on 2026-12-31

Checked here: `go build ./...`, `go vet ./...`, `go test -count=1 ./...` (all exit 0 on a clean `git archive HEAD` export), `gofmt -l`, `iota move build` and `iota move test` with IOTA CLI 1.38.2, the Move.toml path checks, and YAML parsing of all four workflows.

Not checkable on this machine, so treat as **runner-unverified**:
- No GitHub Actions workflow has ever executed — there is no runner here and nothing has been pushed. The first push is the real test, so expect it to surface failures rather than green.
- No container runtime (`docker`/`podman` absent) and no `flyctl`, so the two console images in `e9d44b9` have never been built or deployed, `nginx.conf` was never parsed by nginx, and the Postgres service job in `go.yml` has never started a database.
- No Postgres server of its own either, so the 24 Postgres migrations remain unproven end-to-end, and their numbering is offset from SQLite by one after `000009` (item 14).
- No Android emulator and no attached device, so nothing in `android/` has ever been seen on a screen (item 15), and no release build or signing has been exercised.
- No `iota client` profile with gas, so nothing was published or anchored during this work.

**Corrected on 2026-12-31, because two of the bullets above were false.** This section claimed
`node`/`npm`/`npx` were absent and that no working JDK existed (`/usr/bin/java` is a stub). Both
were wrong for the same reason: the toolchain lives outside the PATH, not outside the machine.
`export PATH=/tmp/bmrv-toolchain/node22/bin:$PATH` gives Node 22.14.0 with npm and npx;
`source /tmp/bmrv-toolchain/env.sh` gives Go 1.27.5, OpenJDK 17 and Gradle 8.9. Since then both
React consoles have been typechecked, unit-tested and built for real, and
`:app:assembleDebug :app:testDebugUnitTest` runs (39 test classes, 267 tests). The repo is an npm
workspaces monorepo, so dependencies hoist into the **root** `node_modules`;
`admin-dashboard/node_modules` does not exist and does not need to. One Gradle trap worth
recording: a plain re-run reports `BUILD SUCCESSFUL` with everything `UP-TO-DATE` without
executing a single test, so confirm with `--rerun` and the XML result timestamps.

---

## 🔴 Must Do (blocks a trustworthy release)

> Item 17 (a KMS key-encryption key committed since the initial commit) is also critical. It is
> numbered where it was found so the cross-references in this file keep pointing at the right item.

### 1. Run the new CI once and fix what it reports
**Priority:** Critical · **Component:** Release engineering · **Status:** [in flight]
`.github/workflows/{go,android,web,chain}.yml` were written in `7d59f5d`, and **no GitHub-hosted run of any of them has ever happened**: there is no `gh` here and no Actions history to read. So "run the CI" was executed the only way this machine allows — each workflow's own commands copied verbatim out of the YAML and run locally. Expect the first hosted run to surface failures this cannot see. Two known mismatches to watch: `chain.yml` pins IOTA CLI 1.19.1 while `chain/Move.lock` was written by 1.38.2 (`chain/Move.lock:24`; the build job dodges it by compiling in a copy that receives no lock), and `go.yml` installs Go from `backend/go.mod` (`go 1.25`) while the gofmt list in item 2 came from 1.27.5.
`deploy/` and `start.sh` contain no CI hooks (`start.sh` runs `npm install` only inside `executor/`, at `:101` and `:111`, both behind `WITH_CHAIN`), so this is the repo's first automated gate.

**`go.yml` — the `test` job passed here, with its own commands.** From `backend/` on the Go version `go-version-file` selects — `GOTOOLCHAIN=go1.25.5`, which makes the host's 1.27.5 re-exec `/tmp/bmrv-gomodcache/golang.org/toolchain@v0.0.1-go1.25.5.darwin-arm64` and report `go version go1.25.5 darwin/arm64` (the same commands under `GOTOOLCHAIN=local` run 1.27.5, so naming the patch is what makes the run comparable to CI at all) — `go vet ./...` exit 0, `go build ./...` exit 0, and the pipeline at `go.yml:80` verbatim — `set -euo pipefail`, then `go test -count=1 -json ./...` — exit 0 with **19 packages with tests and 8 without, 289 top-level tests (288 pass, 1 skip) plus 131 subtests, 0 failures**; 152.6s of package time with `internal/app` at 111.9s in the run this cites, against 158.3s and 120.1s in the earlier one, so the counts are the claim and each timing is a single observation. That one skip is `TestPostgresSatelliteTileZoomUpgrade` (`internal/database/database_test.go:112`), the test `postgres-parity` exists to run; `-run 'Postgres'` matches it and `TestSplitKeepsThePostgresDoBlockWhole` (`:247`), which needs no database and never skips, so the parity job cannot report "no tests to run". `gofmt -l` over `backend/` is empty under both 1.25.5 and 1.27.5, so `gofmt-backlog` would print "Repository is gofmt-clean". `go mod verify` → "all modules verified"; 53 `*_test.go` files are tracked, superseding the 51 read against `e18c8bc` in the release-readiness list below.

**`android.yml` — both gradle commands run verbatim, and in the CI build configuration rather than mine.** `android/local.properties` was moved aside first so the runner's absence of it is what gets built: `:app:assembleDebug` produced `android/app/build/outputs/apk/debug/app-debug.apk` (24,517,840 bytes), which is what `if-no-files-found: error` at `android.yml:99` needs, and it regenerated `BuildConfig` to `API_BASE_URL = ""` / `AUTH_CONFIGURED = false` (`:13`/`:15`), proving the `config()` claim at `android.yml:73-77` by observation instead of by reading. `:app:testDebugUnitTest` → **48 suites / 331 tests / 0 failures / 0 errors / 0 skipped**, XMLs at the `:89` artifact path all timestamped after the newest edited source, so this is not an UP-TO-DATE echo. `settings.gradle.kts` declares only `google()`, `mavenCentral()` and `gradlePluginPortal()` under `FAIL_ON_PROJECT_REPOS`, with no `file://` or machine-local repository and no `/Users/` path in any build file — so the offline run here resolved from a cache of the same public coordinates a runner will use. `android/app/src/androidTest` does not exist and no product flavor or signing config is referenced by the debug build.

**`chain.yml` — the `manifest` job's three steps ran as written and passed; the fragile pin is genuinely correct.** The absolute-path grep (`:64-79`) finds nothing in the effective manifest, the identity step (`:99-113`) reports `bahari_identity` inactive and emits its notice, and `git ls-remote` still resolves `v1.19.1` to `fa39361cc6382e962c3ca059e773d76d19373b85` with HTTP 200 for the framework `Move.toml` at that tag (`:89-94`). New and worth more than the rest: the sha256 at `chain.yml:50` was re-checked against upstream's own `checksum.txt` for `iota-v1.19.1-linux-x86_64.tgz` (487 bytes, fetched) and matches byte-for-byte, so `sha256sum -c` at `:127` will not be what breaks the first run. `iota move build` exit 0 and `iota move test` exit 1 on unbound `bahari_identity::identity` stand as recorded in this file's header; see item 3.

**`web.yml` — nothing in it has executed and nothing can here.** No node, npm or npx, so both jobs' `npm ci`, typecheck, vitest and build steps are unverified. The static half that was checkable: the single root `package-lock.json` (lockfileVersion 3, 416 `packages` entries) contains `""`, `web`, `admin-dashboard` and `executor`, and its recorded dependencies match each manifest entry-for-entry — web 21, admin-dashboard 13, executor 7, 0 missing, 0 unexpected, 0 version drift. Both packages set `environment: 'jsdom'` and `setupFiles: ['./src/test/setup.ts']` and both setup files exist; neither overrides vitest's `include` (`web/vite.config.ts:14` extends `exclude`, for a Finder-duplicated dependency copy that CI never sees). web has 2 spec files / 10 `it`/`test`; admin-dashboard 3 / 23.

**Auditing the four files against the tree found four claims that were false the day they were committed, and all four are now corrected in these comments.** (1) `web.yml` said admin-dashboard had "no *.test.ts files" and gated its test step on the sentence with `--passWithNoTests`; `c813204` — an ancestor of `7d59f5d`, the same day — had landed all three specs, so the `else` branch was dead and the step could have gone green while running nothing. (2) `android.yml` said "35 files under `android/app/src/test/`" while the tree held 37. (3) `chain.yml` said the tracked `Move.lock` "still records /Users/... sources" — `7d59f5d` itself rewrote it to the git-pinned dependency, so it records none. (4) This item cited `start.sh` "lines 93 and 103" for its `npm install` calls, which are at 101 and 111; 93 is the ngrok check and 103 is an `else`. The common cause is a comment written from recall rather than from the file it describes, which is the defect this repository keeps rediscovering, and it is why the counts now say how to re-measure them.

**What no Mac can prove about these four files, which is why this item stays open.** A hosted runner's environment is not reproducible here: the `ubuntu-24.04` image's preinstalled `android-35` rev 2 and build-tools `35.0.0` (asserted from an image inventory, not the image), which Go patch `actions/setup-go@v7` picks for `go 1.25` (my 1.25.5 is not guaranteed), the npm that `setup-node@v7` ships, `gradle/actions/setup-gradle@v6` validating the committed `gradle-wrapper.jar`, `postgres:16` as a service container (no container runtime here, so `postgres-parity` has still never started a database and the 24 Postgres migrations stay unproven end-to-end), and `upload-artifact@v4` from checkout to download. All six action pins resolve to real tags (`actions/checkout@v7`, `setup-go@v7`, `setup-node@v7`, `setup-java@v6`, `gradle/actions/setup-gradle@v6`, `actions/upload-artifact@v4`), and all four files parse as YAML with 1/3/4/2 jobs — noting that a YAML 1.1 parser reads the `on:` key as boolean `true`, which is a parser quirk and not repo damage. The `move-test` job (`chain.yml:165`) has never run anywhere: it is schedule- and dispatch-only (`:37-39`, `:167`), and its loud failure is the design. Closing this item means one push and one read of the four checks, plus the first `workflow_dispatch` of `postgres-parity`.

### 2. `gofmt` backlog — closed
**Priority:** Medium · **Component:** Go backend · **Status:** [done]
Eight of the ten unformatted files were formatted (struct-literal alignment and one inline
interface type broken across lines by the formatter; `git diff --ignore-all-space
--ignore-blank-lines` showed no token change anywhere, `go build ./...` and `go vet` on the
seven touched packages exit 0, `go test -count=1 ./internal/geo ./internal/jahazi
./internal/mrv ./internal/auth ./internal/chain` all ok).
`internal/api/admin.go` was already fixed by the work in `c813204`. `71706a8` deliberately
stopped at eight files and left **`internal/config/config.go`** and **`internal/evidence/prune.go`**
to whoever was editing them. Both are clean because `9dbeb3b` rewrote them (`config.go` as part
of wiring the pruner, `prune.go` as a new file) and landed already formatted, so no separate
style commit was ever needed for them.
Re-measured on 2026-12-31: `(cd backend && gofmt -l .)` prints nothing across the whole module.
The version skew this item warned about is closed by measurement rather than assumed away — the
earlier notes here claimed CI could disagree because `go.yml` installs the version `backend/go.mod`
declares (`go-version-file` → `go 1.25`) while the local toolchain is 1.27.5. Both formatters were
run over the module: `GOTOOLCHAIN=go1.25.5 go env GOROOT` fetched the pinned toolchain into
`/tmp/bmrv-gomodcache` and its `gofmt -l .` is also empty. CI and local agree on this tree.
What `go.yml` actually does, corrected against the file rather than the commit message that
described it: `gofmt-pr` gates the files a pull request touches, and `gofmt-backlog` (`if: github.event_name != 'pull_request'`, `working-directory: backend`) runs
`gofmt -l .` over the whole Go module on `workflow_dispatch` and on pushes to `main` that touch `backend/**.go`,
`backend/go.mod`, `backend/go.sum`, the migrations or `go.yml` itself — there is no
`schedule:` trigger in `go.yml` (the only cron in `.github/workflows/` is `chain.yml:37-39`,
Mondays 03:30 UTC). So the full-module gate is not a weekly reminder that can be left red: it runs on
`main` and fails the run. Since the module is clean, `gofmt-backlog` should be green the first
time CI runs on `main` (checklist below), and both jobs now hold the line against new debt rather
than catching up on old.

### 3. `chain/` is now reproducible except for `bahari_identity`
**Priority:** Critical · **Component:** Move contracts · **Status:** [partial]
- ✅ `chain/Move.toml` no longer pins `/Users/Komarov/.move/...` (that directory does not even exist on this machine, so `iota move build` could not resolve it anywhere except the original laptop). `Iota` is now a git dependency at `rev = "v1.19.1"` → `fa39361cc6382e962c3ca059e773d76d19373b85`, confirmed by `git ls-remote --tags`, with the framework `Move.toml` reachable at that tag.
- ⬜ **`iota move test` cannot run on any machine, including CI.** `chain/tests/conservation_chain_tests.move:10,239` uses `bahari_identity::identity`; that package is published on testnet at `0x931ed065…acf9` (recorded in `executor/.env.example:31` and in `bahari_identity/Move.lock`: chain-id `2304aa97`, `published-version = "1"`), but its git source `github.com/komarov3/bahari-identity` at HEAD `5da6f8f3e1979d864c71400ccc48d71285998b30` still declares `Iota = { local = "/Users/Komarov/.move/…" }` and `bahari_identity = "0x0"`, and the `identity.move` that was actually published is uncommitted there. Pinning that commit would fail dependency resolution off this laptop, so the dependency is left **commented out with the reason** rather than invented.
- ✅ `chain/Move.lock` regenerated from the git-pinned manifest. The old file's three `source = { local = "/Users/…" }` entries are gone, and the `[env.testnet]` block (chain-id `2304aa97`, published id `0x43a3977b…0853`, `published-version = "1"`) was carried over by hand because that lock was the repo's only record of the published version.
  Verified rather than assumed: `iota move build` ran twice on throwaway copies of `chain/` — with the lock deleted, and then with the committed lock in place — exit 0 both times, and the lock was **byte-identical afterwards**, so the committed file is accepted by the compiler instead of being silently rewritten.
  Still open: CI pins CLI 1.19.1 and cannot write this lock, so `compiler-version = "1.38.2"` is a local artefact until a runner regenerates it.
- ✅ `chain/scripts/setup-deps.sh` deleted: it existed to populate the local path the git pin replaced, and its closing instruction (`iota move test --skip-fetch-latest-git-deps`) cannot work while the identity pin is missing.
- ✅ `chain/scripts/deploy-testnet.sh` no longer overwrites `Move.toml`. It used to replace the whole manifest with a two-line version that dropped the `bahari_identity` address, meaning a publish done through the script did not match a publish from the checked-in manifest. It now validates instead.
- ✅ `deploy/deploy-chain.sh`: `patch_move_toml`/`restore_move_toml` and their `trap` deleted, along with the framework variables they existed for. Its `run_tests` still gates `deploy` and still fails on the missing identity pin; the reason is now written where it happens.
  Not run: the script needs the `iota` CLI with a funded testnet profile, so no publish or AdminCap transfer was performed during this work.

### 4. Admin CSV exports work; the last mile is a real worker tick on a real database
**Priority:** Medium · **Component:** Go backend / admin console · **Status:** [partial]
Done in `07a5501` and `c813204`: a job moves `requested → ready | failed | expired`, `GET /admin/exports/kinds` publishes the kinds the worker supports, `GET /admin/exports/:id/download` streams the artefact while its window is open, migrations `000020` (sqlite) / `000021` (postgres) carry the artefact columns, and the console renders the queue, polls only while something is queued, and downloads through a Blob.
Still unproven: an end-to-end render against Postgres on a hosted database. What ran here is the Go suite on sqlite (internal/api, internal/app) and the console's own unit tests, so row counts, `rowCount` for large registers, and the expiry sweep have never been seen at production scale.
The create route accepts only `projectId`, `from` and `to`; it drops anything else, which is why the form offers exactly those three rather than a richer filter set that would silently vanish.

### 5. KYC is unconditional approval
**Priority:** High · **Component:** Marketplace · **Status:** [not started]
`backend/internal/market/adapters.go:84-86` — `unconfiguredKYCVerifier.CheckAccount()` returns `true, "No external KYC verifier configured.", nil`, and its `Mode()` is `"unconfigured"` (line 82). It is the **only** implementation of the `KYCVerifier` interface in the repository, and `SetKYCVerifier` (`internal/market/service.go:89`) has no production caller (only `internal/market/retire_test.go` calls the sibling setter). Every live purchase path at `internal/market/service.go:264` therefore passes the KYC gate automatically. The comment is honest and `/admin/integrations` reports the mode, but compliance-wise this is a stub.

### 6. No external registry provider
**Priority:** High · **Component:** Marketplace · **Status:** [not started]
`backend/internal/market/adapters.go:50-64`: `sandboxRegistryAdapter.VerifyIssuance` returns `Verified: false, Provider: "sandbox"` in sandbox mode, and in live mode returns `ErrUnavailable: no live registry provider is configured for <registry>` (retirement confirmation behaves the same at lines 58-64). No Verra/Gold Standard/Voluntary Carbon Registry adapter exists anywhere in `backend/`. This is a correct "never fabricate success" implementation of an integration that is not built — SPEC.md §2.2 lists live registry integration as out of scope for release 1, so it stays here until a provider is chosen.

### 7. Outbound SMS/email are log lines
**Priority:** Medium-high · **Component:** Notifications · **Status:** [partial]
`backend/internal/notifications/service.go:208` reads `_ = sid // actual Twilio integration deferred to production setup` — the Twilio send was never implemented, and `sendEmail` (lines 213-221) only logs after checking `RESEND_API_KEY`. With credentials present the service still logs `"SMS sent"` / `"Email sent"` as if delivery happened, which is the one place in the backend that reports a success it did not achieve.
What **is** finished: the in-app feed. Migration `000020_notifications.sql` (postgres) / `000019_notifications.sql` (sqlite), routes `GET /api/v1/notifications` and `POST /api/v1/notifications/read` (`backend/internal/api/router.go:151-152`), and `internal/notifications/service_test.go` — all landed in `7afef3a` and pass.

### 8. Satellite pass forecasting is a placeholder
**Priority:** Medium-high · **Component:** Satellite · **Status:** [not started]
`backend/internal/satellite/service.go:299-300`: after generating synthetic windows for sandbox mode, the live branch returns a single row — `// Live mode: placeholder for real provider integration` → `Pass{ID: "live-unavailable", PassType: "unavailable", …}`. So "when will a scene be captured" is answered by `LatestPass()` (line 303) from fabricated sandbox windows or an explicit unavailable row; there is no TLE/orbit propagation anywhere in `backend/`.
The NDVI half of the feature **is** real: `internal/satellite/worker.go:65` implements `OpenDataStacProvider.LatestObservation` against the `s2-worker` service (`services/s2-worker/`, configured by `S2_WORKER_URL`/`S2_WORKER_TOKEN`, `backend/.env.example:110-124`), and `SandboxProvider` is always labelled as model output.

### 9. Both web apps have a deploy target; no image has ever been built
**Priority:** Medium-high · **Component:** Deployment · **Status:** [partial]
`e9d44b9` adds `web/Dockerfile`, `admin-dashboard/Dockerfile` (node builds the Vite bundle, `nginx:1.27-alpine` serves static files only), matching `fly.toml` and `.dockerignore` files, an `nginx.conf` with the SPA fallback a refresh needs, and a `deploy/fly-deploy.sh` path that builds them as a pre-flight. What remains is exactly the part this machine cannot do: `docker build`, `nginx -t` and `flyctl deploy` have never run, so the container config is unverified. Two things this does not change:
- `start.sh` still does not build or serve either console (its only `npm` invocations are inside `executor/`); development runs `npm run dev` per workspace, which the commit states in the file rather than leaving implicit.
- Both images run `npm install`, not `npm ci`, because the repo keeps one root lockfile for three workspaces and a directory-local build context cannot reach it — the same compromise `executor/Dockerfile` already makes, recorded in the image comments with the root-context alternative. Image builds are therefore not pinned to the lockfile.

### 10. IOTA mainnet is blocked in code, on custody, and on records
**Priority:** High · **Component:** Chain · **Status:** [not started]
- `backend/internal/app/app.go:180-181` refuses to start a live adapter on anything but testnet: `errors.New("this release anchors on IOTA Rebased testnet only")`.
- Mainnet is explicitly out of scope in `SPEC.md` §2.2 item 1, together with "live registry, satellite, payment, or **custody** integrations without provider credentials and an approved test environment" (item 6).
- Admin-cap custody is undecided and unrecorded: `deploy/.admin-keys` is tracked but still holds `BAHARIMRV_ADMIN_CAP_ID=<fill-after-deploy>` and `<fill-after-deploy>` for all four registry object IDs, and the `BAHARIMRV_ADMIN_PUBKEY` there is the only recovery material kept (the header states the mnemonic is in a password manager). `deploy/gen-admin-keys.sh`, which that file says generated it, does not exist in the repository.
- Consequence: `AdminCap`-gated operations listed in `chain/CHAIN_SPEC.md:228-255` (ledger creation, Jahazi contribution caps, certificate issuance/invalidation, restoration-claim anchoring) depend on a key whose custody and recovery procedure are not documented anywhere in the repo. A mainnet move needs that decision plus an upgradeable-package procedure before any of it is safe.

---

## 🟡 Should Do

### 11. Payments: code is live-capable, credentials and docs are not
**Priority:** Medium-high · **Component:** Payments · **Status:** [partial]
Not a stub: `backend/internal/payments/mpesa.go` implements Daraja OAuth, STK Push, STK query, RSA-encrypted B2C and B2C status (`accessToken`, `STKPush`, `STKQuery`, `B2CPayment`, `B2CStatus`, `EncryptSecurityCredential`), and `stripe.go` implements Checkout, PaymentIntent lookup, Connect accounts/links and HMAC webhook verification. They are wired for real: `internal/app/app.go:104` → `marketplace.SetPaymentGateway(payments.NewService(...))`, order flow in `internal/market/payments.go:157,362,750,838`, payouts in `internal/market/withdrawals.go:402`, and four webhook routes at `internal/api/router.go:134-137`.
Still missing:
- **No live-provider evidence.** `backend/internal/payments/payments_test.go` exercises both rails through `httptest` servers (5 tests, all passing locally) — that is protocol-shape coverage, not a settlement against Safaricom or Stripe. `backend/.env` contains no `MPESA_*`/`STRIPE_*` keys, and unconfigured rails return `ErrUnavailable` (`internal/market/payments.go:84`).
- **`backend/.env.example` documents none of the ~25 payment variables** that `internal/config/config.go:147-220` reads (`MPESA_CONSUMER_KEY`, `MPESA_B2C_PUBLIC_CERT_PEM`, `STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET`, …). The previous TODO.md claimed the example file was "comprehensive"; it is comprehensive for chain/SSO and silent for payments.
- Sandbox/live selection is validated (`config.go:147-149` forces `MPESA_ENVIRONMENT` in production) but no test asserts the production guard.

### 12. Web "Verification pipeline" panel renders static steps — FIXED
**Priority:** — · **Component:** Web · **Status:** [done, in `e4ca73f`]
`web/src/pages/SatelliteMonitoringPage.tsx:56-72`: inside the "Verification pipeline" panel, step 1 ("Field data complete") and step 2 ("Satellite corroboration") are always rendered with the `mw-st-ok` class and step 3 ("Third-party audit") / step 4 ("Registry issuance → mint") always with `mw-st-todo`. Only the plot count on step 1 came from the API. `e4ca73f` replaced the hardcoded steps with the API's verification state; the page was already data-driven elsewhere (`api.getDashboard`, lines 14-53).

### 13. No linter for either web package
**Priority:** Medium · **Component:** Web · **Status:** [not started]
Neither `web/package.json` nor `admin-dashboard/package.json` defines a `lint` script, and neither has an ESLint config file. The web workflow therefore runs typecheck + vitest + build only. Do not claim lint coverage in PR descriptions.
`admin-dashboard` now has three spec files (`c813204`: `src/lib/adminActions.test.ts`, `src/lib/useApiData.test.ts`, `src/components/RowAction.test.tsx` — 20 tests, all passing) alongside `web/src/lib/environment.test.ts` and `web/src/lib/api.refresh.test.ts`. They are unit tests at the `api.ts` boundary; no console page has been rendered in a browser.

### 14. Postgres is only exercised when a human asks
**Priority:** Medium · **Component:** Backend/DB · **Status:** [partial]
The Go suite is sqlite-self-contained (`backend/internal/database/migrations/sqlite`, 23 `.sql` files at `9e26523`) so CI needs no service container. Both sets are compiled into the binary (`internal/database/database.go:17`), so there is no `backend/migrations/` directory to edit — the path that exists holds one ignored `.DS_Store` and no tracked file. The single Postgres test, `internal/database/database_test.go:113`, calls `t.Skip("BAHARIMRV_TEST_POSTGRES_DSN is not configured")`. `go.yml` has a manual-dispatch `postgres-parity` job with a `postgres:16` service, but it has never run and the 24 Postgres migrations are unproven end-to-end. The two sets are not the same 23 changes under two dialects: Postgres carries an extra `000010_satellite_tile_zoom.sql` (an `ADD COLUMN IF NOT EXISTS`, which SQLite cannot express and does not need — its `000009_satellite_ndvi_overlay.sql:47` creates the columns in the `CREATE TABLE`), so from 000010 onward every Postgres migration number sits one higher than its SQLite twin. Only the first nine filenames match and none of those nine is byte-identical. A parity job therefore has to map by change, not by filename. Production runs Postgres (Neon, `backend/.env.example:25-31`), so this gap matters.

### 15. Android coverage stops at the JVM
**Priority:** Medium · **Component:** Android · **Status:** [partial]
42 unit-test files under `android/app/src/test/` (JUnit4 + Robolectric 4.14.1, Room, WorkManager) run in `testDebugUnitTest` — measured at `2ef1248`, the last commit that touched Kotlin: 44 test classes, 307 tests, 0 failures, 0 errors, 0 skipped (`9fa640e` and `e18c8bc` change no `.kt`). There is **no** `android/app/src/androidTest` source set at all — re-checked at `e18c8bc`, `ls android/app/src/androidTest` → No such file or directory — despite `testInstrumentationRunner` being configured (`app/build.gradle.kts:34`). No emulator step was added to CI because there would be nothing for it to execute. The `DEVELOPMENT.md` instruction to run `./gradlew connectedAndroidTest` is gone (removed in `4d86945`); the document now says plainly not to run it, why, and what the real gate is. Item 15 is still open because the source set itself does not exist.
Also open: `isMinifyEnabled = false` for release (`app/build.gradle.kts:63`), so the ProGuard rules are untested, and no release build/signing is exercised anywhere (no keystore in the repo; `*.keystore`/`*.jks` are gitignored).

### 16. Chain documentation contradicts the package — CLOSED
**Priority:** Low-medium · **Component:** Docs · **Status:** [done, in `9fa640e` + `e18c8bc`]
The contradiction described here is gone, and the pass went further than the `identity.move` line. `chain/CHAIN.md`'s module table and `CHAIN_SPEC.md` §3 are now diffed name-for-name against `ls chain/sources/*.move`: eight rows — roles, notary, mrv_registry, carbon_credit, project_ledger, planting_record, restoration, certificates — and the `identity.move` row is deleted rather than annotated. §7's `provision_identity` row states the function lives in `bahari_identity`, **not** `conservation_chain`.
Shared objects are described as their `init` functions actually behave: three of them (`notary.move:110`, `mrv_registry.move:100`, `carbon_credit.move:125`), while `roles.move:65` transfers `AdminCap` to the publisher instead of sharing it. The phantom `CapRegistry` appears nowhere in the tree.
`deploy/deploy-chain.sh` carried a branch searching the publish transaction's object changes for `identity::IdentityRegistry`, which can never fire; it is gone, and the script instead carries forward whatever `IDENTITY_REGISTRY_OBJECT_ID` is already on record — environment first, then `deploy/.admin-keys`, with a `<fill-after-deploy>` placeholder deliberately not treated as a value. Checked against four inputs: env set, env empty with a real id in the file, neither present, and placeholder-only. `chain/scripts/deploy-testnet.sh`'s closing echo names the three this package creates.
`CHAIN_SPEC.md` §13 is now measured deployment state rather than a plan. §13.1 publishes the reproducible `curl` plus the counters read from the live testnet at 2026-12-31T20:40Z: `total_anchors: 0`, all four `MRVRegistry` attestation counters 0, all four `CarbonCreditRegistry` counters 0, and `IdentityRegistry` at `total_identities: 76` under a **different** package address (`0x931ed065…acf9`) — the on-chain evidence that the split is real, not a comment in `Move.toml`. `AdminCap` sits with `0xdd78c8c6…b6f8`. The doc says plainly that 76 identities next to zero anchors is test-network activity and not users, because that is the sentence most likely to be dropped on the way to a deck.
Same pass: §12 stopped claiming CI runs the Move tests (15 written, 15 passing only on a copy with the `bahari_identity` dev-dependency restored, 0 covered by CI — the workflow job is literally named `iota move test (BLOCKED - see job log)`), and a duplicated `## 12` heading plus an unopened code fence in §11 are fixed. Every figure above is re-asserted by 46 checks in `/tmp/bmrv-chain-docs-patch/verify.sh` → ALL CLAIMS HOLD; the edits are replayable in `apply.py` and `apply2.py`.

### 17. A live KMS key-encryption key was committed and is only now untracked
**Priority:** Critical · **Component:** Secrets · **Status:** [partial]
`backend/tmp-web3.env` line 1 held `KEK=` with a base64 32-byte value — the exact shape `backend/internal/config/config.go:119` requires for `KMS_KEK` — and had been tracked since the initial commit `cb40752` of a repository that has been pushed. `159fa51` untracks it (file left on disk, mode 0600 intact) and adds `*.env` / `!*.env.example`, because the old rules `.env`, `.env.*`, `!.env.example` only match a file literally named `.env`. Nothing references the file: `git grep tmp-web3` finds no hit in Go, shell, TypeScript or docs.
**Still required, and not mine to do:** rotate the key, and decide whether `filter-repo` + a force-push is worth it. Rewriting history without rotating only looks clean. A full tracked-tree sweep for other secret shapes (PEM blocks, `prv1` bech32, mnemonics, long base64) found this one file and nothing else; `android/gradle.properties` has no signing config and `deploy/.admin-keys` holds only a public address, a public Ed25519 key and `<fill-after-deploy>` placeholders.

### 18. Five Android endpoints were unreachable; three reach a screen now
**Priority:** Medium · **Component:** Android · **Status:** [partial] — 3 of 5 wired, in `2ef1248`
Re-measured again rather than carried forward: `9e9619e` grew `backend/internal/mrv/monitoring.go` and `internal/api/handlers.go`, `df100f2` grew `Api.kt`, `LocalData.kt` and `MonitoringRepository.kt`, and the claim step closed at the end of this item grows `LocalData.kt`, `MonitoringRepository.kt`, `AuthRepository.kt`, `MonitorViewModel.kt`, `MonitorScreen.kt` and `res/values/strings.xml` — the last of which was byte-identical to `c340d97` when the previous reading of this paragraph said so, and is no longer. `ProjectRepository.kt`, `AnchorState.kt`, `DeviceLocationRepository.kt`, `SyncMapping.kt`, `PlotCoordinateFlag.kt`, `Api.kt`, `FileSharing.kt`, both `PlantingDetail` files, the three export ViewModels and both Go files are untouched by it; every number below was re-read from this tree. `android/app/src/main/java/ke/co/baharilink/baharimrv/data/remote/Api.kt` declares `activityEvidence` :1448 · `payoutAccount` :1614 · `anchorStatus` :1676 · `submitVerification` :1685 · `updateListing` :1734, and `ProjectRepository.kt` wraps all five (`:147`, `:152`, `:171`, `:250`, `:293`). Three of those wrappers now have a production caller: `PlantingDetailViewModel.kt:147` and `:167` for `anchorStatus`, `:214` for `activityEvidence`, `:284` for `submitVerification`, reached from the screen at `PlantingDetailScreen.kt:169`. The backend routes exist for all five, so the two that remain are features the field app cannot use, not endpoints that went away.
The `anchorStatus` wiring was not merely unused, it was wrong: the interface declared the response as `ProvenanceEventDto`, so `readback`, `canRetry` and `revocation` were dropped even when the server sent them. `2ef1248` gives the call its own `AnchorStatusDto` and derives the verdict from `readback` alone — the one surface where a wrong word becomes a claim a buyer can act on. The code that arrived for this area did not compile either (`maxByOrNull { version to epochMs }` picks on a `Pair`, which is not `Comparable`); what landed instead is an explicit fold at `AnchorState.kt:169-177` with the ordering rule isolated at `:180-183`.
`updateListing` has tested domain logic and still no screen: `domain/ListingEdit.kt` sends only the changed field, treats `12.50`/`12.5`/`12.500` as equal, normalises currency to `USD`, and returns null for a blank patch instead of the 422 the server would answer. Only `hasListedField` escapes into production (`ProjectRepository.kt:44`, used at `:173`); `listingEditRequest`, `listingEditInputFrom`, `validateListingEditFields`, `LISTING_EDIT_STATUSES` and `ListingEditFormInput` appear only in that file and `ListingEditTest.kt`. The missing piece is a seller-side edit sheet — this app's marketplace surface is buyer-only — so it stays unwired rather than gaining an invented screen to consume a helper. `payoutAccount` likewise needs a contributor settings screen that does not exist.
Still not device-verified: no emulator and no attached phone here. The gate that ran is the JVM one — `./gradlew :app:compileDebugKotlin :app:compileDebugUnitTestKotlin :app:testDebugUnitTest --rerun-tasks` → BUILD SUCCESSFUL in 31s, 44 suites, 307 tests, 0 failures, 0 errors, 0 skipped, measured at `2ef1248`; `9fa640e` and `e18c8bc` change no `.kt`. Item 15 therefore stands as written. The suite has grown since, and both re-runs are whole-suite numbers read from the JUnit XML rather than the console: 45 suites / 317 tests at `c340d97`, 46 suites / 323 tests at `df100f2`, 0 failures / 0 errors / 0 skipped each, and 48 suites / 331 tests / 0 failures / 0 errors / 0 skipped in this tree after the claim step — two new suites, eight new tests.
Related Tier-3 gaps in the same app, still open: batch pickers, the coordinate-quality submit gate, per-record attestation, monitoring/evidence-manifest export, a password-recovery affordance, an accessibility pass, and the 10-activity history ceiling (`MonitoringRepository.kt:755`, read at `:637`, `MAX_HISTORY_ACTIVITIES = 10`) which silently caps how much server history a monitor pulls.

**Mock-location surfacing was on that list and is closed**, on both sides: `9e9619e` stores the device's own claim and escalates the reviewer's flag, `df100f2` carries it from the fix to the Room row (schema 4, `MIGRATION_3_4`) to the batch payload to the capture banner, and `LocationFix.isMock` finally has a consumer at `MonitorViewModel.kt:378`. It makes spoofing visible rather than impossible — the device holds no key and attests its own provenance, so `mocked: false` stays available to any phone that wants it.

**The submit gate is not a soft gate, it is absent.** `evaluatePlotCoordinateFlag` (`domain/PlotCoordinateFlag.kt:142`) has two call sites in the whole app, both display: `MonitorScreen.kt:819` for the capture banner and `:986` for the queued-record chip; the only other mention is the import at `:105`. Neither `MonitorViewModel.kt` nor `MonitoringRepository.kt` names it, so a `warning` — outside the plot boundary, accuracy worse than 100 m (`LOW_ACCURACY_WARNING_METRES` at `PlotCoordinateFlag.kt:34`), or a device-reported mock fix — saves, queues and syncs exactly like a clean record: `validate()` (`MonitoringRepository.kt:728-750`) checks the tick, the ids, the species, the geometry bounds, the counts and the source string, and never consults the flag. Surfacing is the whole of what exists; the flag informs a person who is already committed to the save.

**Per-record attestation is worse than missing: the tick is collected and thrown away.** The capture sheet has an attest-and-save row (`MonitorScreen.kt:561-578`) whose label is `mon_attest_label` — "I attest that this monitoring record reflects my field observation." (`res/values/strings.xml:513`) — and an unattested save is the very first thing refused (`validate()` at `MonitoringRepository.kt:728-729`, reached as saveCapture's opening statement at `:235`, `CaptureInput.attested` at `:96`). Then it is dropped: `attested` is not a column — the entity has `attestationStatus` (`data/local/LocalData.kt:78`) and `attestationSignature` (`:89`) and no record of the tick — and the sentence sent is the constant `ATTESTATION_STATEMENT` (`domain/SyncMapping.kt:35`, used at `:160`): "I recorded these observations at the plot and attest they describe what I measured." Those are different words from the ones on screen, and the same bytes for every record, every monitor, every plot. Both fingerprints cover that constant — `"attestation" to ATTESTATION_STATEMENT.jsonString()` at `SyncMapping.kt:81` and `"attestation": payload.Attestation.Statement` in `contentCommitment` — so a record's commitment includes a sentence nobody chose. The docblock that used to sit above it (`SyncMapping.kt:25-34`) claimed this text is "Shown to the monitor at capture"; it now states the opposite — that the sheet shows `R.string.mon_attest_label` and the tick is neither stored nor sent. Rewording the constant changes both fingerprints, so the fix is a column and a wire field, not an edit to this sentence.

**Export has the plumbing and lacks the source.** `domain/FileSharing.kt` (`saveSharedDownload` `:36`, `openSharedFile` `:94`, `shareSharedFile` `:105`) already serves evidence, documents, proofs, certificates and order receipts (`VerificationViewModel.kt:386/:439/:501`, `CreditsViewModel.kt:509`, `MarketplaceViewModel.kt:403`). No call reaches `ui/monitor/`, so a monitor can read queued records and never hand over the set, or the evidence manifest that belongs with it.

**"lat/lng range validation before submit" was wrong as written, and the bullet hid the actual bug.**
A range check did exist — `MonitoringRepository.validate()` at `:689` of the file before this commit,
run as the first thing `saveCapture` does, so an out-of-range coordinate could never enter the queue.
The other two inserts cannot bypass it either (numbering as it stands now): `:600` clones geometry
from an already-validated local record and `:673` stores rows the server itself produced. What did not exist was any check on the form
side, and the queue's numbers had drifted from the API's. `validateCapture`
(`backend/internal/mrv/monitoring.go:404-409`) accepts an accuracy of exactly 0 and rejects anything
above 10,000 m; the queue demanded accuracy strictly greater than zero and set no ceiling at all. A
device reporting `0.0` therefore could not save a record the server would have taken, and a 50,000 m
reading saved, queued, and came back as a permanent failure — by which time the monitor has left the
plot. `domain/CaptureRules.kt` now holds those bounds once; `MonitorViewModel.save()` and
`MonitoringRepository.validate()` both call it instead of restating the numbers; and 10 JVM tests pin
both boundaries in both directions (`./gradlew :app:testDebugUnitTest --rerun-tasks` → 45 suites, 317
tests, 0 failures, 0 errors, 0 skipped). Still open, and narrower than the bullet claimed: the message arrives as one line in `state.error` rather than under the offending box — the form has no per-field error display for geometry at all.
Closed since, and described in full above: `LocationFix.isMock` (`location/DeviceLocationRepository.kt:29`, set at `:67`, detected at `:90-96`) used to be computed and read by nothing, so a spoofed fix went out as `coordinateSource: "gps"` with the platform knowing and not saying. It is now carried end to end by `df100f2`. It travels as its own boolean rather than as a new `source` value, and that is still the only correct choice: the server's `normalizeCoordinateSource` (`monitoring.go:261-272`) maps any value it does not recognise to `unrecorded`, so a new provenance word would have been dropped rather than refused — and dropping it would have destroyed the separate fact that the device claimed GPS.

Account deletion is no longer on that list in the backend or on the web: `f8f3ec6` adds `GET /users/me/export` and `POST /users/me/close` (pseudonymisation, not deletion, because anchored claims must keep resolving) and `0a8e615` puts both on the profile page. **Android still has no screen for either** — grepping `android/app/src` for `users/me/close`, `users/me/export`, `closeAccount` or `downloadMyData` matches nothing, so a monitor can only close their account from a browser.
`d09dc1e` did land the local half: caches are keyed per account and purged on sign-out, so a shared device no longer shows the previous person's records. The same commit moved the cache schema v2→v3 (`data/local/LocalData.kt:333`, and the schema is on 4 at `:364` since `df100f2`), and that has a release consequence: the migration adds `userId` with the sentinel `UNOWNED_USER_ID = "__unowned__"` (`LocalData.kt:43`, used at `:340` and `:344`) and keeps the rows rather than deleting them, so nothing is lost on upgrade — but every scoped query filters by owner. A capture that was still unsynced when a device upgrades is therefore invisible **and** unsynced, quietly. The release blocker written here was: *before an APK ships with this, a claim-on-first-login step is needed — retag rows where `userId = UNOWNED_USER_ID` to the account that signs in, and say so on screen so the person knows what was recovered.* It is quoted rather than paraphrased because both halves are now built, and the sentence is kept so the gap it describes stays legible next to the closure under it. `MIGRATION_3_4` does not change that and must not be read as fixing it: it adds one defaulted column, so a device upgrading 2→3→4 carries the same orphaned rows forward. Both migrations are covered by `MonitoringSyncMigrationTest`, which runs real Room migrations under Robolectric and PRAGMA-checks the resulting file — the upgrade path is genuinely executed here, unlike anything that needs a handset. Not device-verified: no emulator and no attached phone here.

**That step has landed, and the retag is a DAO update rather than a migration — which is the whole reason it was possible.** A migration runs before anybody exists to be the owner: that is precisely why the sentinel is there (`LocalData.kt:335-338` explains it in the code). So `MonitoringDao.claimUnowned` (`data/local/LocalData.kt:226`) and `EvidenceDao.claimUnowned` (`:297`) are ordinary `UPDATE ... SET userId = :owner WHERE userId = :sentinel` queries — those two lines are the only `SET userId` writes in the app — and because no column is added the schema stays on 4, `MIGRATION_3_4` is untouched, and no exported identity hash or `schemas/` file moves. `MonitoringRepository.claimOrphanedCaptures` (`MonitoringRepository.kt:179`) runs both inside one `database.withTransaction`, which matters because the media queue hides a record whose evidence disagrees about the owner: half a claim is worse than none.

**It fires from `AuthRepository`, at the two moments an account becomes known, and one of them is deliberately offline.** Hilt cannot inject `MonitoringRepository` into `AuthRepository` without a cycle, so it uses the seam `localCachePurge` already has: `internal var orphanClaim` (`AuthRepository.kt:86`), installed as `::claimOrphanedCaptures` at `MonitoringRepository.kt:138`. The first site is the end of `storeSession` (`AuthRepository.kt:255`), which covers a password sign-in, a registration and a first Jahazi exchange in one place. The second is `refreshSession` (`:173`) — **before** `api.me()`, not after — and that ordering is the part worth reading twice. The handset that most needs recovered rows is the one that upgraded, signed in weeks ago, and opens with no signal: `refreshSession` returns early with no token and fails closed on any network error, so a claim riding on the server's answer would never run. Reading the persisted subject instead means the recovery happens from local state alone, and because a row is orphaned only once, every later pass reports zero and stays silent.

**"Say so on screen" is a dismissible banner above the counts, not a toast.** `CacheClaim` (`domain/CacheClaim.kt:25`) carries both table counts and returns null from `notice()` (`:29`) when nothing moved, so an ordinary sign-in shows nothing; a recovery renders at `MonitorScreen.kt:393` as a `GroupSheet` with a check icon and a 48.dp `Understood` button, reached through `MonitorViewModel.kt:110`/`:156` and dismissed by `acknowledgeRecoveredCaptures` (`MonitoringRepository.kt:195`, called from `MonitorViewModel.kt:219`). A transient `state.message` was rejected because it is overwritten by the next action and displays inside the capture sheet — the person would have to be in the right place at the right second to learn that records they cannot currently see were just made visible. Copy is English (`res/values/strings.xml:605`) and Swahili (`res/values-sw/strings.xml:587`), and names both counts rather than a total, because the two tables have different meanings on the screen below it. `MonitorScreen` has no ViewModel test harness anywhere under `android/app/src/test`, so the banner is compiled and its copy is unit-tested at the `CacheClaim` level, but it has never been rendered.

**Two consequences are stated here because a reviewer would otherwise have to find them.** A retag moves no fingerprint: `userId` appears in neither `CanonicalMonitoring.commitment` (`SyncMapping.kt:51-85`, whose field list names no owner column`) nor the server's `contentCommitment`, so a claimed record keeps the commitment the ledger already stores, and authorship on the server comes from the token (`monitoring.go:232`, `MonitorID: userID`) rather than this column — a wrong local claim can reveal cached rows but cannot rewrite published authorship. The other direction is the real risk this commit introduces: rows that belonged to the sentinel were kept forever, and rows that belong to an account are deleted by `purgeUserCache` when that account signs out. So any non-zero claim calls `scheduler.schedule()` (`MonitoringRepository.kt:190`) — `updatedAtEpochMs` is left alone because that stamp records sync activity, not ownership — which turns "visible again" into "backed up on the ledger" instead of leaving the only copy of unsynced field work one sign-out from deletion. Five Robolectric tests in `OrphanedCaptureClaimTest.kt` cover the retag against a real Room database and the whole path through `AuthRepository` with a fake gateway: a sign-in that claims both tables and no other account's rows, an offline relaunch whose only network reply is a 503 (so the claim cannot have ridden on a server answer), a second sign-in that moves nothing, and acknowledgement that clears the notice without touching the records. Still unverified: no emulator and no attached phone, so the Room rows are exercised on the JVM rather than on Android's SQLite.

### 19. A 26 MB build binary was tracked since the initial commit — CLOSED
**Priority:** Medium · **Component:** Repo hygiene · **Status:** [done, in `a5002e0`]
`backend/tmp-mrv-server` is 26,056,434 bytes of Mach-O arm64 — a local `go build` output, from a
toolchain reporting `go1.26.1` while `backend/go.mod:3` declares `go 1.25`, so it is not even the
binary the pinned toolchain would produce. It was added by `cb40752 chore: initial commit`, last
touched by `58f3f53`, and its working copy was byte-identical to that commit's `HEAD` — it was not a stray local file, it is what the repository carried. `.gitignore:26` lists `backend/tmp-mrv-server` and
`backend/.dockerignore:27` lists `tmp-mrv-server`, which is why nobody noticed: the ignore rules that
were written for it describe a file git is already tracking, so they silently do nothing. That is the
general lesson worth keeping — an ignore entry for a path that is already tracked is not a fix, and
nothing in `git status` will ever say so.
Nothing needs it: at `9e26523`, `git grep -l tmp-mrv-server` matched only those two ignore files
and a historical review note under `.agents/` (at `a5002e0` it also matches these two documents). A narrow string scan of the blob itself (PEM markers, `AKIA…`, `ghp_…`,
`BEGIN … KEY`) is clean — the four matches are Go standard-library constants (`-----BEGIN PKCS7`, the
`crypto/tls` "did find a private key" error text, the x509 PEM prefix), not key material, and there is
no base64 blob adjacent to any of them.
A sibling of the same mistake was found while checking this: `EVIDENCE_ROOT` defaults to
`data/evidence` (`backend/internal/config/config.go:233`), and a server started from the repository
root — which is what `DEVELOPMENT.md` §4 tells you to do — writes uploaded field evidence to
`data/evidence/` at the top level. `backend/data/` was ignored, the root path was not, so a
`git add -A` after a local run would have committed real photographs and the PII attached to them.
This commit adds `/data/evidence/` to `.gitignore:31`, proven with
`git check-ignore -v data/evidence/probe.txt`.
Done in `a5002e0`: `git rm --cached backend/tmp-mrv-server`, index-only. Checked in the same shell
as the removal — the working copy is untouched (sha256 `7f5b96d6fb90c59f…`, still 26,056,434 bytes on
disk, byte-identical to the blob `7937ae26066e447d3d9008eed13a59066608d758` in the commit before it),
`git ls-files backend/tmp-mrv-server` is empty, and `git check-ignore -v backend/tmp-mrv-server` now
resolves to `.gitignore:26` where before it returned nothing. That last one is the point: a future
`go build -o backend/tmp-mrv-server` is ignored instead of appearing as a modification.
It does not shrink what anyone who has already cloned this repository downloads: the blob stays in
history at `7937ae26…`, and removing it from history needs `git filter-repo` plus a force-push to every
consumer — the same decision already open on item 17, with none of the urgency, because nothing secret
is in this file. Not measured here: no clone-size comparison before and after, and no rebuild against
the pinned Go 1.25 toolchain.

---

## 🟢 Nice to Have

- **Crash reporting / analytics (Android)** — [not started] no Firebase or Sentry dependency in `android/app/build.gradle.kts`; `android/app/google-services.json` exists locally but is gitignored and no `google-services` plugin is applied, so a fresh clone still builds.
- **OpenAPI spec for the backend** — [not started] `backend/internal/api/router.go` is the only route documentation; `SPEC.md` and `ADMIN_DASHBOARD.md` describe endpoints prose-first.
- **Sync retry jitter (WorkManager)** — [partial] `android/app/src/main/java/ke/co/baharilink/baharimrv/sync/SyncWorker.kt` still uses the retry-count ceiling described in the previous revision; unchanged and worth a load review, not a blocker.
- **i18n / accessibility / animation polish** — Swahili localisation has moved considerably since December 2024 (see `361e318`, `83bec79`, `fc7da8a` standardising `values-sw`), so the old "i18n preparation" item is obsolete as written and should be re-scoped from the Android strings files rather than this document.

---

## ✅ Verified complete (evidence, 2026-12-31)

- **Go backend is green:** `go build ./...`, `go vet ./...` and `go test -count=1 ./...` all exit 0 on a clean `git archive HEAD` export — 19 packages with tests and 8 without, 51 `*_test.go` files, `go mod verify` → "all modules verified". Slowest package `internal/app` (106.75s); re-measured 2026-12-31 against an export of `e18c8bc` rather than carried forward from the earlier head.
- **Android reports anchor state from the server's readback** (`2ef1248`) — the status endpoint used to be declared as returning `ProvenanceEventDto`, so `readback`, `canRetry` and `revocation` were discarded even when the backend sent them. It has its own DTO now, and `domain/AnchorState.kt` derives the verdict from `readback` alone: an absent, blank or unrecognised readback lands on UNVERIFIED, and an explorer link needs a CONFIRMED one, so a platform row state can never render as a chain confirmation. 35 unit tests across the four new domain files pass in the JVM gate quoted in item 18. No emulator and no attached device here, so none of it is instrumented.
- **In-app notification feed** — migration + routes + service tests as in item 7, plus the Android surface (`b4adf5a`): the feed renders on Home with an unread badge.
- **Admin console mutation layer** — `c813204` adds `RowAction` (inline step-up, server-written error text, password cleared on success), `AdminTable`, and `lib/adminActions.ts` for the rules that mirror the backend vocabulary. It also fixes a defect the tests found rather than a read of the UI: `useApiData` keyed its effect on the inline loader closure, so every admin page refetched its endpoint forever.
- **`/admin/anchors/:id/retry` was a no-op route and is now a real one (`8e74ba5`)** — it used to flip `anchor_attempts.status` back to pending, a table nothing polls, which both promised work nobody would do and erased the record of the failure. It now calls `provenance.Service.Retry`, re-submits the original commitment keyed by the claim event, and appends a new attempt row. `/admin/anchors` projects `canRetry` from the claim's status because retryability is a property of the claim, not of the row. The finding stands as a rule for the rest of the console: an admin mutation that answers 200 without proving a row was affected is a defect (`c54a741` applies it to config keys and alerts).
- **`chain/Move.lock` is accepted by the compiler unchanged** — see item 3.
- **Jahazi SSO / federation** — `backend/internal/auth/federation_refresh_test.go`, `internal/app/auth_refresh_test.go`, `android` `AuthSessionRefreshTest.kt`, and `AUTH_SILENT_REFRESH_SPEC.md`; `FEDERATION_CLIENTS` handling in `internal/config/config.go`.
- **Money/marketplace domain tests** — `internal/money/money_test.go`, `internal/market/retire_test.go`, `internal/app/production_payments_test.go`, `internal/app/market_test.go`.
- **Plot boundary / NDVI / evidence-integrity backend tests** — `internal/mrv/project_boundary_test.go`, `internal/app/activity_ndvi_test.go`, `internal/satellite/*_test.go` (9 files).
- **Move package compiles** — `iota move build` exit 0 with the reproducible manifest; with a working identity dev-dependency the suite reports `Test result: OK. Total tests: 15; passed: 15; failed: 0`.
- **Testnet chain deployment exists and is configured** — `backend/.env` carries `CHAIN_MODE=iota`, `IOTA_PACKAGE_ID=0x43a3977b…` (matching `chain/Move.lock` `published-version = "1"`), `IOTA_ADMIN_CAP_ID`, and testnet object IDs.

---

## 📝 Notes

**Toolchain actually used for the checks above:** `source /tmp/bmrv-toolchain/env.sh` (Go 1.27.5, OpenJDK 17, Gradle 8.9, `GRADLE_USER_HOME=/tmp/bmrv-gradle`), plus `/tmp/bmrv-toolchain/iota-cli/iota` (1.38.2). `backend/go.mod` asks for `go 1.25` and CI installs that via `go-version-file`, so the gofmt result was re-run against the pinned toolchain too (`GOTOOLCHAIN=go1.25.5 go env GOROOT` → `/tmp/bmrv-gomodcache/golang.org/toolchain@v0.0.1-go1.25.5.darwin-arm64`); both formatters report the module clean, so the local and CI answers agree on this tree. Other checks above were run on 1.27.5 only.

**Release checklist (replaces the old one):**
- [ ] CI has run green on `main` for go / android / web / chain-manifest / chain-build
- [x] `gofmt -l` returns nothing across the whole backend module — measured locally 2026-12-31 with both Go 1.27.5 and the go.mod-pinned go1.25.5; the first CI run is still open above
- [ ] `chain/Move.toml` has a `bahari_identity` pin and `iota move test` runs in CI (item 3)
- [x] `chain/Move.lock` regenerated from the git-pinned manifest (item 3)
- [ ] `KMS_KEK` in `backend/tmp-web3.env` rotated, and history purged if this repo stays public (item 17)
- [x] Admin exports render, are downloadable, and expire — code and unit tests only, no Postgres-scale render (item 4)
- [ ] `web/` and `admin-dashboard/` deploy targets are proven — Dockerfiles, `fly.toml`, `nginx.conf` and `deploy/fly-deploy.sh` exist (`e9d44b9`) but no image has ever been built, so the container config is unverified (item 9)
- [ ] KYC decision recorded: provider selected, or live sales gated off explicitly (item 5)
- [ ] Registry provider decision recorded (item 6)
- [ ] Twilio/Resend sends are real or the log lines stop claiming delivery (item 7)
- [ ] Admin-cap custody decision written down with recovery procedure, then mainnet (item 10)
- [ ] Release build with minification tested (item 15)
- [ ] Version numbers, release notes, staged rollout plan (5% → 20% → 50% → 100%)

**Next review:** after the first CI run on `main`, or 2027-01-31, whichever comes first.
