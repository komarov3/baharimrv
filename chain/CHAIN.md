# BahariMRV — conservation_chain Move Package

On-chain contracts for IOTA Rebased Testnet. Handles conservation provenance
anchoring, MRV attestations, carbon credit tokens, project impact ledgers, and
soul-bound conservation certificates for tourist contributors.

IOTA Identity DID provisioning is not in this package. It lives in the separate
`bahari_identity` package, published on testnet as
`0x931ed065a3b38921008d7be033d84605b58db10dfb9bb687ed4d3f8fbda8acf9`. This package's tests use it
through a vendored snapshot at `chain/deps/bahari_identity/`, pinned by content hash and checked
byte-for-byte against what is deployed. `chain/Move.toml` and
`chain/deps/bahari_identity/Move.toml` record what that pin proves and what it does not.

## Modules

Eight modules, every one of them in `conservation_chain` (`chain/sources/`, measured
2026-12-31 against the files, not against this table):

| Module | Purpose |
|---|---|
| `roles.move` | AdminCap, ManagerCap, MonitorCap, VerifierCap. `init` transfers the AdminCap to the publisher — it is an owned object, not a shared one |
| `notary.move` | Immutable provenance anchors — evidence_submitted / achieved_unverified / achievement_verified — and the shared `AnchorRegistry` |
| `mrv_registry.move` | Shared `MRVRegistry` and the `MRVAttestation` objects that link catch and conservation records to proof references |
| `carbon_credit.move` | Mintable, transferable, retirable `CarbonCredit` tokens and the shared `CarbonCreditRegistry` |
| `project_ledger.move` | `ProjectImpactLedger` — a shared per-project accumulator written by BahariMRV and Jahazi; also defines `ContributionCap` |
| `planting_record.move` | `PlantingRecord` — privacy-safe frozen summary of a verified planting event |
| `restoration.move` | `RestorationClaimAnchor` and `RestorationFulfillmentRecord`, bridging tourist contributions to activities |
| `certificates.move` | Soul-bound `ConservationCertificate` for tourist funders |

There is no `identity.move` under `chain/sources/`. The DID entry functions the
executor calls are `bahari_identity::identity`, a different published package — and the split
is visible on the ledger, not only in this repo: the live `IdentityRegistry` object's `type` is
`0x931ed065a3b38921008d7be033d84605b58db10dfb9bb687ed4d3f8fbda8acf9::identity::IdentityRegistry`,
while the three registries this package created all carry
`0x43a3977bc31cce20c6921d66cdb6b4e34a202ad43c612c6809036e76800d0853`. The measured counters are
in `CHAIN_SPEC.md` §13.1.

## Why not reuse EcoTrack's `plastic_chain`?

EcoTrack's contract is domain-locked to plastic (CollectionRecord, MaterialPassport,
weight_grams, plastic_type, ward_name, EPR credits). Conservation anchors need
species, seedlings_funded, co2e_5yr, methodology_version, evidence_root, verifier_did.
Mixing plastic and conservation in one package would confuse the on-chain audit trail
that carbon buyers and verifiers read.

The architectural patterns (caps, notary, registry, soul-bound badges, events) are
directly reused. The EcoTrack executor service infrastructure is reused as-is — it
is package-agnostic and just needs `IOTA_PACKAGE_ID` updated.

## DID conventions

| Entity | DID format |
|---|---|
| User (tourist / manager / monitor / verifier) | `did:iota:testnet:<userId>` |
| Conservation project | `did:iota:testnet:project:<projectId>` |
| Tourism operator (Jahazi) | `did:iota:testnet:operator:<operatorId>` |
| Platform issuer | `did:iota:testnet:platform:baharimrv` |

## Deployment (IOTA Testnet)

### Prerequisites

```bash
# IOTA CLI 1.23.x (must match the cached framework version)
iota --version

# Funded testnet wallet
iota client active-address
iota client gas   # must show enough IOTA for gas
```

### Get testnet tokens

```bash
iota client faucet --address $(iota client active-address)
```

### Publish the package

```bash
cd chain/
iota client publish --gas-budget 100000000
```

This outputs:
```
Transaction Digest: <DIGEST>
Published Objects:
  PackageID: <PACKAGE_ID>
  UpgradeCap: <UPGRADE_CAP_ID>
```

Set these in BahariMRV backend `.env`:

```bash
CHAIN_MODE=iota
IOTA_PACKAGE_ID=<PACKAGE_ID>
IOTA_EXECUTOR_URL=<executor service URL>
IOTA_EXPLORER_URL=https://explorer.rebased.iota.org/testnet
```

### After deployment: extract shared object IDs

Three `init` functions each create one shared object when this package is published:
- `AnchorRegistry` (`sources/notary.move:110`)
- `MRVRegistry` (`sources/mrv_registry.move:100`)
- `CarbonCreditRegistry` (`sources/carbon_credit.move:125`)

`sources/roles.move:64` also runs at publish, but it transfers `AdminCap` to the
sender rather than sharing it. `IdentityRegistry` is not created here at all — it was
created by the `bahari_identity` package's own `init`, so its object id comes from
that earlier publish transaction.

These object IDs are needed by the executor service. Find them in the publish
transaction output under "Created Objects", or query:

```bash
iota client objects --address $(iota client active-address)
```

