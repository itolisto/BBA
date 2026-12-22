"""Generate the Design System artifact's files from the repository (the repository is the source).

Usage: python3 -I .claude/skills/design-system/scripts/export-design-system.py [--by "Name"]

Reads  references/tokens.json, foundations.md, patterns.md, components.md, artifact/preamble.md, artifact/open-questions.md
Writes artifact/project/tokens.json            (the artifact's list-shaped tokens)
       artifact/project/README.md              (preamble + foundations + patterns + contrast proofs + open questions)
       artifact/project/components/<Comp>/README.md  for every component folder that has a preview.html (except Cover)
       artifact/project/tokens.css             (the compiled variables, laid out as the type's format.md describes, so the
                                                previews have them before anyone saves on the page; the page takes it over)
       artifact/project/design-system.json     (the index; existing keys kept, lastChange updated)
Previews, components/bundle.css and the cover are hand-written and never touched.
The artifact's tokens.json shape and caps: the type's reference format.md (read it on the artifact).
"""
import json
import os
import re
import sys
from datetime import datetime, timezone

HERE = os.path.dirname(os.path.abspath(__file__))
SKILL = os.path.normpath(os.path.join(HERE, ".."))
REFS = os.path.join(SKILL, "references")
ART = os.path.join(SKILL, "artifact")
PROJECT = os.path.join(ART, "project")
import importlib.util

_spec = importlib.util.spec_from_file_location("contrast_check", os.path.join(HERE, "contrast-check.py"))
_cc = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(_cc)
check_pairs_rows = _cc.check_pairs_rows

# Artifact component folder -> catalogue row (first column of a table in components.md)
PREVIEWED = {
    "Button": "`bba-button`", "ButtonToggleGroup": "`bba-button-toggle-group`", "Menu": "`bba-menu`",
    "Field": "`bba-field`", "TextInput": "text input, textarea", "MoneyInput": "`bba-money-input`",
    "QuantityInput": "`bba-quantity-input`", "DateInput": "`bba-date-input`, range", "Select": "`bba-select`, `bba-combobox`",
    "Combobox": "`bba-select`, `bba-combobox`", "SelectionControls": "checkbox, radio group, `bba-switch`",
    "Search": "`bba-search`", "FileUpload": "`bba-file-upload`",
    "Text": "`bba-text`", "StatusTag": "`bba-status-tag`", "Card": "`bba-card`", "KpiTile": "`bba-kpi-tile`",
    "Amount": "`bba-amount`", "PageHeader": "`bba-page-header`", "KeyValue": "`bba-key-value`", "InfoTip": "`bba-info-tip`", "Reason": "`bba-reason`",
    "Dialog": "`bba-dialog` (via `dialogSize`)", "Drawer": "`bba-drawer`", "FilterRail": "`bba-filter-rail`",
    "Toast": "`ToastService` / `bba-toast`", "Banner": "`bba-banner`", "Popover": "`bba-popover`",
    "Spinner": "`bba-spinner`", "Skeleton": "`bba-skeleton`", "Progress": "`bba-progress`",
    "EmptyState": "`bba-empty-state`", "ErrorState": "`bba-error-state`",
    "Table": "`bba-table`", "TreeTable": "`bba-tree-table`", "FiltersBar": "`bba-filters-bar`",
    "Sidenav": "`bba-sidenav`", "Topbar": "`bba-topbar`", "Tabs": "`bba-tabs`", "Stepper": "`bba-stepper`", "Wizard": "`bba-wizard`",
    "Workspace": "Workspace layout (`bba-workspace`)", "SignIn": "Sign-in", "Print": "Print layout (books, statements, invoices)",
}
# Showcase pages (marker `page`) -> the patterns.md section that describes them
PAGES = {
    "ListScreen": "List screens", "RecordPage": "Record pages", "JournalEntry": "Forms and validation",
    "Dashboard": "Dashboards", "Approval": "Approvals", "Settings": "Settings pages",
    "GeneralLedger": "Print", "TrialBalance": "Print", "BalanceSheet": "Print", "IncomeStatement": "Print",
    "Periods": "List screens", "Dimensions": "Workspace (chart of accounts, dimensions)", "CashFlow": "Dashboards",
    "CashSession": "Dashboards", "Reconciliation": "List screens", "Products": "List screens", "Inventory": "List screens",
    "Transfers": "List screens", "FixedAssets": "List screens", "Payroll": "List screens", "AuditLog": "List screens",
    "UsersProfiles": "List screens", "ApprovalPlans": "Approvals", "Integrations": "Dashboards", "Organization": "Dashboards",
    "Suppliers": "List screens", "SupplierForm": "Forms and validation", "SupplierApproval": "Approvals",
    "PurchaseOrders": "List screens", "PurchaseOrderForm": "Forms and validation", "SupplierInvoices": "List screens",
    "Payables": "List screens", "IsrRetentions": "List screens", "Sales": "List screens", "PointOfSale": "Forms and validation",
    "Quotes": "List screens", "Customers": "List screens", "Receivables": "List screens", "CreditNotes": "List screens",
    "BatchBilling": "Approvals", "FelConfig": "Settings pages", "SatBulkEntries": "Approvals",
}
SAMPLES = {
    "caption": "NIT 1234567-8 · 09/11/2026", "table": "Servicios de seguridad, mes de noviembre", "small": "Proveedor: Seguridad Total, S.A.",
    "body": "Partida 2026-000418 contabilizada en el período 2026-11.", "subheading": "Cuentas por pagar",
    "heading": "Plan de cuentas", "title": "Libro diario", "display": "Q 1,284,350.00",
    "overline": "DATOS GENERALES", "code": "110101001 · 1234567-8",
    "rail-title": "Finanzas y Contabilidad", "splash-signature": "BBA CORE", "splash-title": "Bienvenido",
    "nav-panel-title": "Nóminas", "nav-panel-entry": "Reportes de nómina", "nav-heading": "PRESUPUESTOS",
}
STYLE_WEIGHT = {"heading": 600, "title": 700, "display": 700, "overline": 600, "subheading": 600, "splash-title": 700,
                "rail-title": 700, "nav-panel-title": 700, "nav-heading": 700, "splash-signature": 800}
