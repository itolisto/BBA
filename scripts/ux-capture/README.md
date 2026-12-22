# UX capture

The harness behind the UX audit (`docs/reviews/2026-12-21-ux-audit.md`): it signs in as the demo users of an isolated e2e
stack, walks every menu entry, detail page and dialog it can reach, and records per page and per dialog a screenshot set
and measurements (action gaps, lead, back label, hints, info tips, horizontal overflow, raw translation keys, console
errors). It exists to rerun the capture after the fixes and compare it with the baseline of 2026-12-21.

It reads the web only through the browser (Playwright from `web/node_modules`); it never touches the code under test.

## Safety

- **Isolated stack only.** Run it against an e2e lane (`scripts/e2e.sh --lane N`, ports 14200+N for the web). The tool refuses
  the development stack (`:4200`, `:8080`) and refuses to start without `WEB_PORT` or `UX_WEB_URL`.
- **Phases A and B only read.** Phase C (openers) opens dialogs with every write blocked at the network (`blockWrites`:
  a non-GET to `/api/` is aborted, sign-in aside). The `gap-*.cjs` scripts are different: they **write** through the UI
  (create hires, deposits, sales) to reach states the demo data lacks. Run them on a throwaway lane only.
- **The password** is read from `BBA_DEMO_PASSWORD` only (the demo password of `db/seeds/README.md`, "Demo users"). It is
  never written to a file: every record and log goes through a scrubber, and `sanitize.py` fails when it finds it.
- **Data.** Screenshots show the client's item master (CLAUDE.md allows it only in the demo seed), so
  `scripts/ux-capture/shots/` and `out/` are gitignored and stay on disk. The committed baseline holds measurements and
  labels only (`sanitize.py` drops row texts and item names).

## Run it

1. Bring up a lane stack with the demo story loaded (the audit used lane 8, project `bba-e2e-8`). `scripts/e2e.sh` starts
   and stops its stack around its specs, so the audit started the parts by hand, with the ports and arguments that script
   builds (read its "the stack" section): `docker compose -p bba-e2e-N` on the compose file `e2e.sh` names, with the lane's
   ports exported (`source env.sh` does it, step 2), `up -d --wait postgres mailpit storage`, `run --rm migrate`, `run --rm seed`; the API (`backend/`, `./gradlew :app:bootRun` in the dev
   profile with `--server.port=$API_PORT`, the lane's database, mail and storage ports, and `--bba.http.allowed-origins`
   and `--bba.mail.web-base-url` set to `http://localhost:$WEB_PORT`); the story,
   `BBA_API=http://localhost:$API_PORT/api/v1 BBA_WEB_ORIGIN=http://localhost:$WEB_PORT python3 -I scripts/demo-data.py`
   (`docs/demo/manual-demo.md` section 1.3 lists what it leaves); and the web,
   `BBA_E2E_API_URL=http://localhost:$API_PORT npx ng serve --port $WEB_PORT --proxy-config proxy.e2e.conf.mjs` in `web/`.
   The capture writes only to this lane's database: take the lane first (`--lane auto` of `e2e.sh` skips a lane in use) and
   tear its stack down afterwards with `docker compose -p bba-e2e-N down -v`.
2. Environment (Node 26, as `web/.nvmrc`; a `web/node_modules` in this checkout, or `UX_WEB_DIR` pointing at one):
   ```
   export BBA_DEMO_PASSWORD=...            # from db/seeds/README.md, never printed or stored
   export LANE=8                           # the lane of step 1: sets WEB_PORT etc. (see env.sh)
   source scripts/ux-capture/env.sh        # optional: UX_OUT=<folder> (default scripts/ux-capture/out/)
   ```
3. Inventory, once per user (menus of every demo user; the capture plans list their entries):
   `node scripts/ux-capture/lib/inventory.cjs admin cajero supervisor rrhh ...` writes `$UX_OUT/menus.json`.
   `python3 -I scripts/ux-capture/build-manifest.py` writes `$UX_OUT/manifest.json` (every route and dialog template of
   `web/projects`).
