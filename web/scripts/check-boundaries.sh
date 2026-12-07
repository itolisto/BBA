#!/usr/bin/env bash
#
# Enforces the import rules of web/CLAUDE.md, "Workspace layout" (ported from residentialview-web's check-boundaries.sh):
#   shell (projects/web) -> areas -> widgets -> ui, api, core
#   - an area never imports another area
#   - core imports none of ours but the generated api; ui imports only core; widgets imports no area
#   - no project reaches into another project's folder by a relative path, and nothing imports the shell
#   - the shell reaches an area only through its entry points (@bba/<area> for routes, @bba/<area>/menu for the menu)
#   - an area's menu file is data: type imports only
#   - the shell imports ui by file (`@bba/ui/<file>`), never the `@bba/ui` barrel (the initial bundle)
# Plain grep on purpose: nothing to install. Specs are checked too, except where noted.

set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."

fail=0
areas=()
for dir in projects/areas/*/; do areas+=("$(basename "$dir")"); done
area_alt=$(IFS='|'; echo "${areas[*]}")

check() { # <label> <dir> <pattern> [exclude-pattern]
  local hits status=0
  hits=$(grep -rEn --include='*.ts' -e "$3" "$2") || status=$?
  # grep exits 1 when nothing matches; 2 is a broken pattern or path, which must not pass silently.
  if [[ $status -gt 1 ]]; then echo "check-boundaries: grep failed for: $1" >&2; exit 2; fi
  if [[ -n "${4:-}" ]]; then hits=$(printf '%s\n' "$hits" | grep -Ev -e "$4" || true); fi
  if [[ -n "$hits" ]]; then
    echo "boundary violation: $1" >&2
    echo "$hits" >&2
    fail=1
  fi
}

for area in "${areas[@]}"; do
  others=$(printf '%s\n' "${areas[@]}" | grep -vx "$area" | paste -sd'|' - || true)
  if [[ -n "$others" ]]; then
    check "area $area must not import another area" "projects/areas/$area" "from '@bba/($others)(/[^']*)?'"
  fi
  check "area $area must not reach into another folder by a relative path" "projects/areas/$area" "from '(\.\./){2,}(areas|core|ui|widgets|api|web)/"
  menu="projects/areas/$area/src/$area.menu.ts"
  if [[ -f "$menu" ]]; then
    hits=$(grep -En "^import " "$menu" | grep -v "^[0-9]*:import type " || true)
    if [[ -n "$hits" ]]; then
      echo "boundary violation: $menu is data only (type imports only)" >&2
      echo "$hits" >&2
      fail=1
    fi
  fi
done

check "core imports none of ours but @bba/api" projects/core "from '@bba/(ui|widgets|$area_alt)(/[^']*)?'"
check "ui imports only @bba/core" projects/ui "from '@bba/(api|widgets|$area_alt)(/[^']*)?'"
check "widgets must not import an area" projects/widgets "from '@bba/($area_alt)(/[^']*)?'"
for lib in core ui widgets; do
  check "$lib must not reach into another folder by a relative path" "projects/$lib" "from '(\.\./)+(areas|core|ui|widgets|api|web)/"
done
check "nothing imports the shell" projects/areas "from '[^']*projects/web/"
check "the shell must not reach into another folder by a relative path" projects/web "from '(\.\./)+(areas|core|ui|widgets|api)/"
check "the shell reaches an area only through @bba/<area> and @bba/<area>/menu" projects/web "from '@bba/($area_alt)/" "from '@bba/($area_alt)/menu'"
# The initial bundle (web/CLAUDE.md, "The initial bundle"): the barrel would bring every ui file an area uses into main.
check "the shell imports ui by file (@bba/ui/<file>), never the @bba/ui barrel" projects/web "from '@bba/ui'"

if [[ $fail -ne 0 ]]; then
  exit 1
fi
echo "boundaries ok"