STYLE_LINE = {"heading": "heading", "title": "heading", "display": "tight", "subheading": "heading", "splash-title": "tight",
              "rail-title": "heading", "nav-panel-title": "heading", "splash-signature": "tight"}
# ADR-0024, amended by ADR-0028: the sizes set in the display face (Open Sans 800), a group of their own; the rest are the body
# face's (the rail's titles are Arial 700 since ADR-0028 option 6).
DISPLAY_FACE = ("splash-signature",)
STYLE_SPACING = {"title": "title", "display": "title", "splash-title": "splash", "nav-heading": "nav-heading", "splash-signature": "splash"}
STYLE_USAGE = {
    "caption": "Metadata, table group headers, tag text, tooltips. The floor: nothing is smaller.",
    "small": "Side navigation items, secondary cells, hints.",
    "table": "Table cells (13.5 px: V136's dense rows).",
    "body": "The default: body text, inputs, table cells, buttons. Arial 15 px (ADR-0020).",
    "subheading": "Card headings and form groups (h3).",
    "heading": "Section headings inside a page and dialog titles (h2).",
    "title": "The page title (one h1 per page).",
    "display": "KPI values and the sign-in wordmark only; tabular when a number.",
    "overline": "Field-group labels, uppercase with letter spacing.",
    "code": "Account codes, NIT, document numbers: the only use of the mono family.",
    "splash-title": "The splash's welcome only (ADR-0024), bold with the splash's letter spacing.",
    "rail-title": "The rail's group titles only (ADR-0028 option 6): Arial 700, a fixed 13 px.",
    "nav-panel-title": "The side panel's group title only (ADR-0028), Arial 700.",
    "nav-panel-entry": "The side panel's entries only (ADR-0028).",
    "nav-heading": "The side panel's section headings only (ADR-0028): uppercase, Arial 700 with letter spacing.",
    "splash-signature": "The splash's signature only (ADR-0024): Open Sans 800 with the splash's letter spacing.",
}


def read(path):
    with open(path, encoding="utf-8") as f:
        return f.read()


def write(path, text):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        f.write(text)


def role_usages(foundations):
    """token -> 'Use' text from the Colour roles table of foundations.md."""
    out = {}
    m = re.search(r"## Colour roles\n(.*?)\n\n", foundations, re.S)
    if not m:
        return out
    for line in m.group(1).splitlines():
        if not line.startswith("| `"):
            continue
        cells = [c.strip() for c in line.strip("|").split("|")]
        names = re.findall(r"`([a-z0-9-]+)`", cells[0])
        for n in names:
            out[n] = cells[1]
            if n.endswith("-*"):
                out[n[:-2]] = cells[1]
    return out


