"""Read existing Android logcat -v threadtime lines on stdin, on the local machine.

Only the 2026-12-13 lookup1 trials are in scope. A diagnostic marker with
the same process ID must identify the Main callback. No files, ADB, network,
or raw lines are emitted. Counts describe text matches, not decisions by Muse.
"""
import json
import re
import sys

LINE = re.compile(r"^\s*(?:2026-)?12-13\s+21:(\d\d):(\d\d)\.(\d{3})\d*\s+"
                  r"(\d+)\s+\d+\s+([VDIWEF])\s+([^:]{1,128}):\s?(.*)$")
WINDOWS = {"cold_A": (34*60000+15590, "create"), "warm_B": (39*60000+24307, "newintent"),
           "paired_32": (51*60000+32241, "newintent"), "paired_35": (51*60000+35182, "newintent")}
ROUTE = re.compile(r"deeplink|deep[_ -]link|hatchspace|space[_ -]?(?:modal|route|link|nav)|"
                   r"route[r_ ]|intenthandler|auramainactivity|auradeeplink|"
                   r"caller[_ -]?(?:identity|package|verification)|referrer", re.I)
CATEGORIES = {
    "source_terms": r"caller|creator|referrer|callingpackage|signature|untrusted",
    "rejection_terms": r"\b(?:reject(?:ed|ion)?|denied|unauthorized|forbidden|untrusted|blocked|disallowed)\b",
    "resolution_terms": r"not.?found|unresolv|no.?match|unsupported|invalid|malformed|unhandled",
    "session_terms": r"login|logged.?out|session|account",
    "transport_terms": r"timed?.?out|network|offline|http [45]\d\d|unknownhost",
    "failure_terms": r"exception|error|fail(?:ed|ure)?|cancel(?:led|ed)?|abort|fallback",
}
CATEGORIES = {k: re.compile(v, re.I) for k, v in CATEGORIES.items()}


def summarize(lines):
    entries = {name: [] for name in WINDOWS}
    last = -1
    pins = set()
    dispatch = {name: set() for name in WINDOWS}
    key = re.compile(r"^\d+ p=(\d+) u=(\d+) (pin|click\.dispatch|Main\.newintent\.in) (.+)$")
    def signature(body):
        data = re.search(r"\buri=([a-f0-9]{12})(?: |$)", body)
        return data[1] if data else None
    for line in lines:
        match = LINE.match(line)
        if not match:
            continue
        minute, second, ms, pid, priority, tag, message = match.groups()
        t = int(minute)*60000 + int(second)*1000 + int(ms)
        last = max(t, last)
        tag = tag.strip()
        m = key.match(message) if tag == "SpaceTrace" else None
        if m and m[1] == pid and m[3] == "pin" and 46*60000 <= t < 51*60000+32122:
            pins.add((m[2], signature(m[4])))
        for name, (start, phase) in WINDOWS.items():
            if not start-400 <= t <= start+3200:
                continue
            if tag == "SpaceTrace" and m and m[1] == pid and m[3] == "click.dispatch" and abs(start-t) <= 300:
                dispatch[name].add((m[2], signature(m[4])))
            if tag == "SpaceTrace":
                if re.match(r"^\d+ p=" + pid + r" u=\d+ Main\." + phase + r"\.in ", message):
                    part = message.split("incoming=" if phase == "newintent" else "current=")
                    if abs(t-start) < 100 and len(part) == 2 and part[1].startswith("VIEW f=26000000 cmp=Main "):
                        entries[name].append((t, pid, "anchor", (m[2], signature(part[1])) if m else None))
                continue
            text = tag + " " + re.sub(r"(?i)\b[a-z][a-z0-9+.-]*://\S+", "", message)
            if "navigation" in text.lower():
                screens = re.findall(r"Hatch(Conversation|SpacesModal)Screen", text)
                if screens:
                    entries[name].append((t, pid, "navigation", screens[:2]))
            if not ROUTE.search(text):
                continue
            categories = [k for k, pat in CATEGORIES.items() if pat.search(text)]
            if priority in "WEF":
                categories.append("warning_or_error")
            entries[name].append((t, pid, "candidate", categories))

    output = {}
    for name, events in entries.items():
        markers = {(t, pid) for t, pid, kind, _ in events if kind == "anchor"}
        if len(markers) != 1:
            output[name] = {"status": "missing_anchor" if not markers else "ambiguous_anchor"}
            continue
        start, owner = next(iter(markers))
        end = min(start + 3000, 51*60000+35010) if name == "paired_32" else start + 3000
        navigation = []
        counts = {}
        n = 0
        for t, pid, kind, hits in events:
            if not start-200 <= t <= end:
                continue
            if kind == "navigation" and t >= start and len(navigation) < 8:
                navigation.append({"source": "diagnostic" if owner == pid else "other",
                                   "ms": t-start, "screen_mentions": hits})
            if kind != "candidate" or pid != owner:
                continue
            n += 1
            for hit in hits:
                counts[hit] = counts.get(hit, 0) + 1
        output[name] = {"status": "anchored", "window_ms": end-start, "input_reaches_end": last >= end,
                        "navigation": navigation,
                        "route_related_lines": n, "term_counts": counts}
        if name.startswith("paired_"):
            target = next(v for t, pid, kind, v in events if kind == "anchor")
            def compare(items):
                if len(items) != 1 or not target or not target[1]:
                    return "unknown"
                user, uri = next(iter(items))
                if target[0] != user:
                    return "different_user"
                if not uri:
                    return "unknown"
                return "same" if uri == target[1] else "different"
            output[name]["dispatch_to_main"] = compare(dispatch[name])
            output[name]["pin_to_main"] = compare(pins)
    return output


if __name__ == "__main__":
    print(json.dumps(summarize(b.decode("utf-8", "replace") for b in sys.stdin.buffer)))
