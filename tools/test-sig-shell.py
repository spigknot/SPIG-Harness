"""Offline integration boundaries: the launcher never owns a local runtime or browser."""
import re
import unittest
from pathlib import Path

UI = Path(__file__).resolve().parents[1] / 'app/src/main/java/com/deepseekharness/app/ui'


def source(name):
    return (UI / (name + '.java')).read_text('utf-8')


class ShellIntegration(unittest.TestCase):
    def test_tabs_keep_android_navigation_visible(self):
        for host in ('ClienteLauncherActivity', 'MainActivity', 'PictureInPictureActivity',
                     'WebPreviewActivity', 'WebFullscreenUi', 'TerminalActivity'):
            with self.subTest(host=host):
                code = source(host)
                self.assertFalse('SYSTEM_UI_FLAG_HIDE_NAVIGATION' in code, host)
                self.assertFalse(re.search(r'\.hide\(\s*WindowInsets(?:Compat)?\.Type\.(navigationBars|systemBars)\(', code), host)
        web = source('WebFullscreenUi')
        self.assertIn('controller.show(WindowInsetsCompat.Type.systemBars())', web)
        self.assertNotIn('BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE', web)

    def test_remote_ownership(self):
        central = source('ClienteLauncherActivity')
        self.assertNotIn('Open local (via upstream gate)', central, 'legacy landing screen')
        self.assertIn('new SigLocalPanel(', central)
        self.assertIn('open.get(currentKey)', central)
        self.assertIn('current.reload()', central)
        self.assertIn('web.reload()', central)
        for unsafe in ['import com.deepseekharness.app.core.', '.addJavascriptInterface(',
                       '.addWebMessageListener(', 'FirstRunWebStart.', 'HarnessService.']:
            self.assertNotIn(unsafe, central)
        self.assertIn('MicrophonePolicy::trustedRemoteOrigin', central)
        self.assertIn('onPermissionRequest(', central)
        self.assertIn('onPermissionRequestCanceled(', central)

    def test_closing_tasks_never_requests_backend_stop(self):
        manifest = (UI.parents[4] / 'AndroidManifest.xml').read_text('utf-8')
        service = manifest.split('android:name=".HarnessService"')[1].split('>')[0]
        self.assertIn('android:stopWithTask="false"', service)
        backend = (UI.parent / 'HarnessService.java').read_text('utf-8')
        removed = backend.split('void onTaskRemoved(')[1].split('\n  }')[0]
        self.assertNotRegex(removed, r'stopWeb|stopSelf|stopService|ACTION_STOP')
        for host in ('ClienteLauncherActivity', 'MainActivity', 'SigLocalSession',
                     'PictureInPictureActivity', 'WebPreviewActivity', 'BrowserPageKeeper'):
            self.assertNotRegex(source(host), r'\.(stopWeb|stopSelf|stopService)\(')

    def test_persistent_header(self):
        for host in ('ClienteLauncherActivity', 'MainActivity', 'PictureInPictureActivity', 'TerminalActivity'):
            with self.subTest(host=host):
                self.assertIn('SigShell', source(host), 'missing persistent header: ' + host)
        bar = source('SigTabBar')
        self.assertIn('"Add tab"', bar)
        self.assertIn('"Settings"', bar)
        self.assertNotIn('"+"', bar)
        self.assertLess(bar.index('"↻"'), bar.index('bar.addView(overflowButton'))

    def test_rotation_does_not_resubmit_or_forget_restart_generation(self):
        main = source('MainActivity')
        self.assertIn('"sig-previous-generation"', main)
        self.assertIn('"sig-pending-local"', main)
        self.assertNotIn('if (mainReady && pendingLocal == null) showSettings()', main)
        self.assertIn('host.hasWindowFocus()', source('SigLocalSession'))

    def test_rotation_keeps_remote_pages_and_does_not_expose_raw_log(self):
        manifest = (UI.parents[4] / 'AndroidManifest.xml').read_text('utf-8')
        launcher = manifest.split('android:name=".ui.ClienteLauncherActivity"')[1].split('>')[0]
        self.assertIn('orientation', launcher)
        self.assertIn('screenSize', launcher)
        self.assertIn('if (overviewOnly) return;', source('LaunchLogPanel'))

    def test_browser_handoff_binds_identity_through_intent_delivery(self):
        shell = source('SigShell')
        self.assertIn('BrowserConversationRoute.GENERATION, identity.generation()', shell)
        self.assertIn('BrowserConversationRoute.INSTANCE, identity.instanceId()', shell)
        self.assertIn('SigShell.openBrowser(host, identity, fade)', source('SigLocalSession'))

    def test_fade_survives_host_retirement_and_back_does_not_leave_blank_panel(self):
        self.assertIn('SigShell.forwardFade(original, handoff)', source('WebPreviewActivity'))
        self.assertIn('localSession.active()) dispatchLocal()', source('MainActivity'))
        self.assertIn('if (!isFinishing() && sigShell != null)', source('PictureInPictureActivity'))

    def test_settings_has_no_workspace_cta(self):
        launch = source('LaunchFragment')
        self.assertNotIn('"Open workspace"', launch, 'workspace CTA still rendered')
        self.assertIn('start.setVisibility(ready ? View.GONE : View.VISIBLE)', launch)
        self.assertIn('requestAutoEnterWeb()', launch)
        for destination in ['launch', 'plugins', 'terminal', 'settings']:
            self.assertIn('R.id.nav_' + destination, source('MainActivity'))


if __name__ == '__main__':
    unittest.main()