def colour_usage(name, token, roles):
    if token.get("use"):
        return token["use"]
    if name in roles:
        return roles[name]
    stem = name.rsplit("-", 1)[0]
    for key in (name, stem, name.split("-")[0]):
        if key in roles:
            return roles[key]
    return "See the brand book."


def build_tokens(tokens, foundations):
    roles = role_usages(foundations)
    light, dark = tokens["themes"]["light"], tokens["themes"]["dark"]
    colour = {
        "themes": [{"id": "light", "name": "Claro"}, {"id": "dark", "name": "Oscuro"}],
        "tokens": [
            {"name": n, "value": {"light": light[n]["value"].lower(), "dark": dark[n]["value"].lower()},
             "usage": colour_usage(n, light[n], roles)}
            for n in light
        ],
    }
    scale = tokens["scale"]
    fs, lh = scale["font-size"], scale["line-height"]
    def style(name, size):
        return {
            "name": name, "fontSize": size, "lineHeight": lh[STYLE_LINE.get(name, "body")],
            "fontWeight": STYLE_WEIGHT.get(name, 400), "sample": SAMPLES[name], "usage": STYLE_USAGE[name],
            **({"letterSpacing": scale["letter-spacing"][STYLE_SPACING[name]]} if name in STYLE_SPACING else {}),
        }
    styles = [style(name, size) for name, size in fs.items() if name not in DISPLAY_FACE]
    display_styles = [style(name, fs[name]) for name in DISPLAY_FACE]
    styles.append({"name": "overline", "fontSize": fs["caption"], "lineHeight": lh["body"], "fontWeight": 600,
                   "letterSpacing": scale["letter-spacing"]["overline"], "sample": SAMPLES["overline"], "usage": STYLE_USAGE["overline"]})
    type_ = {
        "fonts": [],
        "families": {"body": scale["font-family"]["body"], "display": scale["font-family"]["display"], "mono": scale["font-family"]["mono"]},
        "groups": [
            {"name": "Texto", "family": "body", "note": "Arial, a system font (ADR-0020). Seven sizes, regular and bold (Arial has no others), line heights 1.5 / 1.3 / 1.2.", "styles": styles},
            {"name": "Display", "family": "display", "note": "Open Sans 800 (ADR-0024), self-hosted in the app (one Latin woff2); not stored here, so the specimens fall back to Arial.", "styles": display_styles},
            {"name": "Identificadores", "family": "mono", "styles": [
                {"name": "code", "fontSize": fs["body"], "lineHeight": lh["body"], "fontWeight": 400, "sample": SAMPLES["code"], "usage": STYLE_USAGE["code"]}]},
        ],
    }
    space_use = {"1": "Icon-to-label gap, tag padding.", "2": "Inside controls, between buttons, cell padding (vertical).", "3": "Cell padding (horizontal), form stack gap.",
                 "4": "Card padding, between header and content, phone gutter.", "5": "Between field groups.", "6": "Dialog padding, between sections.",
                 "8": "Between major sections, dashboard gutters.", "10": "Empty-state padding.", "12": "Sign-in card padding.", "16": "Page bottom padding."}
    spacing = {"note": "4 px base; no 7, 9, 11, 13, 15.", "tokens": [{"name": f"space-{k}", "value": v, "usage": space_use.get(k, "")} for k, v in scale["space"].items()]}
    radius_use = {"sm": "Tags, checkboxes, tooltips, the tree node.", "md": "Small inner shapes (a tooltip, a chart bar).", "lg": "Menus and popovers.",
                  "nav": "Side navigation items and their icon tiles.", "control": "Inputs, selects, the search field.", "button": "Buttons.",
                  "card": "Cards, KPI tiles, the page header, the tables' wrapper.", "dialog": "Dialogs.", "hero": "The home page's hero.",
                  "ws": "The navy workspace's cards and tables (ADR-0024, 1i).", "ws-control": "The navy workspace's inputs and buttons (ADR-0024, 1i).",
                  "rail-brand": "The rail's brand tile (ADR-0028).", "full": "Pills, switches, avatars."}
    radius = {"note": "V136's roles (ADR-0020): soft corners, 10 on controls, 18 on cards, 20 on dialogs, 30 on the hero.", "tokens": [{"name": f"radius-{k}", "value": v, "usage": radius_use[k]} for k, v in scale["radius"].items()]}
    shadow_use = {"sm": "Table surface.", "md": "Drawers.", "lg": "Menus and popovers.", "xl": "Heavy overlays.",
                  "card": "Cards, KPI tiles and the page header at rest (V136's soft shadow).", "button": "The primary button.",
                  "hero": "The home page's hero.", "dialog": "Dialogs.",
                  "ws-dialog": "A dialog opened from the navy workspace (ADR-0024, 1i)."}
    shadow = {"note": "V136's cards carry a soft shadow at rest (ADR-0020); tables keep a hairline.", "tokens": [{"name": f"shadow-{k}", "value": v, "usage": shadow_use[k]} for k, v in scale["shadow"].items()]}
    icon_use = {"sm": "Inside tags and compact controls.", "md": "Table cells, menu items, field prefixes, checkboxes.", "lg": "Default: buttons, sidenav, page header.", "xl": "Error states.", "2xl": "Empty states."}
    icon = {"note": "Material Symbols Outlined, weight 400; set font-size, width and height together.", "tokens": [{"name": f"icon-{k}", "value": v, "usage": icon_use[k]} for k, v in scale["icon-size"].items()]}
    d = scale["density"]
    density = {"note": "Forms are comfortable, tables compact, both on one screen; a feature never writes a height.", "tokens": [
        {"name": "control-height", "value": d["comfortable"]["control-height"], "usage": "Buttons, inputs, selects, sidenav items."},
        {"name": "control-height-compact", "value": d["compact"]["control-height"], "usage": "Controls inside a filters bar, a table cell or a toolbar."},
        {"name": "row-height", "value": d["compact"]["table-row"], "usage": "Table rows and menu items."},
        {"name": "row-height-comfortable", "value": d["comfortable"]["table-row"], "usage": "Two-line list items, touch-first screens."},
    ]}
    layout = {"tokens": [
        {"name": "sidenav-width", "value": scale["layout"]["sidenav-width"], "usage": "Expanded side navigation."},
        {"name": "sidenav-collapsed", "value": scale["layout"]["sidenav-collapsed"], "usage": "Collapsed side navigation (icons only)."},
        {"name": "content-padding", "value": scale["layout"]["content-padding"], "usage": "The shell's content gutter (space-4 on phones)."},
        {"name": "nav-panel-width", "value": scale["layout"]["nav-panel-width"], "usage": "The side panel beside the rail (ADR-0028)."},
        {"name": "nav-panel-entry-height", "value": scale["layout"]["nav-panel-entry-height"], "usage": "One entry of the side panel (ADR-0028)."},
        {"name": "nav-panel-head-height", "value": scale["layout"]["nav-panel-head-height"], "usage": "The side panel's header band (ADR-0028)."},
        {"name": "rail-brand-height", "value": scale["layout"]["rail-brand-height"], "usage": "The rail's brand tile (ADR-0028)."},
        {"name": "ws-control-height", "value": scale["layout"]["ws-control-height"], "usage": "The navy workspace's inputs and buttons (ADR-0024, 1i)."},
        {"name": "focus-ring-width", "value": scale["focus"]["ring-width"], "usage": "The one focus indicator, with focus-ring / focus-ring-on-dark."},
        {"name": "focus-ring-offset", "value": scale["focus"]["ring-offset"], "usage": "Outside controls; negative inside rows and cards."},
    ]}
    zindex = {"note": "Material/CDK overlays manage their own stacking.", "tokens": [{"name": f"z-{k}", "value": str(v), "usage": ""} for k, v in scale["z-index"].items()]}
    for t in zindex["tokens"]:
        t["usage"] = {"z-base": "Content.", "z-sticky": "Sticky table headers, action bars.", "z-header": "Topbar.", "z-nav-panel": "The side panel beside the rail (ADR-0028).", "z-drawer": "Drawers.",
                      "z-dropdown": "Menus, comboboxes.", "z-overlay": "Dialog backdrop.", "z-toast": "Toasts."}[t["name"]]
    return {"name": "BBA CORE", "version": 1, "color": colour, "type": type_, "spacing": spacing, "radius": radius,
            "shadow": shadow, "icon": icon, "density": density, "layout": layout, "zIndex": zindex}


