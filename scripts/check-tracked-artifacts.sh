#!/usr/bin/env bash
# Repo hygiene gate (TODO.md item 22).
#
# Three things this repository has actually been wrong about, made executable:
#   1. an ignore entry for a path git already tracks does nothing, and says nothing (item 19);
#   2. a `go build` output committed beside the module is 26 MB nobody notices (item 19 residual);
#   3. dev SQLite databases and evidence scratch dirs get swept up by `git add -A`.
#
# Run from anywhere; it resolves the repository root itself. Exit 0 = clean tree.
set -uo pipefail

root=$(git rev-parse --show-toplevel) || { echo "not a git repository"; exit 2; }
cd "$root" || exit 2

MAX_BYTES=${MAX_BYTES:-5242880}   # 5 MiB
fail=0
# `|| [ -n "$line" ]` is not decoration: command substitution strips the trailing newline, so a
# plain `while read` silently drops the last finding. Verified against a tree with two oversized
# files, where it printed one.
list() { while IFS= read -r line || [ -n "$line" ]; do [ -n "$line" ] && printf '  %s\n' "$line"; done; }

# 1. tracked and ignored at the same time: the ignore rule is a no-op, silently.
# --no-index is the whole point of this check. Without it `git check-ignore` consults the
# index and reports a tracked path as not ignored, so the exact case item 19 hit — a rule
# written for a file git is already carrying — reads as clean.
overlap=$(git ls-files -z | git check-ignore --stdin --no-index -z 2>/dev/null | tr '\0' '\n')
if [ -n "$overlap" ]; then
  echo "FAIL tracked but ignored — the .gitignore entry does nothing:"
  printf '%s\n' "$overlap" | list
  fail=1
else
  echo "ok   no tracked file is also ignored"
fi

# 2. oversized tracked files.
big=$(git ls-files -z | while IFS= read -r -d '' p; do
       [ -f "$p" ] || continue
       n=$(wc -c < "$p" | tr -d ' ')
       [ "$n" -gt "$MAX_BYTES" ] && printf '%s (%s bytes)\n' "$p" "$n"
     done)
if [ -n "$big" ]; then
  echo "FAIL tracked files over $MAX_BYTES bytes (build output belongs out of git):"
  printf '%s' "$big" | list
  fail=1
else
  echo "ok   no tracked file over $MAX_BYTES bytes"
fi

# 3. developer scratch paths must never be tracked.
scratch=$(git ls-files 'backend/tmp-*' 'backend/server' '*.db')
if [ -n "$scratch" ]; then
  echo "FAIL tracked scratch artifacts:"
  printf '%s\n' "$scratch" | list
  fail=1
else
  echo "ok   no tracked backend/tmp-*, backend/server or *.db path"
fi

if [ "$fail" -eq 0 ]; then
  echo "ALL CLEAN ($(git ls-files | wc -l | tr -d ' ') tracked files)"
fi
exit "$fail"
