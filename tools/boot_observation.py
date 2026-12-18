"""Compare two sanitized observations, never reboot or claim end-to-end readiness.

The caller must verify the same target and expected APK, collect only this boot's
UID-filtered logcat, and supply aligned event fingerprints and parsed records.
A rotated buffer is unknown, not evidence that the receiver did not run.
"""


import re


def markers(lines):
    patterns = {
        'entry': r'BOOT_RECEIVE ENTRY kind=BOOT t=\d+',
        'locked': r'BOOT_RECEIVE ENTRY kind=LOCKED t=\d+',
        'replaced': r'BOOT_RECEIVE ENTRY kind=REPLACED t=\d+',
        'decision': 'BOOT_RECEIVE DECISION outcome=TRY_FOREGROUND enabled=1 welcomed=1',
        'delivery': r'COLD_RESTART_DELIVERY kind=BOOT startId=\d+',
        'sticky': r'COLD_RESTART_DELIVERY kind=NULL startId=\d+',
        'other': r'COLD_RESTART_DELIVERY kind=OTHER startId=\d+',
        'failed': r'BOOT_RECEIVE FAIL phase=(?:BOOT|OUTER)',
        'watchdog': (r'\[Keep-alive\] Repeated Web UI disconnections; automatic restart requested'
                     r'|\[保活\] WebUI 连续失联，已提交自动重启'),
    }
    return [name for line in lines for name, pattern in patterns.items()
            if re.fullmatch(pattern, line)]


def event(line):
    stamp = r'\d\d-\d\d \d\d:\d\d:\d\d '
    match = re.fullmatch(stamp + r'\[BACKGROUND_BOOT_START\] generation=(\d+)', line)
    if match:
        return ['admit', int(match[1])]
    match = re.fullmatch(stamp + r'\[BOOT_ARM\] (START|KEEP|CLEAR) '
                         r'(ready|restore|prefs|idle|opt_out|not_welcomed|user_stopped|stopping|'
                         r'blocked|no_auto|active|unresolved|env|gate|wait|exhausted) '
                         r'generation=(\d+) t=(\d+)', line)
    if match:
        return [match[1], match[2], int(match[3]), int(match[4])]
    return None


def correlate(before, after):
    if not before['boot'] or not after['boot'] or before['boot'] == after['boot']:
        return 'BOOT_ID_UNCHANGED'
    if after['count'] != before['count'] + 1:
        return 'BOOT_SEQUENCE_GAP'
    if not before['apk'] or before['apk'] != after['apk']:
        return 'APK_CHANGED'
    old, new = before['events'], after['events']
    if not old or not new or len(new) != len(after['trace']):
        return 'HISTORY_DISCONTINUITY'
    # DiagnosticHistory drops entire lines from the front at 32 KiB. Accept
    # rotation only with a unique, contiguous anchor through the old tail.
    if new[:len(old)] != old:
        if old.count(new[0]) != 1:
            return 'HISTORY_DISCONTINUITY'
        old = old[old.index(new[0]):]
        if len(old) < 3 or new[:len(old)] != old:
            return 'HISTORY_DISCONTINUITY'
    marks = after['marks']
    if any(m in marks for m in ('watchdog', 'sticky', 'other', 'failed')):
        return 'RECOVERY_OR_INTERFERENCE'
    if [m for m in marks if m != 'locked'] != ['entry', 'decision', 'delivery']:
        return 'NO_DELIVERY_CHAIN'
    if not after['foreground']:
        return 'NO_FOREGROUND'
    records = [r for r in after['trace'][len(old):] if r]
    if len(records) < 2 or records[-1][0] != 'admit' or records[-2][:2] != ['START', 'ready']:
        return 'NO_NEW_ADMISSION'
    if any(r[0] != 'KEEP' for r in records[:-2]):
        return 'RECOVERY_OR_INTERFERENCE'
    _, _, generation, elapsed = records[-2]
    if records[-1][1] != generation + 1:
        return 'GENERATION_MISMATCH'
    sessions = after['sessions']
    if len(sessions) != 1 or sessions[0]['start_ms'] < elapsed or sessions[0]['backend_ms'] < 0:
        return 'BACKEND_UNCONFIRMED'
    return 'BOOT_ADMISSION_AND_BACKEND'