def esc(name):
    return name.replace(".", "\\.")


def build_tokens_css(art):
    """tokens.css as the page compiles it (format.md, "tokens.css as compiled")."""
    themes = [t["id"] for t in art["color"]["themes"]]
    first = themes[0]
    out = ["/* BBA CORE — generated from tokens.json */", f':root, [data-theme="{first}"] {{']
    for t in art["color"]["tokens"]:
        out.append(f"  --{esc(t['name'])}: {t['value'][first]};")
    for t in art["shadow"]["tokens"]:
        out.append(f"  --{esc(t['name'])}: {t['value']};")
    out.append("}")
    for theme in themes[1:]:
        out.append(f'[data-theme="{theme}"] {{')
        for t in art["color"]["tokens"]:
            out.append(f"  --{esc(t['name'])}: {t['value'].get(theme, t['value'][first])};")
        out.append("  color-scheme: dark;")
        out.append("}")
    out.append(":root {")
    for fam in ("spacing", "radius", "icon", "density", "layout", "zIndex"):
        for t in art[fam]["tokens"]:
            out.append(f"  --{esc(t['name'])}: {t['value']};")
    for key, stack in art["type"]["families"].items():
        out.append(f"  --font-{key}: {stack};")
    out.append("}")
    for group in art["type"]["groups"]:
        for st in group["styles"]:
            fam = st.get("family", group["family"])
            decl = [f"font-family: var(--font-{fam})", f"font-size: {st['fontSize']}", f"line-height: {st['lineHeight']}", f"font-weight: {st['fontWeight']}"]
            if st.get("letterSpacing"):
                decl.append(f"letter-spacing: {st['letterSpacing']}")
            out.append(f".{esc(st['name'])} {{ " + "; ".join(decl) + "; }")
    return "\n".join(out) + "\n"


