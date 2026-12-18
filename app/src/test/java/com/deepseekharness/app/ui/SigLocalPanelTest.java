package com.deepseekharness.app.ui;

import static org.junit.Assert.*;

import android.app.Application;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import com.deepseekharness.app.R;
import com.deepseekharness.app.core.HarnessController;
import com.deepseekharness.app.core.StartupDiagnostics;
import com.deepseekharness.app.util.StartupTrace;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadow.api.Shadow;

@RunWith(RobolectricTestRunner.class)
@Config(
    sdk = 34,
    application = Application.class,
    qualifiers = "en",
    shadows = {SigLocalPanelTest.Controller.class, SigLocalPanelTest.Diagnostics.class})
public class SigLocalPanelTest {
  @Implements(value = HarnessController.class, isInAndroidSdk = false)
  public static class Controller {
    @Implementation
    protected StartupDiagnostics startupDiagnostics() {
      return Shadow.newInstanceOf(StartupDiagnostics.class);
    }

    @Implementation
    protected boolean isStarting() {
      return true;
    }
  }

  @Implements(value = StartupDiagnostics.class, isInAndroidSdk = false)
  public static class Diagnostics {
    static StartupTrace.Snapshot current;

    @Implementation
    protected StartupTrace.Snapshot snapshot() {
      return current;
    }
  }

  private SigLocalPanel panel;
  private HarnessController controller;

  @Before
  public void create() {
    panel =
        new SigLocalPanel(
            new ContextThemeWrapper(
                RuntimeEnvironment.getApplication(), R.style.Theme_DeepseekHarness),
            null);
    controller = Shadow.newInstanceOf(HarnessController.class);
  }

  @Test
  public void readyWithoutTraceAfterRestoreDoesNotAskUserToStartAgain() {
    Diagnostics.current = new StartupTrace().snapshot(1000, "en");
    panel.showProgress(controller, true);
    assertTrue(text(panel).contains("Service ready!"));
    assertFalse(text(panel).contains("No log yet"));
  }

  @Test
  public void returningToAlreadyOpenedServiceNeverShowsWaitingPrompt() {
    StartupTrace trace = new StartupTrace();
    trace.begin(2, 1000, false);
    trace.backendReady(2, 3200);
    trace.stage(2, 3200, "Service ready; waiting to open the page");
    trace.browserReady(2, 3800);
    Diagnostics.current = trace.snapshot(4000, "en");
    panel.showProgress(controller, true);
    String summary = text(panel);
    assertFalse(summary, summary.contains("waiting to open"));
    assertTrue(summary, summary.contains("600ms"));
    assertTrue(summary, summary.contains("Service ready!"));
  }

  @Test
  public void realOverviewKeepsTimingsAndHidesOldPrompt() {
    StartupTrace trace = new StartupTrace();
    trace.begin(2, 1000, false);
    trace.stage(2, 1200, "Initialize");
    Diagnostics.current = trace.snapshot(1800, "en");
    panel.showProgress(controller, false);
    assertTrue(text(panel).contains("600ms"));
    trace.backendReady(2, 3200);
    trace.stage(2, 3200, "Service ready; waiting to open the page");
    Diagnostics.current = trace.snapshot(3500, "en");
    panel.showProgress(controller, true);
    String summary = text(panel);
    assertTrue(summary, summary.contains("200ms") && summary.contains("Initialize"));
    assertTrue(summary, summary.contains("2.0s") && summary.contains("Service ready!"));
    assertFalse(summary, summary.contains("waiting to open"));
  }

  @Test
  public void startupLogGrowsToFitStagesAndScrollsOnlyAsAWholeOnShortScreens() {
    StartupTrace trace = new StartupTrace();
    trace.begin(2, 1000, false);
    trace.stage(2, 1200, "Initialize");
    Diagnostics.current = trace.snapshot(1400, "en");
    panel.showProgress(controller, false);
    layoutPanel(1100);
    View box = panel.findViewById(R.id.launch_log_box);
    int initial = box.getHeight();
    for (int i = 1; i <= 9; i++) trace.stage(2, 1200 + i * 200, "Stage " + i);
    Diagnostics.current = trace.snapshot(3400, "en");
    panel.showProgress(controller, false);
    layoutPanel(1100);
    assertTrue("日志必须随阶段增高", box.getHeight() > initial);
    View overview = panel.findViewById(R.id.launch_log_overview);
    assertTrue(box.getHeight() >= overview.getHeight());
    View scroll = panel.findViewById(R.id.launch_log_scroll);
    assertFalse(scroll.isVerticalScrollBarEnabled());
    assertFalse(scroll.canScrollVertically(1));
    layoutPanel(215);
    assertTrue("短屏只允许整页跟随", scroll.canScrollVertically(1));
    assertTrue(box.getHeight() >= overview.getHeight());
    assertTrue(box.getHeight() > scroll.getHeight());
  }

  private void layoutPanel(int dp) {
    float density = panel.getResources().getDisplayMetrics().density;
    int width = Math.round(400 * density), height = Math.round(dp * density);
    panel.measure(
        View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
    panel.layout(0, 0, width, height);
  }

  private static String text(View view) {
    if (view.getVisibility() != View.VISIBLE) return "";
    if (view instanceof TextView text) return text.getText().toString() + "\n";
    StringBuilder result = new StringBuilder();
    if (view instanceof ViewGroup group)
      for (int i = 0; i < group.getChildCount(); i++) result.append(text(group.getChildAt(i)));
    return result.toString();
  }
}
