"""Synthetic diagnostic logs. Do not use real identifiers."""
from pathlib import Path
import runpy

compare = runpy.run_path(str(Path(__file__).resolve().parents[1] / 'tools/compare_space_trace.py'))['compare']
a = 'a' * 12
b = 'b' * 12
ha = 'VIEW f=34000000 cmp=Handler uri=' + a
hb = ha.replace(a, b)
ma = 'VIEW f=26000000 cmp=Main uri=' + a
mb = ma.replace(a, b)
events = [
    (100, 'click.dispatch ' + ha),
    (150, 'Main.create.in saved=false current=' + ma + ' ci=true'),
    (30000, 'update ' + hb),
    (30003, 'pin ' + hb),
    (50000, 'click.parsed ' + hb),
    (50001, 'click.dispatch ' + hb),
    (50030, 'Handler.create.in saved=false current=' + hb + ' ci=false'),
    (50033, 'start.request ' + mb),
    (50034, 'start.resolved ' + mb),
    (50038, 'reuse ' + mb),
    (50040, 'Main.newintent.in root=true current=' + ma + ' ci=true incoming=' + mb + ' ci=true')
]
s = '\n'.join(f'{t} p=23 u=7 {detail}' for t, detail in events)
result = compare(s)
assert compare('9000000 p=1 u=7 click.dispatch '+hb+'\n'+s)==result
assert result['status']=='compared' and result['a_click_matches_a_main']
assert result['a_click_differs_from_b_pin'] and not result['b_mismatches_against_pin']
assert a not in str(result) and b not in str(result)
assert compare(s.replace('incoming='+mb, 'incoming='+ma))['b_mismatches_against_pin']==['b_main']
assert not compare(s.replace(b,a))['a_click_differs_from_b_pin']
assert compare(s.replace('u=7 pin', 'u=8 pin'))=={'status':'different_virtual_users'}
assert compare(s.replace('incoming='+mb,'incoming='+mb.replace(b,'-')))['stages']==['b_main']
assert compare(s.replace('u=7 update','u=7 other'))['stages']==['b_update']
assert compare(s+'\n30004 p=23 u=7 pin '+hb)['status']=='ambiguous_pin'
assert compare('')['status']=='missing_click'
print('PASS A/B, pin, incoming vs current, user isolation, missing and duplicate stages, redaction')
