#!/usr/bin/env python3
"""Change-level migration parity gate (TODO.md item 14).

The two embedded migration sets are not the same changes under two dialects: Postgres carries
an extra file (000010_satellite_tile_zoom.sql), so from 000010 onward every Postgres number sits
one higher than its SQLite twin, and no pair is byte-identical. A job that compares filenames
therefore proves nothing. This script pairs by *change* and checks the things that actually have
to agree.

Static half (no database, no network):
  1. every file is NNNNNN_snake_case.sql, paired by the change name;
  2. exactly the declared Postgres-only changes have no SQLite twin, and each explains itself
     with a `-- PARITY:` line; no SQLite-only change is allowed;
  3. the number offset never decreases and never exceeds 1 (the drift that would silently
     re-pair two changes);
  4. per pair, `INSERT OR IGNORE` (SQLite) and unqualified `ON CONFLICT DO NOTHING` (Postgres)
     appear the same number of times, and no Postgres `ON CONFLICT (cols)` survives in code.
     This is the defect that made a fresh Postgres database un-migratable: 000019 renamed a
     seeded methodology and then re-offered its UNIQUE code under a new id, and
     `ON CONFLICT (id)` arbitrates only the primary key. SQLite's `INSERT OR IGNORE` ignores
     any conflict, so nothing in the suite CI runs could see it. Comments are stripped first --
     the file that explains that bug still contains the string `ON CONFLICT (id)`.
  5. no `;` appears inside a `--` or /* */ comment in any file. database.go's splitStatements has no
     notion of a comment, so such a semicolon ends its statement mid-sentence and the binary cannot
     apply the migration. `psql -f` is immune, which is why this has to be a static rule.

Live half (--require-live, or whenever a DSN is supplied): apply both sets, in filename order,
to a fresh Postgres schema and a fresh SQLite file, then compare the resulting schema: table
names, per-table column names, and uniqueness shapes (table, ordered columns, is_unique,
primary keys excluded, because a UNIQUE constraint becomes an autoindex in SQLite and a named
constraint index in Postgres). Type names and storage are deliberately not compared; they are
supposed to differ.

What this does not prove: it never touches a database that already exists, so it cannot detect a
divergence that only exists in a live deployment, and a migration edited in place stays applied to
older databases without re-running (schema_migrations records a version with no checksum).
"""

import argparse
import os
import re
import shutil
import subprocess
import sqlite3
import sys
import tempfile

MIG_SUBPATH = "backend/internal/database/migrations"
PG_ONLY_OK = {"satellite_tile_zoom"}
FILE_RE = re.compile(r"^(\d{6})_([a-z0-9_]+)\.sql$")

findings = []


def ok(msg):
    print("ok   %s" % msg)


def fail(msg):
    findings.append(msg)
    print("FAIL %s" % msg)


def strip_comments(text):
    text = re.sub(r"/\*.*?\*/", " ", text, flags=re.S)
    return "\n".join(re.sub(r"--.*$", "", line) for line in text.split("\n"))


def comment_semicolons(text):
    """Line numbers where a `;` sits inside a `--` or /* */ comment.

    backend/internal/database/database.go:117 `splitStatements` cuts a migration on semicolons and
    skips only quoted literals and dollar-quoted bodies -- it has no notion of a comment -- so a
    semicolon written in prose ends the statement early and the driver gets a fragment starting
    mid-sentence. Two PARITY comments in this slice did exactly that. `psql -f` never sees the
    problem because it reads whole files, so the live half of this script cannot catch it either;
    internal/database/database_test.go:272 pins the same rule in Go.
    """
    hits = []
    line = 1
    i = 0
    n = len(text)
    while i < n:
        c = text[i]
        if c == "\n":
            line += 1
            i += 1
            continue
        if c in "'\"":                                  # mirror the splitter's literal skipping
            q = c
            i += 1
            while i < n and text[i] != q:
                if text[i] == "\\":
                    i += 1
                i += 1
            i += 1
            continue
        if c == "$":
            m = re.match(r"\$[A-Za-z_0-9]*\$", text[i:])
            if m:
                tag = m.group(0)
                end = text.find(tag, i + len(tag))
                if end != -1:
                    line += text.count("\n", i, end + len(tag))
                    i = end + len(tag)
                    continue
            i += 1
            continue
        if text.startswith("--", i):
            j = text.find("\n", i)
            j = n if j == -1 else j
            if ";" in text[i:j]:
                hits.append(line)
            i = j
            continue
        if text.startswith("/*", i):
            j = text.find("*/", i + 2)
            j = n if j == -1 else j
            if ";" in text[i:j]:
                hits.append(line + text.count("\n", i, j))
            line += text.count("\n", i, j)
            i = j + 2
            continue
        i += 1
    return hits


