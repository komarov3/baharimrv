#!/usr/bin/env python3
"""npm advisory gate for the BahariMRV workspaces (TODO.md item 21).

    npm audit --json --package-lock-only | python3 -I scripts/check-npm-advisories.py
    python3 -I scripts/check-npm-advisories.py --audit /tmp/audit.json --today 2027-01-31

The repository has one lockfile at the root and three workspaces (web, admin-dashboard, executor), so
one audit covers all three. `npm audit` alone answers "how many advisories are in the tree", which is
the question this repository already knew the answer to and could not act on: 12 packages, 25
(ghsa, package) advisory pairs, and a fix that is a semver-major for 19 of them. The question that
decides whether a developer should stop and look is a different one, and it is answered from the
lockfile rather than from npm's summary:

  * which of these are reachable from a **production** dependency of a workspace that gets deployed,
  * whether an acceptance recorded in scripts/npm-advisory-baseline.json is still true, and
  * whether anyone still intends to look at it.

Reachability is derived by walking `packages` in package-lock.json from each workspace's own
`dependencies` + `optionalDependencies`, transitively, resolving a nested requirement against the
nearest ancestor `node_modules/` entry the way npm does. npm's own `dev` marker is reported next to it
as a cross-check but is never the input to a verdict: this repo has already seen one gate trust a
field that described an installed tree rather than the committed one (item 14, splitStatements).

It fails, loudly and on every push, when:
  1. npm reports an advisory that is not in the baseline       - nobody has looked at it,
  2. the baseline lists an advisory npm no longer reports      - the acceptance is stale, delete it,
  3. severity, range or production reachability has drifted    - the decision was about other facts,
  4. an entry's review_by date is in the past                  - the acceptance has expired,
  5. the audit output is missing, truncated or not JSON        - `npm audit` exits 1 on vulnerabilities,
                                                                    so a pipe must not swallow that.

Exit 0 means "every advisory in this tree has an owner's decision attached to it and none of those
decisions has gone stale". It does not mean "there are no vulnerabilities": there are 25, and two of
them are in the executor's chain client.
"""
import argparse
import json
import os
import subprocess
import sys
from datetime import date

SEV_ORDER = ["critical", "high", "moderate", "low", "info"]


def load_lock(path):
    with open(path, encoding="utf-8") as fh:
        return json.load(fh).get("packages", {})


def workspace_names(pkgs):
    """The declared workspaces. `packages[""].workspaces` is authoritative; a key with no slash is the
    fallback for a lock written without it, and it deliberately excludes `web/node_modules/qrcode`,
    which is a nested entry and not a workspace."""
    declared = pkgs.get("", {}).get("workspaces") or []
    if declared:
        return sorted(declared)
    return sorted(k for k in pkgs if k and "/" not in k)


def resolve(pkgs, name, from_dir):
    """The lock key npm would use for `name` required from `from_dir` (nearest ancestor wins)."""
    parts = from_dir.split("/") if from_dir else []
    while True:
        cand = "/".join(parts + ["node_modules", name])
        if cand in pkgs:
            return cand
        if not parts:
            return None
        parts = parts[:-1]


def production_closure(pkgs, ws):
    """Every lock path reachable from workspace `ws`'s declared production dependencies."""
    seeds = []
    for group in ("dependencies", "optionalDependencies"):
        for dep in pkgs.get(ws, {}).get(group, {}):
            key = resolve(pkgs, dep, ws)
            if key:
                seeds.append(key)
    seen, stack = set(), list(seeds)
    while stack:
        key = stack.pop()
        if key in seen:
            continue
        seen.add(key)
        # The lock key *is* the directory a nested requirement resolves from: `web/node_modules/react`
        # looks in `web/node_modules/react/node_modules/*`, then `web/node_modules/*`, then
        # `node_modules/*`. Stripping the leading `node_modules/` here would break the second step.
        for group in ("dependencies", "optionalDependencies", "peerDependencies"):
            for dep in pkgs.get(key, {}).get(group, {}):
                nxt = resolve(pkgs, dep, key)
                if nxt:
                    stack.append(nxt)
    return seen


