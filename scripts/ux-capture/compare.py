#!/usr/bin/env python3
"""Compares two capture runs: per page and per dialog, the measurements that changed.

    python3 -I scripts/ux-capture/compare.py OLD NEW [--only CATEGORY[,CATEGORY]] [--json] [--limit N]

OLD and NEW are folders holding metrics.jsonl and, when there is one, metrics-gap.jsonl (the baseline folder
baseline/2026-12-21 and a run's output folder out/), or a single .jsonl file.
Categories: actions (dialog action gaps, wrap, edge, buttons), lead, back (back button and its label), hints (hints and
fields with a hint), info (info tips), overflow (horizontal overflow at 1280 and 768, offenders, inner scrollers), raw (raw
translation keys), errors (console, page and HTTP errors), header (h1, header frame, breadcrumbs), size (dialog size class).
A record is matched by its kind, entry, user, tag (pages) or context, opener and title (dialogs); a record present on one
side only is listed as added or removed. Exit code 0 always: this reports, it does not gate.
"""
import collections, json, pathlib, sys

PAGE_FIELDS = {  # metrics field -> category
    'h1': 'header', 'pageHeader': 'header', 'framed': 'header', 'breadcrumbs': 'header',
    'lead': 'lead',
    'backButton': 'back', 'backLabels': 'back',
    'hints': 'hints', 'fieldsWithHint': 'hints',
    'infoIcons': 'info',
    'overflowX': 'overflow', 'overflowOffenders': 'overflow', 'innerScrollers': 'overflow',
    'rawKeys': 'raw',
}
DIALOG_FIELDS = {
    'title': 'header', 'sizeClass': 'size', 'paneWidth': 'size',
    'gaps': 'actions', 'minGap': 'actions', 'wraps': 'actions', 'lastToEdge': 'actions', 'actionsFound': 'actions',
    'hints': 'hints', 'fieldsWithHint': 'hints', 'contentScrolls': 'overflow',
}


def load(path):
    p = pathlib.Path(path)
    files = [p] if p.is_file() else [p / n for n in ('metrics.jsonl', 'metrics-gap.jsonl') if (p / n).exists()]
    if not files:
        sys.exit(f'compare: no metrics.jsonl in {p}')
    recs = {}
    seen = collections.Counter()
    for f in files:
        gap = 'gap' in f.name
        for line in f.read_text(encoding='utf-8').splitlines():
            if not line.strip():
                continue
            r = json.loads(line)
            k = key(r, gap)
            if k is None:
                continue
            seen[k] += 1
            recs[k + (f'#{seen[k]}' if seen[k] > 1 else '')] = r
    return recs


def key(r, gap):
    kind = r.get('kind')
    src = 'gap' if gap else 'main'
    if kind == 'page':
        return f"{src} page {r['entry']}@{r['user']} [{r.get('tag')}]"
    if kind == 'dialog':
        op = (r.get('opener') or {}).get('label') or ''
        return f"{src} dialog {r['entry']}@{r['user']} [{r.get('context')}: {op} | {r.get('title')}]"
    return None


def pick(m, fields, prefix):
    out = {}
    for f, cat in fields.items():
        if m and f in m:
            out[(prefix, f)] = (cat, m[f])
    if m and 'actions' in m:  # the action buttons: label and variant, in order
        out[(prefix, 'actions')] = ('actions', [f"{a.get('label')}:{a.get('variant')}" for a in m['actions']])
    if m and 'lastToEdge' in m and m['lastToEdge']:
        out[(prefix, 'lastToEdge')] = ('actions', m['lastToEdge'])
    return out


def measures(r):
    out = {}
    if r['kind'] == 'page':
        for pre, name in (('1280', 'metrics'), ('768', 'metrics768')):
            m = r.get(name) or {}
            out.update(pick(m, PAGE_FIELDS, pre))
        out[('768', 'overflow768')] = ('overflow', r.get('overflow768'))
        out[('-', 'errors')] = ('errors', [len(r.get('consoleErrors') or []), len(r.get('pageErrors') or []), len(r.get('httpErrors') or [])])
    else:
        for pre, name in (('1280', 'm1280'), ('768', 'm768')):
            out.update(pick(r.get(name) or {}, DIALOG_FIELDS, pre))
        out[('-', 'errors')] = ('errors', [len(r.get('consoleErrors') or []), len(r.get('httpErrors') or [])])
    return out


def diff(old, new, cats):
    changes, added, removed = [], [], []
    for k in sorted(set(old) | set(new)):
        if k not in new:
            removed.append(k); continue
        if k not in old:
            added.append(k); continue
        a, b = measures(old[k]), measures(new[k])
        rows = []
        for mk in sorted(set(a) | set(b)):
            ca, va = a.get(mk, (None, None))
            cb, vb = b.get(mk, (None, None))
            cat = ca or cb
            if va != vb and (not cats or cat in cats):
                rows.append({'at': mk[0], 'field': mk[1], 'category': cat, 'old': va, 'new': vb})
        if rows:
            changes.append({'record': k, 'changes': rows})
    return changes, added, removed


def main(argv):
    args, only, as_json, limit = [], set(), False, 0
    it = iter(argv)
    for a in it:
        if a == '--only': only = set(next(it).split(','))
        elif a == '--json': as_json = True
        elif a == '--limit': limit = int(next(it))
        else: args.append(a)
    if len(args) != 2:
        sys.exit(__doc__)
    old, new = load(args[0]), load(args[1])
    changes, added, removed = diff(old, new, only)
    if as_json:
        print(json.dumps({'changed': changes, 'added': added, 'removed': removed}, ensure_ascii=False, indent=1))
        return
    tally = collections.Counter(c['category'] for e in changes for c in e['changes'])
    print(f'compared {len(old)} records (old) with {len(new)} (new): {len(changes)} changed, {len(added)} added, {len(removed)} removed')
    if tally:
        print('changed measurements by category: ' + ', '.join(f'{k} {v}' for k, v in sorted(tally.items())))
    for e in (changes[:limit] if limit else changes):
        print(f"\n{e['record']}")
        for c in e['changes']:
            print(f"  {c['category']:<8} {c['at']:>4} {c['field']}: {c['old']!r} -> {c['new']!r}")
    if limit and len(changes) > limit:
        print(f'\n... {len(changes) - limit} more changed records (--limit)')
    for title, lst in (('added', added), ('removed', removed)):
        if lst:
            print(f'\n{title} ({len(lst)}):')
            for k in lst[:limit or None]:
                print('  ' + k)


if __name__ == '__main__':
    main(sys.argv[1:])