def load(kind, root):
    d = os.path.join(root, MIG_SUBPATH, kind)
    out = {}
    if not os.path.isdir(d):
        fail("%s directory is missing: %s" % (kind, d))
        return out
    for f in sorted(os.listdir(d)):
        if not f.endswith(".sql"):
            continue
        m = FILE_RE.match(f)
        if not m:
            fail("%s/%s is not NNNNNN_snake_case.sql" % (kind, f))
            continue
        out[m.group(2)] = (int(m.group(1)), os.path.join(d, f), f)
    return out


def static_half(root, pg, lite):
    if not pg or not lite:
        return
    ok("file naming: %d postgres, %d sqlite, all NNNNNN_change.sql" % (len(pg), len(lite)))

    bad = []
    for kind, d in (("postgres", pg), ("sqlite", lite)):
        for name in sorted(d):
            for line in comment_semicolons(open(d[name][1]).read()):
                bad.append("%s/%s:%d" % (kind, d[name][2], line))
    if bad:
        fail("a `;` inside a comment would cut a statement early for database.go's splitter: %s"
             % ", ".join(bad))
    else:
        ok("no `;` inside any comment in %d files (database.go splits on semicolons, ignoring none)"
           % (len(pg) + len(lite)))

    pg_only = sorted(set(pg) - set(lite))
    lite_only = sorted(set(lite) - set(pg))
    if pg_only != sorted(PG_ONLY_OK):
        fail("unexpected postgres-only changes: %s (declared: %s)" % (pg_only, sorted(PG_ONLY_OK)))
    else:
        for name in pg_only:
            text = open(pg[name][1]).read()
            if not re.search(r"^--\s*PARITY:", text, re.M):
                fail("postgres-only %s has no `-- PARITY:` explanation line" % pg[name][2])
            else:
                ok("postgres-only %s explains itself" % pg[name][2])
    if lite_only:
        fail("sqlite-only changes have no postgres twin: %s" % lite_only)
    else:
        ok("no sqlite-only change")

    shared = sorted(set(pg) & set(lite), key=lambda n: lite[n][0])
    last = 0
    drift = []
    for name in shared:
        delta = pg[name][0] - lite[name][0]
        if delta not in (0, 1) or delta < last:
            drift.append("%s pg %06d / sqlite %06d" % (name, pg[name][0], lite[name][0]))
        last = max(last, delta)
    if drift:
        fail("the postgres number must sit 0 or 1 ahead of its twin, never behind: %s" % drift)
    else:
        ok("number offset monotonic across %d pairs (%d share a number, %d are postgres+1)" % (
            len(shared), sum(1 for n in shared if pg[n][0] == lite[n][0]),
            sum(1 for n in shared if pg[n][0] == lite[n][0] + 1)))

    unequal, qualified = [], []
    for name in shared:
        a = strip_comments(open(pg[name][1]).read())
        b = strip_comments(open(lite[name][1]).read())
        npc = len(re.findall(r"ON\s+CONFLICT\s+DO\s+NOTHING", a, re.I))
        nic = len(re.findall(r"INSERT\s+OR\s+IGNORE", b, re.I))
        nq = len(re.findall(r"ON\s+CONFLICT\s*\(", a, re.I))
        if npc != nic:
            unequal.append("%s: postgres %d ON CONFLICT DO NOTHING vs sqlite %d INSERT OR IGNORE"
                           % (name, npc, nic))
        if nq:
            qualified.append("%s: %d qualified ON CONFLICT (cols)" % (name, nq))
    if unequal:
        fail("ignore-clause parity broken: %s" % "; ".join(unequal))
    else:
        ok("ignore-clause parity holds for all %d pairs" % len(shared))
    if qualified:
        fail("qualified ON CONFLICT reintroduced (it arbitrates only the named key): %s"
             % "; ".join(qualified))
    else:
        ok("no Postgres INSERT relies on ON CONFLICT (cols)")
    return shared


