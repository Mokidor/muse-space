"""Local-only screen of already saved 2026-12-13 threadtime logs on stdin.
No ADB, network, raw output, or phone changes. A match is a candidate, not a decision.
Use one capture per trial or a single file with both. Missing data remains unknown.
"""
import collections
import json
import re
import sys

LINE = re.compile(r'^\s*(?:2026-)?12-13\s+22:(\d\d):(\d\d)\.(\d{3})\d*\s+'
                  r'(\d+)\s+(\d+)\s+[VDIWEF]\s+([^:]{1,128}):\s?(.*)$')
BASE = {'stock': 13*60000+54883, 'creator1': 39*60000+50166}
SOURCE = re.compile(r'creator|calling.?package|caller|trusted.?app|signature|referrer|_ci_|pending.?intent|source.?check|source.?verification', re.I)
ROUTE = re.compile(r'deep.?link|processintent|route[r_ ]|intent.?handler|hatchspaces|spaces?.?(?:link|modal|nav)', re.I)
DENY = re.compile(r'reject|deni(?:ed|al)|forbidden|disallow|not.?allowed|untrusted|invalid|mismatch|'
                  r'not.?trusted|unauthori[sz]ed|failed.?to.?verify|verification.?failed|signature.?fail|securityexception|'
                  r'blocked|not.?(?:permitted|verified|accepted|approved|valid)|(?:trusted|verified|allowed|accepted|valid|approved|passed)\s*[:=]\s*false',re.I)
# Positive, skipped and scheduled operations can be missed by a denial-only search.
# These are candidate terms, never an assertion about a decision or task identity.
POSITIVE = re.compile(r'\b(?:verified|trusted|allowed|accepted|valid|passed|approved)\b'
                      r'|(?:trusted|verified|allowed|accepted|valid)\s*[:=]\s*true',re.I)
SKIP = re.compile(r'\b(?:ignor(?:e|ed|ing)|skip(?:ped|ping)?|drop(?:ped|ping)?|discard(?:ed|ing)?|'
                  r'dedup\w*|duplicate|already[ _-]?(?:handled|consumed)|cancel(?:led|ed)?|superseded)\b', re.I)
SUBMIT = re.compile(r'\b(?:enqueue[d]?|dispatch(?:ed)?|submit(?:ted)?|commit(?:ted)?|'
                    r'navigate(?:d)?|push(?:ed)?|schedule[d]?)\b', re.I)
RESOLUTION = re.compile(r'unresolved|malformed|not.?found|no.?match|unsupported|unhandled|parse.?fail|cannot.?resolve',re.I)
SESSION = re.compile(r'(?:account|session|login).{0,32}(?:missing|expired|required|failed|invalid)|logged.?out',re.I)
TRANSPORT = re.compile(r'unknownhost|timed.?out|network.?error|http\s+[45]\d\d|offline',re.I)
COMMIT = re.compile(r'(?:navigate|open|push|commit).{0,25}(?:spacesmodal|hatchspace|spacescreen)',re.I)
EXCLUDE = re.compile(r'StartupMetricTracker|HomeScreenShortcutNudge|ViewRootImpl|ActivityTaskManager|WindowManager|SurfaceFlinger', re.I)
# Keep service signature warnings visible, separate from caller trust checks.
GMS_SIGNATURE = re.compile(r'\bGooglePlayServicesUtil\b.*?\bGoogle Play services signature (?:is )?invalid\b',re.I)
def classify(text):
    if EXCLUDE.search(text):
        return []
    hits=[]
    if GMS_SIGNATURE.search(text):
        hits.append('google_services_signature_warning')
        # Keep a distinct rejection on the same line if one is actually present.
        text=re.sub(r'\bGoogle Play services signature (?:is )?invalid\b','',text,flags=re.I)
    source=SOURCE.search(text)
    if source and DENY.search(text):
        hits.append('source_and_denial_same_line')
    route=ROUTE.search(text)
    if source and POSITIVE.search(text) and not DENY.search(text):
        hits.append('source_positive_terms')
    if (source or route) and SKIP.search(text):
        hits.append('source_or_route_skip_terms')
    if route and SUBMIT.search(text):
        hits.append('route_submit_terms')
    if route:
        for pat,name in [(DENY,'route_and_denial'), (RESOLUTION,'resolution_problem'),
                         (SESSION,'account_problem'), (TRANSPORT,'transport_problem')]:
            if pat.search(text):
                hits.append(name)
    if COMMIT.search(text):
        hits.append('space_action_terms')
    if ('navigation' in text.lower() and
        re.search(r'HatchConversationScreen.*HatchSpacesModalScreen',text)):
        hits.append('chat_to_space')
    return hits

def summarize(lines):
    capture={k:[] for k in BASE}
    bounds={k:[False,False] for k in BASE}
    for line in lines:
        m=LINE.match(line)
        if not m:continue
        minute,second,fraction,pid,tid,tag,message=m.groups()
        stamp=int(minute)*60000+int(second)*1000+int(fraction)
        tag=tag.strip()
        for name,base in BASE.items():
            dt=stamp-base
            if abs(dt)>15000:continue
            if dt<=-200:bounds[name][0]=True
            if dt>=3000:bounds[name][1]=True
            if not -200<=dt<=3000:continue
            text=tag+' '+re.sub(r'(?i)\b[a-z][a-z0-9+.-]*://\S+', '',message)
            kind='line'
            if tag=='SpaceTrace':
                if not re.match(r'^\d+ p='+pid+r' u=\d+ ',message): continue
                if name=='creator1' and abs(dt)<=2 and ' lookup.newintent creator=container ' in message:
                    kind='anchor'
                elif name=='creator1' and abs(dt)<=2 and ' lookup.newintent sender callback=newintent getter=package ' in message:
                    kind='getter'
                elif name=='creator1' and -3<=dt<=6 and ' Main.newintent.out ' in message:
                    kind='out'
                else:continue
            elif name=='stock' and abs(dt)<=2 and 'AuraDeeplinkHandlerActivity' in text and re.search(r'forwarding.*deep.?link',text,re.I):
                kind='anchor'
            hits=classify(text) if kind=='line' else []
            capture[name].append((dt,pid,tid,kind,hits))
    out={}
    for name,rows in capture.items():
        anchors=[(idx,pid,tid) for idx,(_,pid,tid,k,_) in enumerate(rows) if k=='anchor']
        if len(anchors)!=1:
            out[name]={'status':'missing_anchor' if not anchors else 'ambiguous_anchor'}
            continue
        idx,owner,thread=anchors[0]
        if name=='creator1':
            same=[(j,k) for j,(_,p,t,k,_) in enumerate(rows) if p==owner and t==thread]
            gets=[j for j,k in same if k=='getter']
            ends=[j for j,k in same if k=='out']
            if len(gets)!=1 or len(ends)!=1 or not gets[0]<idx<ends[0]:
                out[name]={'status':'unconfirmed_callback'}
                continue
        counts=collections.Counter()
        kept=0
        for j,(dt,p,t,k,hits) in enumerate(rows):
            if p!=owner or k!='line':continue
            kept+=1
            when='before' if j<idx else 'after'
            if name=='creator1' and idx<j<ends[0] and t==thread:
                when='same_callback_thread_after_query'
            for hit in hits:counts[when+'_'+hit]+=1
        out[name]={'status':'anchored','input_brackets_window':all(bounds[name]),
                   'same_pid_non_probe_rows':kept,'candidate_counts':dict(counts)}
    return out

if __name__=='__main__':
    print(json.dumps(summarize(line.decode('utf-8','replace') for line in sys.stdin.buffer)))
