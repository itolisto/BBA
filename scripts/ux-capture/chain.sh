#!/usr/bin/env bash
# The whole menu capture, in the order of the audit: every phase for the admin plan, the direct-URL plan and the two till users.
# usage: LANE=8 BBA_DEMO_PASSWORD=... chain.sh   (hours; logs under $UX_OUT/logs; resumable: rerun after an interruption)
set -u
source "$(cd "$(dirname "$0")" && pwd)/env.sh" || exit 2
cd "$UXC"; mkdir -p "$UX_OUT/logs"; L="$UX_OUT/logs"
./run-phase.sh A > "$L/phaseA.log" 2>&1
./run-phase.sh B > "$L/phaseB.log" 2>&1
./run-phase.sh C > "$L/phaseC.log" 2>&1
./run-phase.sh A --plan plan-direct.json > "$L/phaseAdirect.log" 2>&1
./run-phase.sh B --plan plan-direct.json > "$L/phaseBdirect.log" 2>&1
./run-phase.sh C --plan plan-direct.json > "$L/phaseCdirect.log" 2>&1
./run-phase.sh A --plan plan-till.json --user cajero --suffix @cajero > "$L/till-cajero-A.log" 2>&1
./run-phase.sh C --plan plan-till.json --user cajero --suffix @cajero > "$L/till-cajero-C.log" 2>&1
./run-phase.sh A --plan plan-till.json --user supervisor --suffix @supervisor > "$L/till-sup-A.log" 2>&1
./run-phase.sh C --plan plan-till.json --user supervisor --suffix @supervisor > "$L/till-sup-C.log" 2>&1
echo ALLDONE > "$L/chain.done"
