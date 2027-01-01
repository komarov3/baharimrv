#!/usr/bin/env bash
# BahariMRV chain — deploy conservation_chain to IOTA Testnet
# 
# Prerequisites:
#   - iota CLI installed: brew install iotaledger/tap/iota
#   - Active testnet address with gas: iota client active-address && iota client gas
#   - Testnet tokens: iota client faucet
#
# After deploy, set in backend/.env:
#   CHAIN_MODE=iota
#   IOTA_PACKAGE_ID=<output PackageID>
#   IOTA_EXECUTOR_URL=<executor service URL>
set -euo pipefail

CHAIN_DIR="$(cd "$(dirname "$0")/.." && pwd)"
echo "Deploying conservation_chain from: $CHAIN_DIR"

# Verify Move.toml is in deployable form.
#
# This script used to OVERWRITE chain/Move.toml with a generated manifest that only
# contained the Iota git pin. That silently dropped the bahari_identity named address
# (and any [dev-dependencies] block), so a publish performed through this script did
# not match a publish performed from the checked-in manifest. The checked-in manifest
# is now reproducible on its own, so the script validates instead of rewriting.
echo "Checking chain/Move.toml is reproducible (no machine-local dependencies)..."
effective=$(grep -vE '^[[:space:]]*#' "$CHAIN_DIR/Move.toml" || true)
# The quote has to come before the slash: a machine-local path reads `= "/Users/..."`. The pattern
# this script and .github/workflows/chain.yml both carried from `7d59f5d` matched `= "Users/..."`,
# which no manifest ever contains, so it passed the manifest at 58f3f53 that it exists to reject.
if printf '%s\n' "$effective" | grep -nE '=[[:space:]]*"/(Users|home|private|tmp)/|=[[:space:]]*/'; then
  echo "ERROR: Move.toml pins a dependency to an absolute path; fix it before publishing." >&2
  exit 1
fi
if printf '%s\n' "$effective" | grep -qE '^[[:space:]]*Iota[[:space:]]*=[[:space:]]*\{[[:space:]]*local'; then
  echo "ERROR: Iota is a local dependency; it must be the git pin at rev v1.19.1." >&2
  exit 1
fi
printf '%s\n' "$effective" | grep -q 'Iota = { git = "https://github.com/iotaledger/iota.git"' || {
  echo "ERROR: Iota is not pinned to the iotaledger/iota git source." >&2; exit 1; }
echo "Move.toml OK:"
printf '%s\n' "$effective" | grep -E '^[[:space:]]*[A-Za-z_]+[[:space:]]*=[[:space:]]*\{' | sed 's/^/  /'
if ! printf '%s\n' "$effective" | grep -qE '^[[:space:]]*bahari_identity[[:space:]]*=[[:space:]]*\{'; then
  echo "ERROR: bahari_identity is not an active dev-dependency, so 'iota move test' below cannot" >&2
  echo "       resolve bahari_identity::identity. Restore the [dev-dependencies] block in chain/Move.toml." >&2
  exit 1
fi
# `iota move build` resolves dev-dependencies too, so a missing deps/ breaks both commands.
if [ ! -f "$CHAIN_DIR/deps/bahari_identity/sources/identity.move" ] || [ ! -f "$CHAIN_DIR/deps/bahari_identity/Move.toml" ]; then
  echo "ERROR: deps/bahari_identity is incomplete; the vendored identity snapshot must be published with." >&2
  exit 1
fi

# Build first to catch any errors
echo "Building..."
cd "$CHAIN_DIR"
iota move build

# Check wallet has gas
echo "Checking wallet balance..."
iota client gas

# Publish
echo ""
echo "Publishing to IOTA Testnet..."
RESULT=$(iota client publish --gas-budget 100000000 2>&1)
echo "$RESULT"

# Extract the package ID
PACKAGE_ID=$(echo "$RESULT" | grep -oE '0x[a-f0-9]{64}' | head -1)
echo ""
echo "═══════════════════════════════════════════"
echo "DEPLOYMENT COMPLETE"
echo "Package ID: $PACKAGE_ID"
echo ""
echo "Add to backend/.env:"
echo "  CHAIN_MODE=iota"
echo "  IOTA_PACKAGE_ID=$PACKAGE_ID"
echo "  IOTA_EXECUTOR_URL=<your executor service URL>"
echo "  IOTA_EXPLORER_URL=https://explorer.rebased.iota.org/testnet"
echo "═══════════════════════════════════════════"
echo ""
echo "Find the shared object IDs this package creates (AnchorRegistry,",
echo "  MRVRegistry, CarbonCreditRegistry). IdentityRegistry is NOT one of them —",
echo "  it came from the separate bahari_identity package."
echo "  iota client objects --address \$(iota client active-address)"
