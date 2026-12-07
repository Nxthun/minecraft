"""Reads the NXAUDIT lines that tools/recipe_audit.js (`/nxaudit`) writes to logs/kubejs/server.log, plus the
server's latest.log and config/nxile/shop.json, and prints recipe problems. Run on altair:
    python3 recipe_audit.py ~/nxile-test/server > audit.txt
"""
import collections, json, re, sys
from pathlib import Path

srv = Path(sys.argv[1])
recs = []
for line in (srv / 'logs/kubejs/server.log').read_text(errors='replace').splitlines():
    i = line.find('NXAUDIT ')
    if i >= 0:
        recs.append(json.loads(line[i + 8:]))
by_id = {r['id']: r for r in recs}          # the last dump wins
recs = list(by_id.values())
out = []
P = out.append

def sec(t, rows, limit=60):
    P(f'\n## {t}: {len(rows)}')
    for r in rows[:limit]:
        P('  ' + r)
    if len(rows) > limit:
        P(f'  ... {len(rows) - limit} more')

# 1. load-time problems in latest.log
log = (srv / 'logs/latest.log').read_text(errors='replace')
pat = re.compile(r'(Failed to parse|Skipping recipe|Parsing error loading recipe|Couldn.t parse|Unknown item|Error parsing recipe|Recipe .* threw)', re.I)
load = collections.Counter()
for l in log.splitlines():
    if 'recipe' in l.lower() and pat.search(l) and ('WARN' in l or 'ERROR' in l):
        m = re.search(r"recipe[s]? '?([a-z0-9_.-]+):", l) or re.search(r'id ([a-z0-9_.-]+):', l)
        kind = ('kubejs fell back to vanilla (still loads)' if 'Falling back to vanilla' in l else
                'unknown recipe type (skipped)' if 'unknown type' in l else
                'fabric-only condition (skipped)' if 'fabric:' in l else 'other')
        load[(kind, m.group(1) if m else '?')] += 1
sec('load-time warnings by kind and mod', [f'{n:4}  {k}  [{ns}]' for (k, ns), n in sorted(load.items(), key=lambda x: -x[1])])
other = [l.split('/]: ', 1)[-1][:200] for l in log.splitlines() if 'recipe' in l.lower() and pat.search(l)
         and 'Falling back' not in l and 'unknown type' not in l and 'fabric:' not in l and ('WARN' in l or 'ERROR' in l)]
sec('other recipe load errors (read these)', other, 40)

P(f'\nloaded recipes: {len(recs)}; by type (top): ' + ', '.join(f'{t} {n}' for t, n in collections.Counter(r.get("type") for r in recs).most_common(12)))

CRAFT = {'minecraft:crafting', 'minecraft:smelting', 'minecraft:blasting', 'minecraft:smoking',
         'minecraft:campfire_cooking', 'minecraft:stonecutting', 'minecraft:smithing'}

# 2. unreadable / empty outputs / impossible ingredients
sec('unreadable recipes', [f"{r['id']}: {r['err'][:120]}" for r in recs if 'err' in r])
sec('vanilla-type recipes with no output', sorted(f"{r['id']} ({r['type']})" for r in recs
    if r.get('type') in CRAFT and not r.get('special') and r.get('out') in ('', '?') and 'err' not in r))
dead = []
for r in recs:
    for j, g in enumerate(r.get('ing') or []):
        if g is not None and (g['k'] == 0 or g['i'] == ['minecraft:barrier']):   # an empty tag shows as a barrier
            dead.append(f"{r['id']} ({r.get('type')}) -> {r.get('out')}: ingredient {j + 1} matches no item (empty tag, old tag name or missing mod)")
            break
sec('UNCRAFTABLE: an ingredient matches no item', sorted(dead))

# 3. economy: coins, nxile items, waystone blocks, things the treasury buys
eco = sorted(f"{r['id']} -> {r['out']}" for r in recs if r.get('out', '').split(':')[0] in ('numismatics', 'nxile')
             and r['out'].split(':')[1] in ('spur', 'bevel', 'sprocket', 'cog', 'crown', 'sun') or r.get('out', '').startswith('nxile:'))
