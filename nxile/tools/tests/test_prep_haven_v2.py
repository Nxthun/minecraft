"""prep_haven.py must empty containers and blank signs in Sponge v2 files too (block entity fields at top level).
Run: python -I tools/tests/test_prep_haven_v2.py [path to prep_haven.py]"""
import gzip, importlib.util, io, subprocess, sys, tempfile
from pathlib import Path
src = Path(sys.argv[1] if len(sys.argv) > 1 else Path(__file__).parents[1] / 'prep_haven.py')
spec = importlib.util.spec_from_file_location('ph', src); ph = importlib.util.module_from_spec(spec); spec.loader.exec_module(ph)
S, I, B, C, L, IA = ph.STR, ph.INT, ph.BARR, ph.COMP, ph.LIST, ph.IARR
st = lambda v: (S, ('S', v))
pal = {'minecraft:air': (I, ('i', 0)), 'minecraft:chest': (I, ('i', 1)), 'minecraft:oak_sign': (I, ('i', 2)), 'minecraft:stone': (I, ('i', 3))}
data = bytes([3, 1, 2, 0])   # 4x1x1: stone, chest, sign, air
chest = ('C', {'Pos': (IA, ('I', [1, 0, 0])), 'Id': st('minecraft:chest'),
               'Items': (L, ('L', C, [('C', {'id': st('minecraft:diamond'), 'Count': (ph.BYTE, ('b', 64)), 'Slot': (ph.BYTE, ('b', 0))})]))})
sign = ('C', {'Pos': (IA, ('I', [2, 0, 0])), 'Id': st('minecraft:sign'), 'Text1': st('{"text":"Prix: 5 euros"}'), 'Text2': st('""')})
doc = {'Version': (I, ('i', 2)), 'DataVersion': (I, ('i', 2586)), 'Width': (ph.SHORT, ('s', 4)), 'Height': (ph.SHORT, ('s', 1)),
       'Length': (ph.SHORT, ('s', 1)), 'PaletteMax': (I, ('i', 4)), 'Palette': (C, ('C', pal)), 'BlockData': (B, ('B', data)),
       'BlockEntities': (L, ('L', C, [chest, sign]))}
tmp = Path(tempfile.mkdtemp())
buf = io.BytesIO(); buf.write(bytes([C])); ph.write_tag(buf, S, ('S', 'Schematic')); ph.write_tag(buf, C, ('C', doc))
(tmp / 'in.schem').write_bytes(gzip.compress(buf.getvalue()))
subprocess.run([sys.executable, '-I', str(src), str(tmp / 'in.schem'), str(tmp / 'out.schem'), str(tmp / 'm.png')], check=True, capture_output=True)
f = io.BytesIO(gzip.decompress((tmp / 'out.schem').read_bytes())); t = f.read(1)[0]; ph.read_tag(f, S); root = ph.read_tag(f, t)
bes = ph.g(ph.C(ph.g(ph.C(ph.g(root, 'Schematic')), 'Blocks')), 'BlockEntities')[2]
bad = []
for be in bes:
    d = be[1]
    if 'Data' not in d: bad.append(f'{ph.g(be, "Id")}: no Data compound (not v3)')
    flat = repr(d)
    if 'diamond' in flat: bad.append('chest still holds items')
    if 'Prix' in flat: bad.append('sign text kept')
print('FAIL: ' + '; '.join(bad) if bad else f'PASS ({len(bes)} block entities cleaned)')
sys.exit(1 if bad else 0)
