#!/usr/bin/env bash
# Read-only design-system audit for BBA CORE. Greps Angular sources for patterns the
# design-system skill forbids and prints a count per rule.
#
# Usage:
#   bash .claude/skills/design-system/scripts/design-audit.sh            # summary for web/projects
#   bash .claude/skills/design-system/scripts/design-audit.sh -v         # summary + every hit
#   bash .claude/skills/design-system/scripts/design-audit.sh -v path/…  # only these files/dirs
#
# Exit code: 0 when there are no hits, 1 otherwise, 2 when nothing could be scanned.
# Lines containing "design-audit-ignore" are skipped (justify it in a comment).
# Layout (web/CLAUDE.md, "Workspace layout"): shared components live in web/projects/ui/ (the one place raw Material and an
# <h1> are allowed), the global styles that define the tokens in web/projects/ui/src/styles/, the icon subset in
# web/projects/web/src/index.html.

set -u

verbose=0
if [[ "${1:-}" == "-v" ]]; then verbose=1; shift; fi

root="$(git rev-parse --show-toplevel 2>/dev/null || pwd)"
cd "$root" || exit 2

SHARED='^web/projects/ui/'
STYLES='^web/projects/ui/src/styles/'
SKILL='.claude/skills/design-system'

if [[ $# -gt 0 ]]; then
  targets=("$@")
else
  if [[ -d web/projects ]]; then
    targets=(web/projects)
  else
    echo "Design-system audit: no targets yet (web/projects does not exist; the frontend is not scaffolded)."
    echo "Total: 0"
    exit 0
  fi
fi

for t in "${targets[@]}"; do
  if [[ ! -e "$t" ]]; then echo "no such path: $t" >&2; exit 2; fi
done

total=0

check() {
  local name="$1" pattern="$2" exclude="${3:-}"
  local hits
  hits="$(grep -rnE --include='*.ts' --include='*.html' --include='*.scss' -e "$pattern" "${targets[@]}" 2>/dev/null \
    | grep -v 'design-audit-ignore' \
    | grep -v '\.spec\.ts:' \
    | { if [[ -n "$exclude" ]]; then grep -vE -e "$exclude"; else cat; fi; })"
  local count=0
  [[ -n "$hits" ]] && count="$(printf '%s\n' "$hits" | wc -l | tr -d ' ')"
  total=$((total + count))
  printf '%5d  %s\n' "$count" "$name"
  if [[ $verbose -eq 1 && $count -gt 0 ]]; then
    printf '%s\n' "$hits" | sed 's/^/         /'
  fi
}

# Multi-line / lookahead checks (perl) over whole .ts, .scss and .html files.
check_perl() {
  local name="$1" regex="$2"
  local hits
  hits="$(find "${targets[@]}" -type f \( -name '*.ts' -o -name '*.scss' -o -name '*.html' \) ! -name '*.spec.ts' 2>/dev/null | while read -r f; do
    perl -0777 -ne 'while (/'"$regex"'/g) { my $pre = substr($_, 0, $-[0]); my $l = ($pre =~ tr/\n//) + 1; my $line = (split /\n/, $_)[$l-1] // ""; print "$ARGV:$l: $line\n" unless $line =~ /design-audit-ignore/; }' "$f"
  done)"
  local count=0
  [[ -n "$hits" ]] && count="$(printf '%s\n' "$hits" | wc -l | tr -d ' ')"
  total=$((total + count))
  printf '%5d  %s\n' "$count" "$name"
  if [[ $verbose -eq 1 && $count -gt 0 ]]; then
    printf '%s\n' "$hits" | sed 's/^/         /'
  fi
}

echo "Design-system audit: ${targets[*]}"
echo

# --- components and patterns -------------------------------------------------
check "raw Material button (use bba-button; menu triggers exempt)" \
  '(^|[[:space:]<])mat-(flat-|stroked-|raised-|icon-)?button([[:space:]>=/]|$)' \
  "matMenuTriggerFor|mat-menu-item|$SHARED"
check "raw dialog width (use dialogSize())" \
  "width:[[:space:]]*['\"][0-9]+(px|vw|%)['\"]"
check "alert()/confirm()/prompt() (use ToastService, ConfirmDialogService, a dialog)" \
  '(^|[^a-zA-Z_.])(window\.)?(alert|confirm|prompt)\(' \
  ':[0-9]+:[[:space:]]+(async )?((protected|private|public) )?(alert|confirm|prompt)\(.*\)(: .*)? \{$'
check "native title= tooltip (use bba-info-tip or a bba-reason line)" \
  '[[:space:]]title="' \
  "$SHARED"
check "matTooltip (use bba-info-tip or a bba-reason line)" \
  '\[?matTooltip\]?='
check "raw <h1> (use bba-page-header / bba-text variant=title)" \
  '<h1[[:space:]>]' \
  "$SHARED"
check "MatSnackBar in features (use ToastService)" \
  'snackBar\.open\(|inject\(MatSnackBar\)' \
  "$SHARED"
check "local loading/empty/error container (use bba-spinner, bba-empty-state, bba-error-state)" \
  '\.(loading|empty|error)-container\b|class="(loading|empty|error)-container'
check "hyphen as an empty value (an empty value is «—»)" \
  "(\|\||\?\?) *'-'|: *'-' *\}\}|>-<"
check "literal aria-label (bind a translated key: [attr.aria-label]=\"'key' | translate\")" \
  '[[:space:]]aria-label="'
check "::ng-deep (change the shared overrides instead)" \
  '::ng-deep'
check "!important (forbidden; the prototype had 3,005)" \
  '!important' \
  "$SHARED"
check "status colour classes (use bba-status-tag)" \
  "\\.(status|estado)-[a-z]+\\b|class=\"(status|estado)-"
check "left colour edge on a card, row or nav item (use bg-selected / the active item's gradient and dot)" \
  'border-left:[[:space:]]*[2-9]px[[:space:]]+solid[[:space:]]+var\(--'
check "native date input (use bba-date-input)" \
  'type="date"'
check "ad hoc number/money formatting (use formatMoney / formatQuantity / bba-amount)" \
  'toFixed\(|new Intl\.NumberFormat|toLocaleString\(' \
  "^web/projects/ui/src/lib/format"

# --- colours and tokens ------------------------------------------------------
check "hex colour literal (use tokens)" \
  '(:|,|\()[[:space:]]*#[0-9a-fA-F]{3,8}([^0-9a-zA-Z_-]|$)' \
  ":[0-9]+:[[:space:]]*(//|\\*|/\\*)|$STYLES"
check "rgb()/rgba() literal (use tokens or color-mix)" \
  'rgba?\([[:space:]]*[0-9]' \
  "$STYLES"
check "var() with fallback (tokens are always defined)" \
  'var\(--[a-z0-9-]+,'
check "Material --mat-sys-* token in feature code" \
  'var\(--mat-sys-'
check "font-family in a feature (use the font tokens through bba-text)" \
  'font-family:' \
  "$STYLES"
check "raw z-index (use --z-*)" \
  'z-index:[[:space:]]*[0-9]' \
  "$STYLES"

# --- sizes: no px in a component except 1px/2px hairlines --------------------
check "px font-size (use bba-text)" \
  'font-size:[[:space:]]*[0-9.]+px' \
  "$STYLES"
check "px line-height (use the line-height tokens)" \
  'line-height:[[:space:]]*[0-9.]+px' \
  "$STYLES"
check "px height/min-height on a control or row (use --control-height, --row-height)" \
  '(^|[^a-z-])(min-)?height:[[:space:]]*([3-9]|[1-9][0-9]+)px' \
  "$STYLES"
check "px padding/gap/margin of 3px or more (use --space-*)" \
  '(padding|gap|margin)(-(top|right|bottom|left|inline|block)(-(start|end))?)?:[[:space:]]*[^;]*\b([3-9]|[1-9][0-9]+)px' \
  "$STYLES"
check "px border-radius (use --radius-*)" \
  'border-radius:[[:space:]]*[1-9][0-9]*px' \
  "$STYLES"
check "width media query (use bp.down/up mixins)" \
  '@media[^{]*(max|min)-width' \
  "$STYLES"

# --- multi-line checks -------------------------------------------------------
check_perl ".form-error icon without aria-hidden" \
  'class="form-(?:error|warning)"[^>]*>\s*<mat-icon(?![^>]*aria-hidden)'
check_perl "row/card keyboard handler without target guard (Enter bubbles from inner buttons)" \
  '\(keydown\.(?:enter|space)\)="(?!\$event\.target === \$event\.currentTarget|\$event\.stopPropagation|\$event\.preventDefault|on\w*(Key|Enter|Space)\()'
check_perl "hover lift (translateY on :hover; hover changes colour only)" \
  ':hover[^{]*\{[^}]*translateY\('
check_perl "disabled by opacity (use text-muted on bg-sunken)" \
  '(?:disabled|\.mat-mdc-button-disabled)[^{;]*\{[^}]*opacity:\s*0?\.[0-9]'
check_perl "icon sized in px (use --icon-*)" \
  'mat-icon[^{}]{0,80}\{[^}]*(?:width|height|font-size):\s*[0-9]+px'

# --- cross-file checks (python3): token inventory, icon subset, Enter-to-submit
py_hits="$(python3 -I - "$root" "$SKILL" "${targets[@]}" <<'PY'
import os, re, sys
root, skill, targets = sys.argv[1], sys.argv[2], sys.argv[3:]
def files(exts):
    for t in targets:
        t = t if os.path.isabs(t) else os.path.join(root, t)
        if os.path.isfile(t):
            if t.endswith(exts) and not t.endswith('.spec.ts'): yield t
            continue
        for dp, _, fs in os.walk(t):
            for f in fs:
                if f.endswith(exts) and not f.endswith('.spec.ts'): yield os.path.join(dp, f)

# Token allowlist: the inventory block of references/foundations.md (generated by contrast-check.py --inventory).
allow = set()
try:
    found = open(os.path.join(root, skill, 'references/foundations.md'), encoding='utf-8').read()
    m = re.search(r'<!-- tokens:start -->(.*?)<!-- tokens:end -->', found, re.S)
    allow = set(re.findall(r'--[a-z0-9-]+', m.group(1))) if m else set()
except OSError:
    pass
if not allow:
    print('TOKEN (inventory): no token inventory found in references/foundations.md')
for p in sorted(set(files(('.ts', '.html', '.scss')))):
    rel = os.path.relpath(p, root)
    if rel.startswith('web/projects/ui/src/styles/'): continue   # the global styles define the tokens
    s = open(p, encoding='utf-8').read()
    local = set(re.findall(r'(--[a-z0-9-]+)\s*:', s)) | set(re.findall(r'\[style\.(--[a-z0-9-]+)\]', s))
    for m in re.finditer(r'var\((--[a-z0-9-]+)', s):
        name = m.group(1)
        if name.startswith('--mat-') or name in allow or name in local: continue
        line = s[:m.start()].count('\n') + 1
        if 'design-audit-ignore' in s.split('\n')[line-1]: continue
        print(f'TOKEN {rel}:{line}: {name} is not in the token inventory of references/foundations.md')

subset = None
try:
    html = open(os.path.join(root, 'web/projects/web/src/index.html'), encoding='utf-8').read()
    m = re.search(r'icon_names=([^&"]*)', html)
    subset = set(m.group(1).split(',')) if m else None
except OSError:
    pass
icon_pats = [r'<mat-icon[^>]*>\s*([a-z][a-z0-9_]+)\s*</mat-icon>', r'\bicon="([a-z][a-z0-9_]+)"', r"\bicon:\s*'([a-z][a-z0-9_]+)'"]
if subset is not None:
    for p in sorted(set(files(('.ts', '.html')))):
        s = open(p, encoding='utf-8').read(); rel = os.path.relpath(p, root)
        for pat in icon_pats:
            for m in re.finditer(pat, s):
                line = s[:m.start()].count('\n') + 1
                if m.group(1) not in subset and 'design-audit-ignore' not in s.split('\n')[line-1]:
                    print(f'ICON {rel}:{line}: "{m.group(1)}" is not in icon_names= of web/projects/web/src/index.html')

for p in sorted(set(files(('.ts', '.html')))):
    s = open(p, encoding='utf-8').read(); rel = os.path.relpath(p, root)
    for m in re.finditer(r'<form\b[^>]*\(ngSubmit\)="[^"]+"[^>]*>', s):
        tag = m.group(0); end = s.find('</form>', m.end()); inner = s[m.end():end]
        fid = re.search(r'\bid="([^"]+)"', tag)
        if re.search(r'<(?:bba-button|button)\b[^>]*type="submit"', inner): continue
        if fid and re.search(r'form="' + re.escape(fid.group(1)) + '"', s): continue
        print(f'FORM {rel}:{s[:m.start()].count(chr(10))+1}: (ngSubmit) form has no submit button (Enter does nothing); give it an id and use type="submit" form="<id>"')
PY
)"
for kind in TOKEN ICON FORM; do
  case $kind in
    TOKEN) label="token not in the inventory of foundations.md (undefined, retired or a typo)";;
    ICON)  label="icon missing from web/projects/web/src/index.html icon_names= subset (renders as text)";;
    FORM)  label="form without a submit button (Enter can't submit)";;
  esac
  hits="$(printf '%s\n' "$py_hits" | grep "^$kind " | sed "s/^$kind //")"
  count=0; [[ -n "$hits" ]] && count="$(printf '%s\n' "$hits" | wc -l | tr -d ' ')"
  total=$((total + count)); printf '%5d  %s\n' "$count" "$label"
  if [[ $verbose -eq 1 && $count -gt 0 ]]; then printf '%s\n' "$hits" | sed 's/^/         /'; fi
done

echo
echo "Manual checks (not greppable): every (ngSubmit) handler starts with an in-flight guard (references/dialogs.md);"
echo "the screen was looked at in light and dark at 375, 768 and 1280 px (references/responsive.md); every new colour"
echo "pair is in tokens.json and contrast-check.py passes (references/accessibility.md)."
echo
echo "Total: $total"
[[ $total -eq 0 ]]