Set in executor service config. All four are read at `executor/src/index.ts:40-43`,
and the handler that needs one throws rather than guessing: `ANCHOR_` at `:311`,
`IDENTITY_` at `:225`, `CARBON_CREDIT_` at `:725`, `MRV_` at `:841`.
```bash
ANCHOR_REGISTRY_OBJECT_ID=<object ID>          # created by this package
MRV_REGISTRY_OBJECT_ID=<object ID>             # created by this package
CARBON_CREDIT_REGISTRY_OBJECT_ID=<object ID>   # created by this package
IDENTITY_REGISTRY_OBJECT_ID=<object ID>        # from the bahari_identity publish tx
```

## Running the Move tests locally

`iota move test` passes on the committed manifest: 15 tests in `chain/tests`, and the vendored
`chain/deps/bahari_identity` package carries 17 of its own. Measured 2027-01-01 with
`iota 1.19.1-fa39361cc638` — the CLI `.github/workflows/chain.yml` installs — and with
`iota 1.38.2-90f5b492aa34`; both report `Test result: OK. Total tests: 15; passed: 15; failed: 0`, and
the whole package needs no local path outside the repository.

Two environment facts that bite, both checked on the machine that wrote them:

- **The framework cache is keyed by the pinned tag.** `chain/Move.toml` pins `Iota` to tag `v1.19.1`,
  which `iota` materialises as `~/.move/https___github_com_iotaledger_iota_git_v1.19.1` (63 MB here,
  with a `.lock` beside it). Clearing a *different* name fixes nothing: the version of this section
  before 2027-01-01 told you to delete `~/.move/https___github_com_iotaledger_iota_git_testnet`, and no
  such directory exists here — `ls ~/.move` returns exactly the `v1.19.1` entry and its lock. That
  instruction predates the git pin, when the manifest named a branch.
- **`chain/deps/` has to be present.** `move build` resolves `[dev-dependencies]` as well as
  `[dependencies]`, so a copy of `chain/` without `chain/deps/` fails at
  `Parsing manifest for 'bahari_identity'` → `No such file or directory (os error 2)` and never
  compiles. The CI copy steps carry `chain/deps` for that reason.

The vendored package has its own tracked `chain/deps/bahari_identity/Move.lock` — 26 lines, `compiler-version
= "1.19.1"` at `:24` — written by the CLI CI installs. Under 1.19.1, `move build` there (12 warnings) and
`move test` (17/17, 14 warnings) both leave it untouched; under 1.38.2 only `move build` rewrites that one
line, exactly as it does in the parent package. Two things about that lock are worth knowing before you
"just delete it to see what happens": its line 5 `manifest_digest` is the uppercase sha256 of the
`Move.toml` bytes, so a manifest edit — comments included — has to be followed by a regeneration; and
`move test` overwrites `build/bahari_identity/bytecode_modules/identity.mv` with the test-instrumented
module (2138 bytes), so the 1715-byte module that matches the deployment only ever comes out of a clean
`move build`.

`brew upgrade iota` is not the fix on this machine either: there is no `iota` binary in
`/opt/homebrew/bin` and `brew list --versions iota` names no installed formula. The CLIs used for every
measurement in this repository live under `/tmp/bmrv-toolchain/`.

The compiler is noisy about style but not about correctness: 65 warnings on `iota move build` and 66 on
`iota move test`, counted as `grep -c 'warning\[W'` — `duplicate_alias` and unused aliases in the
sources, identical under both CLIs, and none of them an error.

## Executor service contract

The Go backend's `chain.IOTA` adapter (`internal/chain/iota.go`) sends HTTP POST
requests to `IOTA_EXECUTOR_URL` with this JSON shape:

```json
{
  "operation": "anchor",
  "package_id": "<PACKAGE_ID>",
  "idempotency_key": "<ProvenanceEvent UUID>",
  "kind": "achieved_unverified",
  "commitment": "<sha256 hex>",
  "canonical_json": "<base64 canonical JSON bytes>",
  "issuer_did": "did:iota:testnet:...",
  "previous_object_id": "<object ID or empty string>",
  "network": "testnet"
}
```

And for identity provisioning:

```json
{
  "operation": "provision_identity",
  "package_id": "<PACKAGE_ID>",
  "idempotency_key": "<user UUID>",
  "public_key": "<hex Ed25519 public key>",
  "network": "testnet"
}
```

The executor must:
1. Build a Move PTB (Programmable Transaction Block) calling the appropriate entry
2. Sign with its sponsored gas wallet
3. Submit to IOTA testnet RPC
4. Read back the created object to confirm
5. Return `{ "did": ..., "transaction_reference": ..., "object_id": ... }`
   or `{ "transaction_reference": ..., "object_id": ... }` for anchors

The EcoTrack executor service handles this pattern exactly. Point it at this
package instead of `plastic_chain` by updating `IOTA_PACKAGE_ID`.

## Anchor idempotency

`notary::anchor_sponsored` uses a shared `AnchorRegistry` with dynamic fields
keyed by `event_id`. A duplicate event_id aborts with `EDuplicateAnchor` (code 4).
The Go backend's idempotency key is the `ProvenanceEvent.ID` UUID — the same
event can never be double-anchored.

## Corrections are additive

When a PM correction supersedes an earlier anchor:
1. A new `ProvenanceAnchor` is created with `previous_object_id` pointing to the old one
2. `emit_superseded` emits an `AnchorSuperseded` event
3. The old anchor stays on-chain, frozen and immutable
4. Verifiers follow the supersession chain to find the authoritative anchor

This mirrors the BahariMRV SPEC principle: "Corrections are additive. Anchored
records are never rewritten."
