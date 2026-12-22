"""Merges the work files of a capture run into metrics.jsonl (every page, dialog, opener and shell record) and coverage.json
(which manifest routes were reached, and why not), then sanitizes both (sanitize.py).

    python3 -I scripts/ux-capture/merge.py [out-dir]       out-dir: $UX_OUT or scripts/ux-capture/out
                                                           (holds manifest.json from build-manifest.py and work/ from capture.cjs)
"""
import json, glob, re, os, sys, subprocess, pathlib, collections
HERE = pathlib.Path(__file__).resolve().parent
UX = sys.argv[1] if len(sys.argv) > 1 else os.environ.get('UX_OUT', str(HERE / 'out'))
os.chdir(UX)
man = json.load(open('manifest.json'))
plan = {p['id']: p for p in json.load(open(HERE / 'plans' / 'plan.json'))}
direct = {p['id']: p for p in json.load(open(HERE / 'plans' / 'plan-direct.json'))}
def rx(url):
    return re.compile('^' + re.sub(r':[^/]+', '[^/]+', re.escape(url).replace('\\:', ':')).replace('\\/', '/') + '/?$')
routes = man['routes']
for r in routes:
    r['_rx'] = rx(r['url'])
def match(path):
    st = [r for r in routes if r['url'] == path]
    if st: return st[0]
    ps = [r for r in routes if r['parametrised'] and r['_rx'].match(path)]
    ps.sort(key=lambda r: -len(r['url']))
    return ps[0] if ps else None

records = []   # all
works = []
for f in sorted(glob.glob('work/*.json')):
    d = json.load(open(f))
    if os.path.basename(f) == 'shell.json':
        for r in d: r['source'] = 'shell'; records.append(r)
        continue
    d['_file'] = f
    works.append(d)
    for r in d['records']:
        r['phase'] = d['phase']; r['workfile'] = os.path.basename(f)
        records.append(r)

pages = [r for r in records if r['kind'] == 'page']
dialogs = [r for r in records if r['kind'] == 'dialog']
openers = [r for r in records if r['kind'] == 'opener']

with open('metrics.jsonl', 'w') as out:
    for r in records:
        out.write(json.dumps(r, ensure_ascii=False) + '\n')

# route coverage
cap = collections.defaultdict(list)
unmatched = collections.defaultdict(list)
for p in pages:
    m = match(p['path'])
    entry = {'entry': p['entry'], 'user': p['user'], 'tag': p['tag'], 'path': p['path'], 'shots': p['shots'], 'workfile': p['workfile']}
    if m: cap[m['url']].append(entry)
    else: unmatched[p['path']].append(entry['entry'])
# direct captures whose final path differs from the target (redirect / denied)
cov_routes = []
menu_hrefs = {p['href'].split('?')[0] for p in plan.values()}
err_entries = {w['entry']: w.get('error') for w in works if w.get('error')}
detail_reason = {}
for w in works:
    if w['phase'] == 'B' and 'row' in w and not w['row'].get('found'):
        detail_reason[w['entry']] = w['row'].get('reason')
for r in routes:
    u = r['url']
    c = cap.get(u, [])
    item = {'url': u, 'area': r['area'], 'component': r['component'], 'permissions': r['permissions'], 'parametrised': r['parametrised']}
    if c:
        item['status'] = 'captured'; item['captured'] = c
    else:
        item['status'] = 'not reached'
        if r['parametrised']:
            parent = u.split('/:')[0]
            ent = [p for p in plan.values() if p['href'].split('?')[0] == parent]
            why = detail_reason.get(ent[0]['id']) if ent else None
            if re.search(r'/(editar|documento|boletas|registrar)', u) or u.count('/:') > 1:
                item['reason'] = 'parametrised sub-route: no opener or row led to it'
            elif ent and why:
                item['reason'] = 'parametrised: list %s has %s' % (ent[0]['id'], why)
            elif ent:
                item['reason'] = 'parametrised: list %s opened another detail path (see captured pages)' % ent[0]['id']
            else:
                item['reason'] = 'parametrised: parent list is not a menu entry; no link reached it'
        elif u in menu_hrefs:
            item['reason'] = 'menu entry captured under another path (redirect)'
        else:
            direct_id = 'direct' + u.replace('/', '-')
            dw = [w for w in works if w['entry'] == direct_id and w['phase'] == 'A']
            if dw and dw[0].get('error'): item['reason'] = 'direct URL error: ' + dw[0]['error']
            elif dw:
                rp = [x['path'] for x in dw[0]['records'] if x['kind'] == 'page']
                item['reason'] = 'no menu entry; direct URL redirected to ' + (rp[0] if rp else '?')
            else: item['reason'] = 'no menu entry' + (' (permission-gated: ' + ','.join(r['permissions']) + ')' if r['permissions'] else '')
    cov_routes.append(item)

dlg_seen = []
for d in dialogs:
    m = d.get('m1280') or {}
    dlg_seen.append({'title': d.get('title'), 'entry': d['entry'], 'user': d['user'], 'context': d.get('context'), 'opener': (d.get('opener') or {}).get('label'), 'size': m.get('sizeClass'), 'path': d.get('path'), 'shots': d.get('shots')})
menu_gaps = sorted({p['href'] for p in plan.values() if match(p['href'].split('?')[0]) is None})
openers_all = [{'entry': o['entry'], 'context': o['context'], 'opener': (o['opener'].get('label')), 'result': o['result'], 'blocked': o.get('blocked'), 'downloads': o.get('downloads'), 'title': o.get('title'), 'toUrl': o.get('toUrl'), 'error': o.get('error')} for o in openers if 'result' in o]
cov = {
  'counts': {
    'manifestRoutes': len(routes), 'captured': sum(1 for r in cov_routes if r['status'] == 'captured'),
    'notReached': sum(1 for r in cov_routes if r['status'] != 'captured'),
    'notReachedByReason': dict(collections.Counter(r['reason'].split(':')[0] if r['status'] != 'captured' else '' for r in cov_routes if r['status'] != 'captured')),
    'menuEntries': len(plan), 'menuEntriesCaptured': len({w['entry'] for w in works if w['phase'] == 'A' and w['entry'] in plan and not w.get('error') and not w['_file'].count('@')}),
    'pageRecords': len(pages), 'detailPages': sum(1 for p in pages if p['tag'] == 'detail'),
    'openerNavigatedPages': sum(1 for p in pages if p['tag'].startswith('open-')),
    'dialogs': len(dialogs), 'openersTried': len(openers_all),
    'entryErrors': err_entries,
  },
  'routes': cov_routes,
  'pagesOutsideManifest': dict(unmatched),
  'menuHrefsWithoutManifestRoute': menu_gaps,
  'dialogsSeen': dlg_seen,
  'openers': openers_all,
  'noDetailReason': detail_reason,
}
json.dump(cov, open('coverage.json', 'w'), indent=1, ensure_ascii=False)
print(json.dumps(cov['counts'], indent=1, ensure_ascii=False))

subprocess.run([sys.executable, '-I', str(HERE / 'sanitize.py'), 'metrics.jsonl', 'coverage.json'], check=True)
