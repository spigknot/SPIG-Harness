"""Source-integration contract for SigLocalPanel reusing LaunchLogPanel.

Run from the worktree root with: python -B tools/test-sig-progress.py
No Gradle and no device access: this only checks that the simplified panel
delegates to the real overview instead of duplicating stage rendering.
"""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
UI = ROOT / "app/src/main/java/com/deepseekharness/app/ui"
LAYOUT = ROOT / "app/src/main/res/layout"


def text(*parts):
    path = ROOT.joinpath(*parts)
    return path.read_text(encoding="utf-8") if path.exists() else ""


SIG = text("app/src/main/java/com/deepseekharness/app/ui/SigLocalPanel.java")
PANEL = text("app/src/main/java/com/deepseekharness/app/ui/LaunchLogPanel.java")
SIG_LAYOUT = text("app/src/main/res/layout/sig_local_panel.xml")
LOG_LAYOUT = text("app/src/main/res/layout/sig_local_log_panel.xml")


class SigProgressContractTest(unittest.TestCase):
    def test_public_api_and_functional_start(self):
        self.assertIn("final class SigLocalPanel extends FrameLayout", SIG)
        self.assertIn("SigLocalPanel(Context context, Runnable start)", SIG)
        self.assertIn("void showStart()", SIG)
        self.assertIn("void showProgress(HarnessController controller, boolean ready)", SIG)
        self.assertIn("setOnClickListener", SIG)
        self.assertIn("start.run()", SIG)
        self.assertIn("@+id/sig_local_start", SIG_LAYOUT)
        self.assertIn("@string/ui2_start", SIG_LAYOUT)
        self.assertIn("@style/ShellLaunchPrimary", SIG_LAYOUT)

    def test_sig_reuses_real_launch_log_panel(self):
        self.assertIn("new LaunchLogPanel(", SIG)
        self.assertIn("logPanel.render(", SIG)
        self.assertIn("logPanel.resumeFollow()", SIG)
        self.assertIn("R.layout.sig_local_log_panel", SIG)
        for duplicated in ("stateIcon(", "stageRow(", "itemRow(", "fillStageBody("):
            self.assertNotIn(duplicated, SIG)

    def test_final_label_override_preserves_previous_stages(self):
        self.assertIn("void setFinalStageLabel(", PANEL)
        self.assertIn("finalStageLabel", PANEL)
        self.assertRegex(PANEL, r"setFinalStageLabel[\s\S]{0,320}overviewKey = Long.MIN_VALUE")
        self.assertIn("last && !finalStageLabel.isEmpty()", PANEL)
        # The overview still renders every digest stage in order.
        self.assertIn("for (int i = 0; i < digest.stages.size(); i++)", PANEL)
        self.assertIn('"Service ready!"', SIG)
        self.assertIn("setFinalStageLabel(ready ?", SIG)

    def test_layout_is_frame_plus_scroll_and_hides_chrome(self):
        self.assertIn("<FrameLayout", SIG_LAYOUT)
        self.assertIn("@+id/sig_local_progress", SIG_LAYOUT)
        for view_id in (
            "launch_log_scroll",
            "launch_log_overview",
            "launch_log_raw",
            "launch_log_tabs",
            "launch_log_digest",
            "launch_log_expand",
            "launch_latest_button",
        ):
            self.assertIn('@+id/%s' % view_id, LOG_LAYOUT)
        self.assertIn("LogScrollView", LOG_LAYOUT)
        self.assertIn("<FrameLayout", LOG_LAYOUT)
        # Simplified panel keeps only the overview: no dead copy/download chrome.
        self.assertNotIn("launch_copy_logs", LOG_LAYOUT)
        self.assertNotIn("launch_download_logs", LOG_LAYOUT)
        tabs = re.search(r'@\+id/launch_log_tabs"[\s\S]{0,420}', LOG_LAYOUT)
        self.assertIsNotNone(tabs)
        self.assertIn('android:visibility="gone"', tabs.group(0))


if __name__ == "__main__":
    unittest.main()