def demote(md):
    """Drop the file's H1 and push every other heading one level down."""
    out = []
    for line in md.splitlines():
        if line.startswith("# "):
            continue
        if line.startswith("#"):
            line = "#" + line
        out.append(line)
    return "\n".join(out).strip() + "\n"


def motion_table(tokens):
    s = tokens["scale"]
    rows = ["## Motion, breakpoints and layout (values not held by the token families of this page)", "",
            "| Token | Value | Use |", "|---|---|---|"]
    for k, v in s["motion"].items():
        rows.append(f"| `motion-{k}` | `{v}` | " + {"fast": "Hover and colour.", "base": "Most UI.", "slow": "Panels and drawers.", "easing": "The one easing."}[k] + " |")
    for k, v in s["breakpoint"].items():
        rows.append(f"| `breakpoint-{k}` | `{v}` | SCSS mixin and CDK BreakpointObserver; never a literal width. |")
    rows.append("| `font-weight` | " + ", ".join(f"{k} {v}" for k, v in s["font-weight"].items()) + " | 600 for emphasis, 700 for titles and figures. |")
    return "\n".join(rows) + "\n"


def contrast_table(tokens):
    rows = check_pairs_rows(tokens)
    out = ["## Contrast proofs (generated by scripts/contrast-check.py)", "",
           "Every pair the system relies on, in both themes. A pair below its minimum fails the build.", "",
           "| Foreground | Background | Min | Claro | Oscuro | Note |", "|---|---|---|---|---|---|"]
    for fg, bg, mn, cells, note in rows:
        out.append(f"| `{fg}` | `{bg}` | {mn} | " + " | ".join(cells) + f" | {note} |")
    return "\n".join(out) + "\n"


def build_readme(tokens, foundations, patterns):
    parts = [read(os.path.join(ART, "preamble.md")).strip() + "\n",
             "## Foundations\n", demote(foundations), motion_table(tokens), contrast_table(tokens),
             "## Patterns\n", demote(patterns),
             read(os.path.join(ART, "open-questions.md")).strip() + "\n"]
    text = "\n".join(parts)
    # the artifact page has no file links into the repository
    text = text.replace("[`tokens.json`](tokens.json)", "`tokens.json`")
    return text


def catalogue_rows(components_md):
    rows = {}
    header = []
    for line in components_md.splitlines():
        if not line.strip():
            header = []
        if line.startswith("| Component"):
            header = [c.strip() for c in line.strip("|").split("|")]
            continue
        if line.startswith("|---") or not line.startswith("| "):
            continue
        if not line.startswith("|"):
            header = []
        cells = [c.strip() for c in line.strip("|").split("|")]
        if header and header[0] == "Component" and len(cells) == len(header):
            rows[cells[0]] = dict(zip(header, cells))
    return rows