sec('recipes that make coins or nxile items', eco)
wsre = re.compile(r'^waystones:(([a-z_]+_)?waystone|[a-z_]+_sharestone|[a-z_]+_portstone|warp_plate)$')
sec('recipes that make placeable waystones (should be 0)', sorted(f"{r['id']} -> {r['out']}" for r in recs if wsre.match(r.get('out', ''))))

shop = json.loads((srv / 'config/nxile/shop.json').read_text())
price = {}
for e in shop['items']:
    it = e.get('item', '')
    if not it.startswith('#') and it not in price:     # first match wins
        price[it] = e.get('price', 0)
def ing_cost(r):
    """cheapest total sell price of the ingredients, None if any ingredient can be had for a 0-price item"""
    tot = 0
    for g in r.get('ing') or []:
        if g is None:
            continue
        ps = [price.get(i, 0) for i in g['i']]
        if not ps:
            return None
        tot += min(ps)
    return tot
arb = []
for r in recs:
    o = r.get('out', '')
    if price.get(o, 0) > 0:
        c = ing_cost(r)
        gain = price[o] * r.get('n', 1) - (c or 0)
        if gain > 0:
            arb.append((gain, f"{r['id']} ({r.get('type')}): makes {r.get('n', 1)}x {o} (sells {price[o]} each) from ingredients worth {c} -> +{gain} per craft"))
sec('CRAFT-AND-SELL: craftable items the treasury buys for more than their ingredients', [s for _, s in sorted(arb, reverse=True)], 0)
cap = {e.get('item'): e.get('cap', shop.get('daily_cap', 16)) for e in shop['items']}
made = collections.defaultdict(set)
for r in recs:
    if price.get(r.get('out', ''), 0) > 0:
        made[r['out']].add(r.get('type'))
rows = sorted(((price[o] * cap.get(o, 16), o, t) for o, t in made.items()), reverse=True)
sec('treasury-bought items that some recipe makes (price x daily cap = most coins a player gets from it a day)',
    [f"{d:6}  {o} (price {price[o]}, cap {cap.get(o, 16)}): {', '.join(sorted(t))}" for d, o, t in rows], 200)

# 4. crafting-table conflicts: same grid, different output
sig = collections.defaultdict(set)
for r in recs:
    if r.get('type') != 'minecraft:crafting' or r.get('special') or not r.get('out') or not r.get('ing'):
        continue
    cells = [(g['k'], tuple(sorted(g['i']))) if g else None for g in r['ing']]   # a wide tag counts as one cell value
    key = ('shaped', r.get('w'), r.get('h'), tuple(cells)) if r.get('w') else ('shapeless', tuple(sorted(c for c in cells if c)))
    sig[key].add((r['out'], r['id']))
conf = []
for k, v in sig.items():
    if len({o for o, _ in v}) > 1:
        conf.append(' | '.join(f'{i} -> {o}' for o, i in sorted(v)))
sec('CONFLICTS: same crafting grid, different results (only one ever shows)', sorted(conf))

# 5. single-ingredient loops that multiply items (A -> nB, B -> mA, n*m > 1 per input)
one = collections.defaultdict(list)
for r in recs:
    gs = [g for g in (r.get('ing') or []) if g]
    if r.get('out') and gs and len({tuple(g['i']) for g in gs}) == 1 and len(gs[0]['i']) == 1 and r.get('type') in CRAFT:
        one[gs[0]['i'][0]].append((r['out'], r.get('n', 1) / len(gs), r['id']))
loops = []
for a, outs in one.items():
    for b, k1, id1 in outs:
        for c, k2, id2 in one.get(b, []):
            if c == a and k1 * k2 > 1.0001:
                loops.append(f'{a} -> {b} -> {a}: x{k1 * k2:g} per loop ({id1}, {id2})')
sec('DUPE LOOPS', sorted(set(loops)))

print('\n'.join(out))