# ── live half ────────────────────────────────────────────────────────────────────────────────

def psql(dsn, sql=None, stdin=None, tuples=False):
    cmd = ["psql", dsn, "-v", "ON_ERROR_STOP=1", "-q"]
    # -tA -F<tab> is what makes the output parseable; without -t psql prints a ruled table and the
    # caller silently reads its borders as data.
    if tuples:
        cmd += ["-t", "-A", "-F", "\t"]
    if sql is not None:
        cmd += ["-c", sql]
    return subprocess.run(cmd, input=stdin, capture_output=True, text=True)


def build_pg(dsn, schema, files):
    r = psql(dsn, "DROP SCHEMA IF EXISTS %s CASCADE; CREATE SCHEMA %s;" % (schema, schema))
    if r.returncode:
        fail("cannot create the throwaway schema: %s" % r.stderr.strip()[:300])
        return None
    try:
        return build_pg_inside(dsn, schema, files)
    finally:
        # Every early return below reports a divergence and hands control back to main(), which exits
        # without reaching the drop. A gate that leaves a schema behind on the day it fails is a gate
        # that cannot be run twice against the same cluster.
        psql(dsn, "DROP SCHEMA IF EXISTS %s CASCADE;" % schema)


def build_pg_inside(dsn, schema, files):
    blob = 'SET search_path TO "%s", public;\n' % schema
    for path in files:
        blob += "\\echo >>> %s\n" % os.path.basename(path)
        blob += open(path).read() + "\n"
    r = psql(dsn, stdin=blob)
    if r.returncode:
        tail = (r.stdout + r.stderr).strip().splitlines()[-6:]
        fail("the postgres set does not apply to a fresh schema: %s" % " | ".join(tail))
        return None
    tables, cols = set(), {}
    r = psql(dsn, "select table_name from information_schema.tables where table_schema='%s'" % schema,
             tuples=True)
    tables = set(r.stdout.split())
    r = psql(dsn, "select table_name, column_name from information_schema.columns "
                  "where table_schema='%s' order by 1,2" % schema, tuples=True)
    for line in r.stdout.splitlines():
        parts = line.split("\t")
        if len(parts) == 2:
            cols.setdefault(parts[0], set()).add(parts[1].lower())
    shapes = set()
    names = {}
    r = psql(dsn, "select c.oid, a.attnum, a.attname from pg_class c join pg_attribute a "
                  "on a.attrelid = c.oid where c.relnamespace = '%s'::regnamespace "
                  "and c.relkind = 'r'" % schema, tuples=True)
    for line in r.stdout.splitlines():
        p = line.split("\t")
        if len(p) == 3:
            names[(p[0], p[1])] = p[2]
    r = psql(dsn, "select i.indrelid::text, c.relname, i.indisunique, i.indisprimary, "
                  "array_to_string(i.indkey, ' ') from pg_index i join pg_class c on c.oid = i.indrelid "
                  "where c.relnamespace = '%s'::regnamespace" % schema, tuples=True)
    for line in r.stdout.splitlines():
        p = line.split("\t")
        if len(p) != 5:
            continue
        oid, t, uniq, prim, key = p
        if prim == "t":
            continue
        shapes.add((t, tuple(names.get((oid, k), "?" + k) for k in key.split()), uniq == "t"))
    return tables, cols, shapes


def build_lite(path, files):
    con = sqlite3.connect(path)
    for f in files:
        try:
            con.executescript(open(f).read())
        except Exception as e:                                    # noqa: BLE001 - reported, not raised
            fail("the sqlite set does not apply to a fresh file: %s: %s" % (os.path.basename(f), e))
            con.close()
            return None
    con.commit()
    tables, cols, shapes = set(), {}, set()
    for (t,) in con.execute("select name from sqlite_master where type='table' "
                            "and name not like 'sqlite_%'"):
        tables.add(t)
        cols[t] = {r[1].lower() for r in con.execute('pragma table_info("%s")' % t)}
        for row in con.execute('pragma index_list("%s")' % t):
            nm, uniq, origin = row[1], bool(row[2]), row[3]
            if origin == "pk":
                continue
            icols = tuple(r[2] for r in con.execute('pragma index_info("%s")' % nm))
            shapes.add((t, icols, uniq))
    con.close()
    return tables, cols, shapes


