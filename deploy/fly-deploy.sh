#!/usr/bin/env bash
# BahariMRV — Fly.io + Neon deployment script
#
# Deploys the BahariMRV API (Go), the Executor (Node.js), and the two static
# React consoles (web/ and admin-dashboard/, each built by its own Dockerfile and
# served by nginx) to Fly.io, wired to a Neon PostgreSQL database.
#
# The consoles are separate Fly apps rather than files served by the Go binary.
# The repo already assumes that shape: config.Load reads WEB_APP_BASE_URL,
# httpx.CORS takes an explicit origin allowlist, and web/.env.example documents
# VITE_API_URL as the API's origin. See the note near WEB_APP below.
#
# Prerequisites:
#   - flyctl installed and authenticated (flyctl auth login)
#   - Neon account with a project created
#   - IOTA conservation_chain already deployed (see deploy/deploy-chain.sh)
#     so object IDs / sponsor key are available.
#
# Usage:
#   ./deploy/fly-deploy.sh            # guided deployment
#   ./deploy/fly-deploy.sh --checks   # validate local builds only
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BACKEND_DIR="$REPO_ROOT/backend"
EXECUTOR_DIR="$REPO_ROOT/executor"
WEB_DIR="$REPO_ROOT/web"
ADMIN_DIR="$REPO_ROOT/admin-dashboard"

API_APP="baharimrv-api"
EXEC_APP="baharimrv-executor"
WEB_APP="baharimrv-web"
ADMIN_APP="baharimrv-admin"

# Public origins of the two consoles. They must match the [build.args] blocks in
# web/fly.toml and admin-dashboard/fly.toml, and be the exact origins added to
# the API's CORS_ORIGINS — httpx.CORS compares the Origin header literally and
# rejects anything not on the list, including a wildcard.
WEB_ORIGIN="https://$WEB_APP.fly.dev"
ADMIN_ORIGIN="https://$ADMIN_APP.fly.dev"

info()  { printf "\033[1;34m[info]\033[0m %s\n" "$*"; }
ok()    { printf "\033[1;32m[ok]\033[0m  %s\n" "$*"; }
warn()  { printf "\033[1;33m[warn]\033[0m %s\n" "$*"; }
fatal() { printf "\033[1;31m[fatal]\033[0m %s\n" "$*" >&2; exit 1; }

# ── 0. Prerequisites ──────────────────────────────────────────────────────────
check_prereqs() {
  info "Checking prerequisites…"
  command -v flyctl >/dev/null 2>&1 || fatal "flyctl not found — install: https://fly.io/docs/hands-on/install/"
  command -v go >/dev/null 2>&1 || fatal "go not found"
  command -v node >/dev/null 2>&1 || fatal "node not found"
  command -v npm >/dev/null 2>&1 || fatal "npm not found"
  flyctl auth whoami >/dev/null 2>&1 || fatal "Not logged into Fly.io — run: flyctl auth login"
  ok "Prerequisites satisfied"
}

# ── 1. Validate local builds ──────────────────────────────────────────────────
run_checks() {
  info "Validating local builds…"

  info "Backend: go build ./cmd/server"
  (cd "$BACKEND_DIR" && CGO_ENABLED=0 GOOS=linux GOARCH=amd64 go build -ldflags="-s -w" -o /tmp/baharimrv-server-check ./cmd/server) \
    || fatal "Backend build failed"
  rm -f /tmp/baharimrv-server-check
  ok "Backend builds"

  info "Executor: npm run build"
  (cd "$EXECUTOR_DIR" && npm run build) || fatal "Executor build failed"
  ok "Executor builds"

  # Each console's "build" script is `tsc --noEmit && vite build`, so this
  # catches type errors before they cost a Fly image build. Both Dockerfiles run
  # the same command.
  info "Web console: npm run build --workspace baharimrv-web"
  (cd "$REPO_ROOT" && npm run build --workspace baharimrv-web) || fatal "Web console build failed"
  ok "Web console builds"

  info "Admin console: npm run build --workspace baharimrv-admin-dashboard"
  (cd "$REPO_ROOT" && npm run build --workspace baharimrv-admin-dashboard) || fatal "Admin console build failed"
  ok "Admin console builds"

  ok "All local builds valid"
}
# ── 2. Create Fly.io apps ─────────────────────────────────────────────────────
ensure_app() {
  local app="$1"
  if flyctl apps list --json 2>/dev/null | grep -q "\"$app\""; then
    ok "App $app already exists"
    return 0
  fi
  info "Creating app: $app"
  flyctl apps create "$app" --org personal >/dev/null 2>&1 || \
    flyctl apps create "$app" >/dev/null 2>&1 || \
    fatal "Failed to create Fly.io app $app"
}

