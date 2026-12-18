"""Compare existing diagnostic trace entries on stdin. No device or network access.

For the Dec 13 paired trials only. Requires the same boot, retained data and
unchanged device clock. Only compare salted digest / virtual-user pairs.
No claim about account identity, shortcut ID, or the meaning of a different URI.
"""
import json
import re
import sys

HEADER = re.compile(r'^(\d+) p=(\d+) u=(\d+) ([\w.]+) (.*)$')
VIEW = re.compile(r'VIEW f=(34000000|26000000) cmp=(Handler|Main) uri=([0-9a-f]{12})(?: |$)')
# Known times in the saved filtered log. Trace uses elapsedRealtime.
def clock(s):
    h,m,sec,ms=map(int,re.split('[:.]',s))
    return ((h*60+m)*60+sec)*1000+ms

TRIALS = {
    'lookup_first': ('21:51:32.159','21:51:32.241'),
    'lookup_second': ('21:51:35.033','21:51:35.182'),
    'lookup_chat': ('22:12:22.082','22:12:22.171'),
    'lifecycle_chat': ('22:29:26.280','22:29:26.391'),
    'creator_chat': ('22:39:50.055','22:39:50.165')
}

def compare(lines):
    records=[]
    for line in lines:
        m=HEADER.match(line.strip())
        if m and m[4] in ('pin','click.dispatch','Main.newintent.in','lookup.newintent'):
            records.append((int(m[1]),*m.groups()[1:]))
    anchors=[r for r in records if r[3]=='lookup.newintent' and r[4].startswith('creator=container ')]
    if len(anchors)!=1:
        return {'status':'ambiguous_anchor' if anchors else 'missing_anchor'}
    anchor=anchors[0]
    def match(time, stage):
        offset=clock(time)-clock('22:39:50.166')
        # Accommodate slight clock drift. Adjacent tested clicks are 2874ms apart.
        hits=[r for r in records if r[3]==stage and abs(r[0]-anchor[0]-offset)<=350]
        if len(hits)!=1:return None
        r=hits[0]
        body=r[4]
        main=stage=='Main.newintent.in'
        if main:
            if body.count('incoming=')!=1:return None
            body=body.split('incoming=')[1]
        m=VIEW.match(body)
        if not m or m.groups()[:2]!=(('26000000','Main') if main else ('34000000','Handler')):
            return None
        return r[0],r[1],(r[2],m[3])
    def relation(a,b):
        if a is None or b is None:return 'unknown'
        if a[2][0]!=b[2][0]:return 'different_virtual_user'
        return 'same' if a[2]==b[2] else 'different_digest'
    pin=match('21:51:10.524','pin')
    pairs={}
    for k,(td,tm) in TRIALS.items():
        dispatch,main=match(td,'click.dispatch'),match(tm,'Main.newintent.in')
        if not dispatch or not main or abs((main[0]-dispatch[0])-(clock(tm)-clock(td)))>30:
            dispatch=main=None
        pairs[k]=(dispatch,main)
    current=pairs['creator_chat'][1]
    if not current or not 0<=anchor[0]-current[0]<=15 or anchor[1:3]!=(current[1],current[2][0]):
        return {'status':'unconfirmed_creator_callback'}
    checks={k:{'dispatch_to_main':relation(d,m),'main_to_creator_trial':relation(m,current)}
            for k,(d,m) in pairs.items()}
    trusted=all(checks[k]['dispatch_to_main']=='same' and relation(pin,pairs[k][1])=='same'
                for k in ('lookup_first','lookup_second'))
    return {'status':'anchored','trials':checks,'pin_verified_by_both_early_trials':trusted,
            'pin_to_creator_trial':relation(pin,current) if trusted else 'unknown'}

if __name__=='__main__':
    print(json.dumps(compare(s.decode('utf8','replace') for s in sys.stdin.buffer)))