def compare(built_a, built_b, label_a, label_b):
    a, b = built_a, built_b
    if not a or not b:
        return False
    if a[0] != b[0]:
        fail("table sets differ: only in %s %s, only in %s %s"
             % (label_a, sorted(a[0] - b[0]), label_b, sorted(b[0] - a[0])))
    else:
        ok("same %d tables in both engines" % len(a[0]))
    coldiff = {t: (sorted(a[1].get(t, set()) - b[1].get(t, set())),
                   sorted(b[1].get(t, set()) - a[1].get(t, set())))
               for t in set(a[0]) & set(b[0]) if a[1].get(t) != b[1].get(t)}
    if coldiff:
        for t, (x, y) in sorted(coldiff.items()):
            fail("column names differ on %s: only in %s %s, only in %s %s" % (t, label_a, x, label_b, y))
    else:
        ok("same column names on all %d shared tables" % len(set(a[0]) & set(b[0])))
    if a[2] != b[2]:
        for t, c, u in sorted(a[2] - b[2]):
            fail("uniqueness shape only in %s: %s(%s)%s"
                 % (label_a, t, ",".join(c), " unique" if u else ""))
        for t, c, u in sorted(b[2] - a[2]):
            fail("uniqueness shape only in %s: %s(%s)%s"
                 % (label_b, t, ",".join(c), " unique" if u else ""))
    else:
        ok("same %d uniqueness shapes (unique constraints and indexes, PKs excluded)" % len(a[2]))
    return not coldiff and a[0] == b[0] and a[2] == b[2]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--pg-dsn", default=os.environ.get("BAHARIMRV_TEST_POSTGRES_DSN")
                    or os.environ.get("MIGRATION_PARITY_PG_DSN") or "",
                    help="connection URI for a throwaway schema; the live half is skipped without one")
    ap.add_argument("--require-live", action="store_true",
                    help="fail instead of skipping when no DSN is supplied")
    ap.add_argument("--root", default=None)
    args = ap.parse_args()

    root = args.root or subprocess.run(["git", "rev-parse", "--show-toplevel"],
                                       capture_output=True, text=True).stdout.strip()
    if not root or not os.path.isdir(os.path.join(root, MIG_SUBPATH)):
        print("FAIL cannot locate %s" % MIG_SUBPATH)
        return 2

    pg, lite = load("postgres", root), load("sqlite", root)
    static_half(root, pg, lite)

    if not args.pg_dsn:
        if args.require_live:
            fail("--require-live was passed but no DSN is set")
        else:
            print("SKIP live schema comparison (no --pg-dsn / BAHARIMRV_TEST_POSTGRES_DSN)")
    else:
        if shutil.which("psql") is None:
            fail("a DSN was supplied but psql is not on PATH")
        else:
            tmp = tempfile.mkdtemp(prefix="bmrv-parity-")
            try:
                schema = "bmrv_parity_%d" % os.getpid()
                sdb = os.path.join(tmp, "parity.db")
                # applied in migration-number order, which is what database.Open does; pairing and
                # offset checks are by change name, so the two orders must not be confused.
                by_num = lambda d: [d[n][1] for n in sorted(d, key=lambda k: d[k][0])]
                a = build_pg(args.pg_dsn, schema, by_num(pg))
                b = build_lite(sdb, by_num(lite))
                if a and b:
                    compare(a, b, "postgres", "sqlite")
            finally:
                shutil.rmtree(tmp, ignore_errors=True)

    if findings:
        print("%d parity finding(s) above" % len(findings))
        return 1
    print("MIGRATION PARITY OK (static half; live half %s)"
          % ("run" if args.pg_dsn else "skipped"))
    return 0


if __name__ == "__main__":
    sys.exit(main())
