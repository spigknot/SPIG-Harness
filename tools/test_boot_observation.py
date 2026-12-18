"""Synthetic observations only; no device, subprocess or network."""
import unittest


class BootObservationTest(unittest.TestCase):
    def test_only_new_boot_admission_can_be_correlated(self):
        import boot_observation as obs
        before = dict(boot='a', count=20, apk='v1', events=['old'])
        after = dict(boot='b', count=21, apk='v1', events=['old', 'arm', 'admission'],
                     marks=['entry', 'decision', 'delivery'], foreground=True,
                     sessions=[{'start_ms': 48000, 'backend_ms': 1200}],
                     trace=[None, ['START', 'ready', 0, 47900], ['admit', 1]])
        check = lambda **kw: obs.correlate(before, dict(after, **kw))
        self.assertEqual('BOOT_ADMISSION_AND_BACKEND', check())
        self.assertEqual('BOOT_ID_UNCHANGED', check(boot='a'))
        self.assertEqual('BOOT_SEQUENCE_GAP', check(count=22))
        self.assertEqual('APK_CHANGED', check(apk='v2'))
        self.assertEqual('HISTORY_DISCONTINUITY', check(events=['unrelated', 'arm', 'admission']))
        self.assertEqual('NO_DELIVERY_CHAIN', check(marks=['locked', 'replaced', 'delivery']))
        self.assertEqual('NO_DELIVERY_CHAIN', check(marks=['delivery', 'entry', 'decision']))
        self.assertEqual('RECOVERY_OR_INTERFERENCE', check(marks=after['marks'] + ['watchdog']))
        self.assertEqual('NO_NEW_ADMISSION', check(events=['old'], trace=[['admit', 1]]))
        self.assertEqual('NO_NEW_ADMISSION', check(trace=[None, ['CLEAR', 'no_auto', 1, 48000], None]))
        self.assertEqual('GENERATION_MISMATCH', check(trace=[None, after['trace'][1], ['admit', 2]]))
        self.assertEqual('NO_FOREGROUND', check(foreground=False))
        self.assertEqual('BACKEND_UNCONFIRMED', check(sessions=[]))
        self.assertEqual('BACKEND_UNCONFIRMED', check(sessions=[{'start_ms':47000,'backend_ms':23}]))
        self.assertEqual('BACKEND_UNCONFIRMED', check(sessions=[{'start_ms':48000,'backend_ms':-1}]))
        self.assertEqual('BACKEND_UNCONFIRMED', check(sessions=after['sessions']*2))


    def test_rotated_history_needs_unique_contiguous_suffix(self):
        import boot_observation as obs
        before = dict(boot='a', count=5, apk='v1', events=['gone', 'r1', 'r2', 'r3'])
        after = dict(boot='b', count=6, apk='v1', events=['r1', 'r2', 'r3', 'arm', 'admit'],
                     trace=[None, None, None, ['START', 'ready', 0, 240694], ['admit', 1]],
                     marks=['entry', 'decision', 'delivery'], foreground=True,
                     sessions=[{'start_ms': 241131, 'backend_ms': 23145}])
        self.assertEqual('BOOT_ADMISSION_AND_BACKEND', obs.correlate(before, after))
        for old in (['r1', 'missing', 'r3'], ['gone', 'r3'], ['r1', 'r2', 'r3'] * 2):
            self.assertEqual('HISTORY_DISCONTINUITY', obs.correlate(dict(before, events=old), after))
        self.assertEqual('NO_DELIVERY_CHAIN', obs.correlate(before, dict(after, marks=['entry'])))

    def test_exact_markers_and_private_history(self):
        import boot_observation as obs
        self.assertEqual(['entry', 'decision', 'delivery', 'watchdog'], obs.markers([
            'BOOT_RECEIVE ENTRY kind=BOOT t=48444',
            'BOOT_RECEIVE DECISION outcome=TRY_FOREGROUND enabled=1 welcomed=1',
            'COLD_RESTART_DELIVERY kind=BOOT startId=1',
            '[Keep-alive] Repeated Web UI disconnections; automatic restart requested',
            'arbitrary user content', 'other BOOT_RECEIVE ENTRY kind=BOOT t=123']))
        self.assertEqual(['sticky', 'other', 'failed'], obs.markers([
            'COLD_RESTART_DELIVERY kind=NULL startId=1',
            'COLD_RESTART_DELIVERY kind=OTHER startId=2', 'BOOT_RECEIVE FAIL phase=BOOT']))
        self.assertEqual(['CLEAR', 'no_auto', 1, 48000],
                         obs.event('12-11 17:30:11 [BOOT_ARM] CLEAR no_auto generation=1 t=48000'))
        self.assertEqual(['admit', 2], obs.event('12-11 17:30:12 [BACKGROUND_BOOT_START] generation=2'))
        self.assertIsNone(obs.event('12-11 17:30:12 [BOOT_ARM] START ready generation=1 t=1 private'))
        self.assertIsNone(obs.event('12-11 17:30:12 [BOOT_ARM] KEEP private generation=1 t=1'))


if __name__ == '__main__':
    unittest.main()