4. Capture. Each (entry, phase) writes one file under `$UX_OUT/work/`; an entry with a file is skipped, so every command
   resumes after an interruption, and a watchdog restarts a hung entry.
   - `scripts/ux-capture/chain.sh`: the whole menu walk (A: the page at 1280 light/dark and 768; B: the first row's
     detail page; C: the openers, each dialog at 1280 and 768, plus the detail page's openers) for the admin plan, the
     direct-URL plan (routes with no menu entry) and the cajero and supervisor till plans. Hours.
   - `scripts/ux-capture/chain2.sh`: phase C for the four seats of the Asociación Solidarista tenant.
   - One phase by hand: `scripts/ux-capture/run-phase.sh A|B|C [--plan plans/plan.json] [--user admin] [--ids a,b] [--from N --to N] [--suffix @cajero]`.
   - `node scripts/ux-capture/lib/shell.cjs` (sign-in, company chooser, splash, rail states) and `shell2.cjs` (the payroll group).
5. Merge: `python3 -I scripts/ux-capture/merge.py` writes `$UX_OUT/metrics.jsonl` and `coverage.json` (which manifest
   routes were reached and why not), already sanitized.
6. Gap pass (optional): `lib/gap-*.cjs` are the scripts of the second pass, which wrote through the UI to reach
   states the walk could not (till sessions and deposits, payroll movements, customer notes, dimension dialogs). They share
   `gaplib.cjs` and append to `$UX_OUT/metrics-gap.jsonl`; they assume the story's data and some run on the state an
   earlier one left (the till ones need the open session and the deposit `UX-0001`), so they are a record of what was
   done, in file-name order per group, not a fixed suite. `gap-dlg.cjs plans/gap-specs-fin.json` runs a list of
   open-this-dialog specs. Then `python3 -I scripts/ux-capture/sanitize.py $UX_OUT/metrics-gap.jsonl`.

## Compare with the baseline

```
python3 -I scripts/ux-capture/compare.py scripts/ux-capture/baseline/2026-12-21 scripts/ux-capture/out
python3 -I scripts/ux-capture/compare.py OLD NEW --only actions,lead,back --limit 40
python3 -I scripts/ux-capture/compare.py OLD NEW --json
```

A folder holds `metrics.jsonl` and, if present, `metrics-gap.jsonl`. Records are matched by kind, entry, user and tag
(pages) or context, opener and title (dialogs); the report lists, per record, every measurement that changed
(`1280` or `768` px) with old and new value, then the records added or removed. Categories (`--only`): `actions` (dialog
button gaps, wrap, distance to the edge, button labels and variants), `lead`, `back` (back button and its label), `hints`
(hints and fields with a hint), `info` (info tips), `overflow` (horizontal overflow, offenders, inner scrollers),
`raw` (raw translation keys), `errors` (console, page, HTTP counts), `header` (h1, header frame, breadcrumbs), `size`
(dialog size class and width). The report never fails: it is for reading, not a gate.

## What is where

| Path | What |
|------|------|
| `lib/common.cjs` | the shared kit: sign-in, menu navigation, shots, the in-page `PAGE_METRICS` and `DIALOG_METRICS` |
| `lib/capture.cjs` | the phases A, B, C; `lib/inventory.cjs`, `shell.cjs`, `shell2.cjs`, `gaplib.cjs`, `gap-*.cjs` |
| `plans/` | the entries to walk (`plan.json` admin menu, `plan-direct.json`, `plan-till.json`, `plan-aso-*3.json`) and gap specs |
| `fixtures/proof.png` | the 1x1 image the gap pass uploads as a proof |
| `build-manifest.py`, `merge.py`, `sanitize.py`, `compare.py` | manifest of routes, merge into metrics and coverage, cleaning, comparison |
| `baseline/2026-12-21/` | the audit's data: `metrics.jsonl`, `metrics-gap.jsonl`, `coverage.json`, `coverage-gap.md`, `menus.json`, `manifest.json` |
| `out/` (ignored) | a run's `work/`, `shots/`, `logs/`, `metrics.jsonl`, `coverage.json`, `metrics-gap.jsonl` |
| `shots/` (ignored) | the audit's 1,534 screenshots (before), kept on the machine of the audit, not in git |

`plan.json` lists menu entry ids as the web's side menu declares them (`data-menu`); when an entry is renamed or added,
extend the plan from `menus.json` (the inventory's output). The baseline's `manifest.json` is the route list of the
commit audited, so a later `manifest.json` differs by design.
