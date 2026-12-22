#!/usr/bin/env bash
# usage: LANE=8 BBA_DEMO_PASSWORD=... run-phase.sh <A|B|C> [capture.cjs arguments]
# Runs one capture phase and restarts it after a watchdog exit (75): an entry with a work file is skipped, so a restart resumes.
set -u
source "$(cd "$(dirname "$0")" && pwd)/env.sh" || exit 2
cd "$UXC"
phase=${1:?phase A, B or C}; shift
for i in $(seq 1 20); do
  node lib/capture.cjs --phase "$phase" "$@"
  rc=$?
  echo "== exit $rc (round $i)"
  [[ $rc -eq 0 ]] && break
done
echo "== phase $phase finished"
