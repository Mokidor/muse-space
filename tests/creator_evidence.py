from pathlib import Path
import runpy
scan=runpy.run_path(str(Path(__file__).resolve().parents[1]/'tools/creator_evidence.py'))['summarize']
def line(t,text,tag='DeepLink',pid=111,tid=111):
    return f'12-13 22:{t}  {pid}  {tid} W {tag}: {text}'
def trace(t,s):
    return line('39:50.'+t,'500 p=111 u=7 '+s,'SpaceTrace')
getter=trace('166','lookup.newintent sender callback=newintent getter=package ms=0')
anchor=trace('166','lookup.newintent creator=container ms=0')
out=trace('167','Main.newintent.out current=MAIN')
denial=line('39:50.166','caller untrusted SECRET https://host.invalid/token')
native=line('13:54.883','AuraDeeplinkHandlerActivity forwarding deeplink')
nav=line('13:54.918','HatchConversationScreen to HatchSpacesModalScreen','Navigation')
assert scan([])['stock']['status']=='missing_anchor'
assert scan([anchor])['creator1']['status']=='unconfirmed_callback'
assert scan([native,native])['stock']['status']=='ambiguous_anchor'
assert scan([getter,anchor,anchor,out])['creator1']['status']=='ambiguous_anchor'
rows=[native,nav,getter,anchor,denial,out,
      line('39:50.169','caller rejected',pid=222),
      line('39:50.174','invalid referrer','StartupMetricTracker'),
      line('39:50.175','invalid creator','HomeScreenShortcutNudge'),
      line('39:50.176','https://test.invalid/caller-untrusted'),
      line('39:50.190','session expired',tid=333),
      line('39:53.167','caller denied')]
res=scan(rows)
assert res['stock']['candidate_counts']=={'after_chat_to_space':1}
assert res['creator1']['candidate_counts']=={'same_callback_thread_after_query_source_and_denial_same_line':1,
        'same_callback_thread_after_query_route_and_denial':1,'after_account_problem':1}
assert not any(k in str(res) for k in ('SECRET','https','111','token','333'))
assert not res['creator1']['input_brackets_window']
assert scan([getter,anchor,out])['creator1']['candidate_counts']=={}
print('PASS offline candidates: process, same-thread boundary, redaction, date/window, unrelated warnings, missing and duplicate anchors')
warning='Google Play services signature invalid.'
rows=[getter,anchor,out,line('39:50.175',warning,'GooglePlayServicesUtil'),
      line('39:50.183','SomeApp requires '+warning,'GooglePlayServicesUtil')]
assert scan(rows)['creator1']['candidate_counts']=={'after_google_services_signature_warning':2}
rows.append(line('39:50.185',warning+' DeepLink caller rejected','GooglePlayServicesUtil'))
counts=scan(rows)['creator1']['candidate_counts']
assert counts=={'after_google_services_signature_warning':3,'after_source_and_denial_same_line':1,'after_route_and_denial':1}
print('PASS service signature warnings separate from caller denial; mixed line still retained')
# Candidate vocabulary only. An asynchronous line may have no relation to the request.
rows=[getter,anchor,line('39:50.166','creator verified=true SECRET'),out,
      line('39:50.181','source check passed',tid=333),
      line('39:50.182','Dropped duplicate deeplink',tid=333),
      line('39:50.183','submitted deep link',tid=333),
      line('39:50.184','caller verified=false'),
      line('39:50.185','caller not trusted'),
      line('39:50.186','https://host.invalid/caller-accepted'),
      line('39:50.187','creator approved',pid=222)]
counts=scan(rows)['creator1']['candidate_counts']
assert counts=={'same_callback_thread_after_query_source_positive_terms':1,
                'after_source_positive_terms':1,'after_source_or_route_skip_terms':1,
                'after_route_submit_terms':1,'after_source_and_denial_same_line':2,
                'after_route_and_denial':2},counts
print('PASS separate candidate labels for positive, dropped, submitted and negative terms')
