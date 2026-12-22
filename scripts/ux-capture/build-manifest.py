"""Inventory for the UX audit: every route of every area (full URL, component, permission) and every dialog template.
Read-only over web/projects; writes manifest.json into the output folder.

    python3 -I scripts/ux-capture/build-manifest.py [web/projects] [out-dir]

Defaults: web/projects of this checkout; the output folder is $UX_OUT or scripts/ux-capture/out."""
import json, os, pathlib, re, sys

HERE = pathlib.Path(__file__).resolve().parent
ROOT = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else HERE.parent.parent / 'web' / 'projects'
OUTDIR = pathlib.Path(sys.argv[2] if len(sys.argv) > 2 else os.environ.get('UX_OUT', HERE / 'out'))
OUTDIR.mkdir(parents=True, exist_ok=True)
OUT = OUTDIR / 'manifest.json'

prefixes = {}
app_routes = (ROOT / 'web/src/app/app.routes.ts').read_text()
for m in re.finditer(r"path: '([^']+)',\s*\n?\s*loadChildren: withNamespace\('areas/(\w+)'.*?area\.(\w+)\)", app_routes, re.S):
    prefixes[m.group(3)] = (m.group(1), m.group(2))
prefixes['BOARD_ROUTES'] = ('tableros', 'reporting')

routes = []
for f in sorted(ROOT.glob('areas/*/src/*.routes.ts')):
    text = f.read_text()
    area = f.parts[-3]
    for const in re.finditer(r'export const (\w+): Routes = \[(.*?)\n?\];', text, re.S):
        prefix = prefixes.get(const.group(1), ('?', area))[0]
        for r in re.finditer(r"\{\s*path: '([^']*)'(.*?)\}(?=,?\s*(?://.*\n\s*)*[\{\]]|,?\s*$)", const.group(2), re.S):
            body = r.group(2)
            if 'redirectTo' in body:
                continue
            comp = re.search(r'component: (\w+)', body) or re.search(r'then\(\(?\w*\)? => \w+\.(\w+)\)', body)
            perm = re.findall(r"'([a-z_]+\.[a-z_.]+)'", body)
            routes.append({
                'area': area,
                'url': '/' + '/'.join(p for p in (prefix, r.group(1)) if p),
                'component': comp.group(1) if comp else None,
                'permissions': perm,
                'parametrised': ':' in r.group(1),
            })

dialogs = []
for f in sorted(list(ROOT.glob('areas/**/*.ts')) + list(ROOT.glob('areas/**/*.html')) + list(ROOT.glob('widgets/**/*.ts')) + list(ROOT.glob('widgets/**/*.html')) + list(ROOT.glob('ui/**/*.ts'))):
    if f.name.endswith('.spec.ts'):
        continue
    t = f.read_text()
    if 'mat-dialog-title' in t:
        cls = re.findall(r'export class (\w+)', t)
        area = f.parts[len(ROOT.parts) + 1] if f.parts[len(ROOT.parts)] == 'areas' else f.parts[len(ROOT.parts)]
        dialogs.append({'area': area, 'file': str(f.relative_to(ROOT)), 'classes': cls})

OUT.write_text(json.dumps({'routes': routes, 'dialogs': dialogs}, indent=1, ensure_ascii=False))
by_area = {}
for r in routes:
    by_area.setdefault(r['area'], [0, 0])[0] += 1
for d in dialogs:
    by_area.setdefault(d['area'], [0, 0])[1] += 1
print(len(routes), 'routes,', len(dialogs), 'dialog templates')
for a, (r, d) in sorted(by_area.items()):
    print(f'  {a}: {r} routes, {d} dialogs')