create_apps() {
  info "Ensuring Fly.io apps exist…"
  ensure_app "$API_APP"
  ensure_app "$EXEC_APP"
  ensure_app "$WEB_APP"
  ensure_app "$ADMIN_APP"
}

# ── 3. Neon database instructions ─────────────────────────────────────────────
neon_instructions() {
  cat <<EOF

──────────────────────────────────────────────────────────────────────────────
  MANUAL STEP — Neon PostgreSQL
──────────────────────────────────────────────────────────────────────────────

The BahariMRV API requires a PostgreSQL database with SSL. Neon provides a
serverless Postgres with SSL enabled by default.

1. Log in to https://console.neon.tech
2. Create a new project (e.g. "baharimrv-prod").
3. In the project dashboard, copy the connection string:
     postgresql://<user>:<password>@<endpoint>.aws.<region>.neon.tech/<db>?sslmode=require
4. Run the Postgres migrations against Neon (from backend/):
     DATABASE_URL="<neon connection string>" go run ./cmd/server   # runs migrations on startup
   or apply migrations manually from backend/internal/database/migrations/postgres/
5. Set the DATABASE_URL Fly.io secret:
     flyctl secrets set DATABASE_URL="<neon connection string>" -a baharimrv-api

──────────────────────────────────────────────────────────────────────────────
EOF
}

# ── 4. Set Fly.io secrets ─────────────────────────────────────────────────────
set_secrets() {
  info "Setting base Fly.io secrets…"

  flyctl secrets set \
    APP_ENV=production \
    PORT=8080 \
    CHAIN_MODE=iota \
    SEED_DEMO_DATA=false \
    -a "$API_APP" >/dev/null 2>&1 || warn "Could not set base API secrets (app may not be deployed yet)"

  flyctl secrets set \
    PORT=9000 \
    -a "$EXEC_APP" >/dev/null 2>&1 || warn "Could not set base Executor secrets"

  ok "Base secrets set"
  warn "NOTE: You must still set the following secrets manually with real values:"
  echo "  API (baharimrv-api):"
  echo "    flyctl secrets set DATABASE_URL=\"<neon postgres sslmode=require>\" -a baharimrv-api"
  echo "    flyctl secrets set KMS_KEK=\"<base64 32-byte key>\" -a baharimrv-api"
  echo "    flyctl secrets set OIDC_SIGNING_PRIVATE_KEY=\"<PEM or base64>\" -a baharimrv-api"
  echo "    flyctl secrets set OIDC_SIGNING_KID=\"baharimrv-prod-<year>\" -a baharimrv-api"
  echo "    flyctl secrets set PUBLIC_BASE_URL=\"https://baharimrv-api.fly.dev\" -a baharimrv-api"
  echo "    flyctl secrets set CORS_ORIGINS=\"$WEB_ORIGIN,$ADMIN_ORIGIN\" -a baharimrv-api"
  echo "      (both console origins are required: httpx.CORS matches Origin exactly,"
  echo "       wildcard origins are rejected by config.Load, and the consoles are"
  echo "       built against this API origin via [build.args] VITE_API_URL)"
  echo "    flyctl secrets set WEB_APP_BASE_URL=\"$WEB_ORIGIN\" -a baharimrv-api"
  echo "    flyctl secrets set IOTA_EXECUTOR_URL=\"https://baharimrv-executor.fly.dev\" -a baharimrv-api"
  echo "    flyctl secrets set IOTA_EXECUTOR_API_KEY=\"<shared secret>\" -a baharimrv-api"
  echo "    flyctl secrets set IOTA_PACKAGE_ID=\"<0x...>\" -a baharimrv-api"
  echo "    flyctl secrets set IOTA_EXPLORER_URL=\"https://explorer.rebased.iota.org/testnet\" -a baharimrv-api"
  echo "  Executor (baharimrv-executor):"
  echo "    flyctl secrets set API_KEY=\"<same shared secret>\" -a baharimrv-executor"
  echo "    flyctl secrets set SPONSOR_PRIVATE_KEY=\"<iotaprivkey... or base64>\" -a baharimrv-executor"
  echo "    flyctl secrets set IOTA_PACKAGE_ID=\"<0x...>\" -a baharimrv-executor"
  echo "    flyctl secrets set BAHARI_IDENTITY_PACKAGE_ID=\"<0x...>\" -a baharimrv-executor"
  echo "    flyctl secrets set ANCHOR_REGISTRY_OBJECT_ID=\"<0x...>\" -a baharimrv-executor"
  echo "    flyctl secrets set IDENTITY_REGISTRY_OBJECT_ID=\"<0x...>\" -a baharimrv-executor"
  echo "    flyctl secrets set MRV_REGISTRY_OBJECT_ID=\"<0x...>\" -a baharimrv-executor"
  echo "    flyctl secrets set CARBON_CREDIT_REGISTRY_OBJECT_ID=\"<0x...>\" -a baharimrv-executor"
  echo "    flyctl secrets set ADMIN_CAP_OBJECT_ID=\"<0x...>\" -a baharimrv-executor"
}