def advisory_pairs(audit):
    """[(ghsa, package, severity, range)] from an `npm audit --json` report."""
    out = []
    for name, v in audit.get("vulnerabilities", {}).items():
        for via in v.get("via", []):
            if not isinstance(via, dict):
                continue                       # a transitive package name, not an advisory
            url = via.get("url", "")
            ghsa = url.rsplit("/", 1)[-1] if "/advisories/" in url else None
            if not ghsa:
                continue
            out.append((ghsa, name, via.get("severity"), via.get("range")))
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--audit", default="-", help="npm audit --json output, - for stdin")
    ap.add_argument("--lock", default=None, help="default: <root>/package-lock.json")
    ap.add_argument("--baseline", default=None, help="default: scripts/npm-advisory-baseline.json")
    ap.add_argument("--root", default=None)
    ap.add_argument("--today", default=None, help="YYYY-MM-DD; only for replaying a past run")
    args = ap.parse_args()

    root = args.root or subprocess.run(["git", "rev-parse", "--show-toplevel"],
                                       capture_output=True, text=True).stdout.strip()
    if not root or not os.path.isdir(os.path.join(root, "scripts")):
        print("FAIL cannot locate the repository root (pass --root)")
        return 1
    lock_path = args.lock or os.path.join(root, "package-lock.json")
    base_path = args.baseline or os.path.join(root, "scripts", "npm-advisory-baseline.json")

    try:
        raw = sys.stdin.read() if args.audit == "-" else open(args.audit, encoding="utf-8").read()
    except OSError as e:
        print("FAIL cannot read the audit output: %s" % e)
        return 1
    if not raw.strip():
        print("FAIL empty audit output. `npm audit --json` exits 1 when it finds vulnerabilities, so a")
        print("     pipeline under `set -e` can reach this script with nothing - run npm to a file with")
        print("     `|| true` and pass the file, never a bare pipe.")
        return 1
    try:
        audit = json.loads(raw)
    except ValueError as e:
        print("FAIL audit output is not JSON (%s). First line: %r" % (e, raw.split("\n")[0][:90]))
        return 1
    if "vulnerabilities" not in audit or "metadata" not in audit:
        print("FAIL audit JSON has no vulnerabilities/metadata keys: %s"
              % sorted(audit)[:6])
        return 1
    if not os.path.isfile(lock_path):
        print("FAIL no lockfile at %s; reachability cannot be derived" % lock_path)
        return 1
    if not os.path.isfile(base_path):
        print("FAIL no baseline at %s" % base_path)
        return 1

    try:
        today = date.fromisoformat(args.today) if args.today else date.today()
    except ValueError as e:
        print("FAIL --today is not YYYY-MM-DD: %s" % e)
        return 1

    pkgs = load_lock(lock_path)
    ws = workspace_names(pkgs)
    prod = {w: production_closure(pkgs, w) for w in ws}
    prod_names = {w: {k.split("node_modules/")[-1] for k in v} for w, v in prod.items()}

    pairs = advisory_pairs(audit)
    # An advisory is production-reachable if the vulnerable package sits in some deployed workspace's
    # production closure. Workspaces are named so the finding points at the thing to fix.
    live = {}
    for ghsa, name, sev, rng in pairs:
        in_ws = [w for w in ws if name in prod_names[w]]
        live[(ghsa, name)] = {"severity": sev, "range": rng, "production_in": in_ws}

    baseline = json.load(open(base_path, encoding="utf-8"))
    accepted = {}
    for a in baseline.get("advisories", []):
        accepted[(a["ghsa"], a["package"])] = a

    findings = 0

    def fail(msg):
        nonlocal findings
        findings += 1
        print("FAIL %s" % msg)

    def ok(msg):
        print("ok   %s" % msg)

    ws_dep_count = {w: len(pkgs[w].get("dependencies", {})) for w in ws}
    ok("one lockfile, %d workspaces: %s" % (
        len(ws), ", ".join("%s(%d prod deps)" % (w, ws_dep_count[w]) for w in ws)))
    ok("production closures: %s lock entries" %
       ", ".join("%s=%d" % (w, len(prod[w])) for w in ws))

    prod_live = sorted({(k[1], v["severity"], tuple(v["production_in"]))
                        for k, v in live.items() if v["production_in"]})
    dev_live = sorted({k[1] for k, v in live.items() if not v["production_in"]})
    ok("%d (ghsa, package) advisories: %d on %d dev-only packages, %d on %d production-reachable" % (
        len(live),
        sum(1 for v in live.values() if not v["production_in"]), len(dev_live),
        sum(1 for v in live.values() if v["production_in"]), len({p[0] for p in prod_live})))
    for pkg, sev, where in prod_live:
        print("     production: %-16s %-9s in %s" % (pkg, sev, ",".join(where)))

    new = sorted(k for k in live if k not in accepted)
    if new:
        for ghsa, name in new:
            v = live[(ghsa, name)]
            fail("unaccepted advisory %s in %s (%s, %s%s) - scripts/npm-advisory-baseline.json has no "
                 "decision for it" % (ghsa, name, v["severity"], v["range"],
                                      ", PRODUCTION in " + ",".join(v["production_in"])
                                      if v["production_in"] else ""))
    else:
        ok("every advisory npm reports has an entry in the baseline (%d)" % len(live))

    stale = sorted(k for k in accepted if k not in live)
    if stale:
        for ghsa, name in stale:
            fail("stale acceptance: %s / %s is in the baseline but npm no longer reports it - the fix "
                 "landed, delete the entry" % (ghsa, name))
    else:
        ok("no stale acceptance: every baseline entry is still reported by npm")

    drift = 0
    for key, a in sorted(accepted.items()):
        if key not in live:
            continue
        v = live[key]
        if v["severity"] != a["severity"]:
            drift += 1
            fail("severity drift on %s/%s: baseline says %s, npm now says %s"
                 % (a["package"], key[0], a["severity"], v["severity"]))
        if v["range"] != a["range"]:
            drift += 1
            fail("range drift on %s/%s: baseline %r, npm %r"
                 % (a["package"], key[0], a["range"], v["range"]))
        if sorted(v["production_in"]) != sorted(a.get("production_in", [])):
            drift += 1
            fail("reachability drift on %s/%s: baseline %s, lock closure %s%s"
                 % (a["package"], key[0], a.get("production_in") or "dev-only",
                    ",".join(v["production_in"]) or "dev-only",
                    " - THIS IS THE ONE THAT MATTERS" if v["production_in"] else ""))
    if not drift:
        ok("no severity/range/reachability drift against the baseline")

    expired = sorted({a["review_by"] for a in accepted.values()
                      if a.get("accept") == "until-review"
                      and date.fromisoformat(a["review_by"]) < today})
    for d in expired:
        names = sorted({a["package"] for a in accepted.values()
                        if a.get("review_by") == d})
        fail("acceptance expired on %s for %s - re-decide or fix" % (d, ", ".join(names)))
    if not expired:
        nextrev = sorted({a["review_by"] for a in accepted.values()})
        ok("no expired acceptance; %d entries, next review %s"
           % (len(accepted), nextrev[0] if nextrev else "-"))

    # npm's own marker, reported as a cross-check only.
    disagree = sorted({name for (_, name), v in live.items()
                       if pkgs.get("node_modules/" + name, {}).get("dev") is False
                       and not v["production_in"]})
    if disagree:
        print("note npm marks these non-dev while the lock closure says otherwise: %s"
              % ", ".join(disagree))

    counts = {}
    for v in live.values():
        counts[v["severity"]] = counts.get(v["severity"], 0) + 1
    print("     advisories by severity: %s" % ", ".join(
        "%s=%d" % (s, counts[s]) for s in SEV_ORDER if s in counts))
    print("     npm's own package-level view: %s" % json.dumps(
        {k: n for k, n in audit["metadata"]["vulnerabilities"].items() if n}))

    if findings:
        print("%d advisory finding(s) above" % findings)
        return 1
    print("NPM ADVISORIES OK (%d advisories, all accepted and current, %d production-reachable)"
          % (len(live), sum(1 for v in live.values() if v["production_in"])))
    return 0


if __name__ == "__main__":
    sys.exit(main())
