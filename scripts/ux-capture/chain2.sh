#!/usr/bin/env bash
# The Asociación Solidarista tenant: phase C for each of its four seats (users junta3, gerencia3, tesoreria3, contador3).
# usage: LANE=8 BBA_DEMO_PASSWORD=... chain2.sh
set -u
source "$(cd "$(dirname "$0")" && pwd)/env.sh" || exit 2
cd "$UXC"; mkdir -p "$UX_OUT/logs"
for u in junta3 gerencia3 tesoreria3 contador3; do
  ./run-phase.sh C --plan "plan-aso-$u.json" --suffix "@$u" > "$UX_OUT/logs/aso-$u-C.log" 2>&1
done
echo done > "$UX_OUT/logs/chain2.done"