# ── 5. Deploy ─────────────────────────────────────────────────────────────────
deploy_apps() {
  info "Deploying API to Fly.io…"
  (cd "$BACKEND_DIR" && flyctl deploy --app "$API_APP") || fatal "API deploy failed"
  ok "API deployed"

  info "Deploying Executor to Fly.io…"
  (cd "$EXECUTOR_DIR" && flyctl deploy --app "$EXEC_APP") || fatal "Executor deploy failed"
  ok "Executor deployed"

  # Each console is deployed from its own directory because its Dockerfile uses a
  # directory-local build context (see the note at the top of web/Dockerfile).
  # VITE_API_URL comes from [build.args] in the app's fly.toml, not from secrets.
  info "Deploying web console to Fly.io…"
  (cd "$WEB_DIR" && flyctl deploy --app "$WEB_APP") || fatal "Web console deploy failed"
  ok "Web console deployed"

  info "Deploying admin console to Fly.io…"
  (cd "$ADMIN_DIR" && flyctl deploy --app "$ADMIN_APP") || fatal "Admin console deploy failed"
  ok "Admin console deployed"
}

# ── 6. Health checks ──────────────────────────────────────────────────────────
run_health_checks() {
  API_URL="https://$API_APP.fly.dev"
  EXEC_URL="https://$EXEC_APP.fly.dev"

  info "Running health checks…"

  info "API health: $API_URL/api/v1/health"
  if curl -sf "$API_URL/api/v1/health" >/dev/null 2>&1; then
    ok "API is healthy"
  else
    warn "API health check failed — check logs: flyctl logs -a $API_APP"
  fi

  info "Executor health: $EXEC_URL/health"
  if curl -sf "$EXEC_URL/health" >/dev/null 2>&1; then
    ok "Executor is healthy"
  else
    warn "Executor health check failed — check logs: flyctl logs -a $EXEC_APP"
  fi

  # A static console is "healthy" only if the SPA fallback works: /healthz proves
  # nginx is up, and a deep route proves unknown paths return index.html rather
  # than 404 so a browser refresh on /app/wallet still mounts the router.
  for app in "$WEB_APP:$WEB_ORIGIN" "$ADMIN_APP:$ADMIN_ORIGIN"; do
    name="${app%%:*}"
    origin="${app#*:}"
    info "Console health: $origin/healthz"
    if curl -sf "$origin/healthz" >/dev/null 2>&1; then
      ok "$name is healthy"
    else
      warn "$name health check failed — check logs: flyctl logs -a $name"
    fi
    if curl -sf "$origin/deep-route-probe" | grep -qi '<div id="root">'; then
      ok "$name serves the SPA fallback for unknown routes"
    else
      warn "$name did not return index.html for an unknown route — check nginx.conf try_files"
    fi
  done

  info "Verify API → Executor wiring (executor /health is public):"
  echo "  curl $EXEC_URL/health"
}

# ── Main ──────────────────────────────────────────────────────────────────────
main() {
  case "${1:-deploy}" in
    --checks|checks)
      check_prereqs
      run_checks
      ;;
    deploy)
      check_prereqs
      run_checks
      create_apps
      neon_instructions
      set_secrets
      deploy_apps
      run_health_checks
      ;;
    *)
      echo "Usage: $0 [deploy | --checks]"
      exit 1
      ;;
  esac
}

main "$@"
