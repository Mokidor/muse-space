from pathlib import Path
import runpy
m=runpy.run_path(str(Path(__file__).resolve().parents[1]/'tools/pin_history.py'))
scan,clock=m['compare'],m['clock']
def row(t,s,b,u=3):
    return f'{clock(t)} p=900 u={u} {s} {b}'
def main(t):
    return row(t,'Main.newintent.in','current=VIEW f=26000000 cmp=Main uri=bbbbbbbbbbbb ci=false incoming=VIEW f=26000000 cmp=Main uri=aaaaaaaaaaaa ci=true')
handler='VIEW f=34000000 cmp=Handler uri=aaaaaaaaaaaa'
rows=[row('21:51:10.524','pin',handler)]
for td,tm in m['TRIALS'].values():
    rows.extend([row(td,'click.dispatch',handler), main(tm)])
rows.append(row('22:39:50.166','lookup.newintent','creator=container ms=0'))
out=scan(reversed(rows))
assert out['pin_to_creator_trial']=='same' and 'aaaaaaaaaaaa' not in str(out) and '900' not in str(out)
assert scan(rows[1:])['pin_to_creator_trial']=='unknown'
assert scan(rows+[rows[0]])['pin_to_creator_trial']=='unknown'
assert scan(rows[:-1])['status']=='missing_anchor'
assert scan(rows+[rows[-1]])['status']=='ambiguous_anchor'
assert scan(rows[:-3]+[s.replace('aaaaaaaaaaaa','aaaaaaaaaaab') for s in rows[-3:]])['pin_to_creator_trial']=='different_digest'
assert scan(rows[:-3]+[s.replace('u=3','u=4') for s in rows[-3:]])['pin_to_creator_trial']=='different_virtual_user'
assert scan(rows[:-2]+[rows[-2].replace('p=900','p=100'),rows[-1]])['status']=='unconfirmed_creator_callback'
assert scan(rows[:-2]+[rows[-2].replace('incoming=','old='),rows[-1]])['status']=='unconfirmed_creator_callback'
print('PASS pin history: same, changed link/user, stale current, missing, duplicate, process match and redaction')
