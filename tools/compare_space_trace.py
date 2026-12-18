"""Compare the last A click, B update/pin and B click in a single lookup1 trace.

Read the diagnostic build's no_backup/space-trace.txt on stdin. No ADB, network,
or file access. Only output fixed labels and comparisons. Assumes one device
boot, no intervening VIEW clicks, and the same diagnostic installation.
"""
import json
import re
import sys

HEADER = re.compile(r'^(\d+) p=\d+ u=(\d+) ([\w.]+) (.*)$')
ROUTE = re.compile(r'VIEW f=[0-9a-f]+ cmp=(Handler|Main) uri=([0-9a-f]{12})(?: |$)')


def compare(text):
    rows = []
    for line in text.splitlines():
        m = HEADER.match(line.strip())
        if m:
            time, user, stage, body = m.groups()
            rows.append((int(time), user, stage, body))
    # Async file writes from different processes need not be ordered.
    # Keep only the recent part of the log relative to its last dispatch.
    # Old records may survive a reboot and have much larger elapsed times.
    try:
        last = next(r[0] for r in reversed(rows) if r[2] == 'click.dispatch')
    except StopIteration:
        return {'status': 'missing_click'}
    rows = [r for r in rows if last - 900000 <= r[0] <= last + 10000]
    rows.sort(key=lambda row: row[0])
    clicks = [n for n, row in enumerate(rows) if row[2] == 'click.dispatch']
    if len(clicks) < 2:
        return {'status': 'missing_click'}
    a, b = clicks[-2:]
    if rows[b][0] != last or not 0 < rows[b][0] - rows[a][0] <= 900000:
        return {'status': 'unexpected_interval'}
    pin = [n for n in range(a+1, b) if rows[n][2] == 'pin']
    if len(pin) != 1 or rows[b][0] - rows[pin[0]][0] > 300000:
        return {'status': 'ambiguous_pin'}
    p = pin[0]
    evidence = {}

    def take(key, start, stop, stage, component, field=''):
        matches = [row for row in rows[start:stop] if row[2] == stage]
        if len(matches) != 1:
            return False
        _, user, _, body = matches[0]
        if field:
            if body.count(field) != 1:
                return False
            body = body.split(field)[1]
        route = ROUTE.match(body)
        if not route or route[1] != component:
            return False
        evidence[key] = (user, route[2])
        return True

    def around(index, start, end, before, after):
        return [n for n in range(start, end) if -before <= rows[n][0]-rows[index][0] <= after]

    # Ignore previous app launches outside the two known interaction windows.
    aw = around(a, a, p, 0, 10000)
    bw = around(b, p+1, len(rows), 2000, 10000)
    pw = around(p, a+1, p+1, 5000, 0)
    checks = [
        ('a_click', a, a+1, 'click.dispatch', 'Handler'),
        ('a_main', a, aw[-1]+1, 'Main.create.in', 'Main', 'current='),
        ('b_update', pw[0], p, 'update', 'Handler'),
        ('b_pin', p, p+1, 'pin', 'Handler'),
        ('b_parsed', bw[0], b+1, 'click.parsed', 'Handler'),
        ('b_click', b, b+1, 'click.dispatch', 'Handler'),
        ('b_handler', b, bw[-1]+1, 'Handler.create.in', 'Handler', 'current='),
        ('b_request', b, bw[-1]+1, 'start.request', 'Main'),
        ('b_resolved', b, bw[-1]+1, 'start.resolved', 'Main'),
        ('b_reuse', b, bw[-1]+1, 'reuse', 'Main'),
        ('b_main', b, bw[-1]+1, 'Main.newintent.in', 'Main', 'incoming='),
    ]
    missing = [item[0] for item in checks if not take(*item)]
    if missing:
        return {'status': 'incomplete_or_ambiguous', 'stages': missing}
    if len({v[0] for v in evidence.values()}) != 1:
        return {'status': 'different_virtual_users'}
    ref = evidence['b_pin'][1]
    return {
        'status': 'compared',
        'same_virtual_user': True,
        'a_click_matches_a_main': evidence['a_click'] == evidence['a_main'],
        'a_click_differs_from_b_pin': evidence['a_click'][1] != ref,
        'b_mismatches_against_pin': [k for k, v in evidence.items() if k.startswith('b_') and v[1] != ref],
    }


if __name__ == '__main__':
    print(json.dumps(compare(sys.stdin.buffer.read(262144).decode('utf-8', 'replace'))))
