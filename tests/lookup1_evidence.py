"""Synthetic Android events, no user data."""
import runpy
from pathlib import Path

scan = runpy.run_path(str(Path(__file__).resolve().parents[1] / 'tools/lookup1_evidence.py'))['summarize']
cold = '12-13 21:34:15.590  123  123 D SpaceTrace: 42 p=123 u=7 Main.create.in saved=false current=VIEW f=26000000 cmp=Main uri=secret'
warm = '12-13 21:39:24.307  123  123 D SpaceTrace: 45 p=123 u=7 Main.newintent.in current=MAIN incoming=VIEW f=26000000 cmp=Main uri=secret'
event = '12-13 21:34:15.601  123  456 W DeepLink: rejected referrer SECRET https://example.invalid'
lines = [cold, warm, event, event.replace(' 123 ', ' 999 '), event.replace('15.601', '18.591'),
         event.replace('DeepLink: rejected referrer', 'Other: failed'),
         event.replace('12-13','12-12'), event.replace('34:15.601','39:24.400').replace(' W ', ' I ')]
result = scan(lines)
a = result['cold_A']
assert a['input_reaches_end'] and a['route_related_lines']==1
assert a['term_counts']=={'source_terms':1,'rejection_terms':1,'warning_or_error':1}
assert result['warm_B']['route_related_lines']==1 and not result['warm_B']['input_reaches_end']
assert not any(k in str(result).lower() for k in ('secret','123','https','example.invalid'))
assert scan([cold,cold.replace('123','999'),event])['cold_A']=={'status':'ambiguous_anchor'}
assert scan([event])['cold_A']=={'status':'missing_anchor'}
assert scan([warm.replace('incoming=', 'previous=')])['warm_B']=={'status':'missing_anchor'}
print('PASS lookup1 log window, process match, redaction, missing and ambiguous markers')
first = warm.replace('39:24.307','51:32.241').replace('secret','aaaaaaaaaaaa')
second = first.replace('32.241','35.182').replace('aaaaaaaaaaaa','bbbbbbbbbbbb')
def marker(time, stage, digest):
    return f'12-13 21:51:{time} 321 321 D SpaceTrace: 88 p=321 u=7 {stage} VIEW f=34000000 cmp=Handler uri={digest}'
pair = [first, second,
        marker('19.999','pin','aaaaaaaaaaaa'),
        marker('32.159','click.dispatch','aaaaaaaaaaaa'),
        marker('35.033','click.dispatch','bbbbbbbbbbbb'),
        '12-13 21:51:32.251 123 123 D Navigation: HatchSpacesModalScreen HatchSpacesModalScreen',
        '12-13 21:51:33.457 999 999 D Navigation: HatchSpacesModalScreen HatchConversationScreen',
        '12-13 21:51:35.182 123 123 E DeepLink: failed SECRET']
results=scan(pair)
one,two = results['paired_32'],results['paired_35']
assert one['dispatch_to_main']==two['dispatch_to_main']=='same'
assert one['pin_to_main']=='same' and two['pin_to_main']=='different'
assert [x['source'] for x in one['navigation']]==['diagnostic','other']
assert not one['term_counts'] and two['term_counts']['failure_terms']==1
assert 'aaaaaaaaaaaa' not in str(results) and 'SECRET' not in str(results)
assert scan(pair[:2])['paired_32']['pin_to_main']=='unknown'
assert scan(pair+[marker('22.200','pin','bbbbbbbbbbbb')])['paired_32']['pin_to_main']=='unknown'
print('PASS overlapping trials, pin ambiguity, process separation, no raw values')
# Framework lifecycle warnings may contain an Activity name without any route rejection.
incidental = '12-13 21:51:32.244 123 123 W ViewRootImpl: AuraMainActivity frame timing'
aggregate = scan([first] + [incidental]*4)['paired_32']
assert aggregate['term_counts'] == {'warning_or_error': 4}
assert aggregate['navigation'] == []
print('PASS warning count alone does not imply route rejection')