def component_readme(comp, row):
    notes = row.get("Notes", "")
    first = re.split(r"(?<=[.!?])\s", notes, maxsplit=1)[0] if notes else f"{comp}."
    rest = notes[len(first):].strip()
    first = first[0].upper() + first[1:]
    if not first.endswith((".", "!", "?")):
        first += "."
    out = [f"# {comp}", "", first, ""]
    if rest:
        out += [rest, ""]
    for key in ("Variants and sizes", "Variants"):
        if row.get(key):
            out += [f"**Variants:** {row[key]}", ""]
    if row.get("Wraps"):
        out += [f"**Wraps:** {row['Wraps']}", ""]
    if row.get("Replaces"):
        out += [f"**Replaces in the prototype:** {row['Replaces']}", ""]
    tags = re.findall(r"`(bba-[a-z-]+)`", row["Component"])
    what = f"Angular component `{tags[0]}`" if tags else "This piece"
    out += [f"{what} is not built yet: this card is the contract its first implementation meets. The preview is static markup styled by `components/bundle.css`.", ""]
    return "\n".join(out)


def page_readme(comp, patterns, section):
    m = re.search(r"^## " + re.escape(section) + r"\n(.*?)(?=^## |\Z)", patterns, re.S | re.M)
    body = m.group(1).strip() if m else "See the brand book."
    body = re.sub(r"```.*?```", "", body, flags=re.S).strip()
    first = re.split(r"(?<=[.!?])\s", re.sub(r"^[-\s]+", "", body.splitlines()[0]), maxsplit=1)[0]
    return "\n".join([f"# {comp}", "", f"A showcase page: how the catalogue composes into the «{section}» pattern of the brand book. {first}", "",
                       body, "", "Static markup styled by `components/bundle.css`; the screen is not built yet.", ""])


def build_index(by):
    path = os.path.join(PROJECT, "design-system.json")
    now = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    if os.path.exists(path):
        index = json.loads(read(path))
    else:
        index = {"v": 3, "layout": "files", "createdOnFiles": {"v": 1, "at": now}, "title": "BBA CORE", "namespace": "BBA",
                 "libraries": [], "sections": {}, "groups": [], "assetGroups": {}, "blobs": {}, "docs": {"readme": "project/README.md", "sections": []}}
    index["title"] = "BBA CORE"
    index["lastChange"] = {"by": by, "at": now, "via": "Claude Code · export-design-system.py", "note": "regenerated from .claude/skills/design-system/references"}
    return index


def main(argv):
    by = "Mauricio Flores"
    if "--by" in argv:
        by = argv[argv.index("--by") + 1]
    tokens = json.loads(read(os.path.join(REFS, "tokens.json")))
    foundations = read(os.path.join(REFS, "foundations.md"))
    patterns = read(os.path.join(REFS, "patterns.md"))
    components = read(os.path.join(REFS, "components.md"))

    art_tokens = build_tokens(tokens, foundations)
    names = [t["name"] for fam in ("color", "spacing", "radius", "shadow", "icon", "density", "layout", "zIndex") for t in art_tokens[fam]["tokens"]]
    dupes = sorted({n for n in names if names.count(n) > 1})
    if dupes:
        print("FAIL: duplicate token names across families:", dupes)
        return 1
    write(os.path.join(PROJECT, "tokens.json"), json.dumps(art_tokens, ensure_ascii=False, indent=2) + "\n")
    write(os.path.join(PROJECT, "tokens.css"), build_tokens_css(art_tokens))
    write(os.path.join(PROJECT, "README.md"), build_readme(tokens, foundations, patterns))

    rows = catalogue_rows(components)
    written = []
    for comp, key in PREVIEWED.items():
        folder = os.path.join(PROJECT, "components", comp)
        if not os.path.exists(os.path.join(folder, "preview.html")):
            print(f"skip {comp}: no preview.html")
            continue
        if key not in rows:
            print(f"FAIL: {key} not found in components.md")
            return 1
        write(os.path.join(folder, "README.md"), component_readme(comp, rows[key]))
        written.append(comp)
    for comp, section in PAGES.items():
        folder = os.path.join(PROJECT, "components", comp)
        if os.path.exists(os.path.join(folder, "preview.html")):
            write(os.path.join(folder, "README.md"), page_readme(comp, patterns, section))
            written.append(comp)
    index = build_index(by)
    write(os.path.join(PROJECT, "design-system.json"), json.dumps(index, ensure_ascii=False, indent=2) + "\n")
    print(f"tokens: {len(names)} tokens in 8 families, {len(art_tokens['type']['groups'][0]['styles'])} text styles; components: {', '.join(written) or 'none'}; index updated")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
