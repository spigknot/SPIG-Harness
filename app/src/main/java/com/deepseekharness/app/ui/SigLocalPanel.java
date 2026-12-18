package com.deepseekharness.app.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import com.deepseekharness.app.R;
import com.deepseekharness.app.core.HarnessController;
import com.deepseekharness.app.util.StartupLogDigest;
import com.deepseekharness.app.util.StartupTrace;
import com.google.android.material.button.MaterialButton;

/**
 * 简化本机面板：中央「Start DSHA」按钮与原生启动日志概览二选一显示。只复用
 * {@link LaunchLogPanel} 的真实概览（随内容增高、短屏整页跟随），不复制阶段渲染，
 * 不启动任务、不轮询、不导航；显示切换由宿主在 UI 线程调用
 * {@link #showStart()} / {@link #showProgress} 完成。
 */
final class SigLocalPanel extends FrameLayout {
  private static final String SERVICE_READY = "Service ready!";

  private final MaterialButton startButton;
  private final FrameLayout progress;
  private final LaunchLogPanel logPanel;
  private final boolean startEnabled;
  private BootLogoView logo;

  SigLocalPanel(Context context, Runnable start) {
    super(context);
    LayoutInflater inflater = LayoutInflater.from(context);
    inflater.inflate(R.layout.sig_local_panel, this, true);
    startButton = findViewById(R.id.sig_local_start);
    progress = findViewById(R.id.sig_local_progress);
    View logRoot = inflater.inflate(R.layout.sig_local_log_panel, progress, false);
    progress.addView(logRoot);
    logPanel = new LaunchLogPanel(logRoot);
    startEnabled = start != null;
    startButton.setOnClickListener(
        v -> {
          if (start != null) start.run();
        });
    startButton.setEnabled(startEnabled);
    showStart();
  }

  void showStart() {
    progress.setVisibility(View.GONE);
    startButton.setVisibility(View.VISIBLE);
    startButton.setEnabled(startEnabled);
    startButton.setText(R.string.ui2_start);
    startButton.setIconResource(R.drawable.ic_launch_start);
    logPanel.setFinalStageLabel(null);
  }

  void showLogo() {
    startButton.setVisibility(View.GONE);
    progress.setVisibility(View.GONE);
    if (logo == null) {
      logo = new BootLogoView(getContext());
      logo.setAccent(getContext().getColor(R.color.shell_accent));
      int size = Math.round(96 * getResources().getDisplayMetrics().density);
      addView(logo, new LayoutParams(size, size, android.view.Gravity.CENTER));
      logo.start(UiMotion.animationsEnabled(getContext()));
    }
    logo.setVisibility(View.VISIBLE);
  }

  void showProgress(HarnessController controller, boolean ready) {
    if (logo != null) logo.setVisibility(View.GONE);
    startButton.setVisibility(View.GONE);
    progress.setVisibility(View.VISIBLE);
    if (controller == null) return;
    StartupTrace.Snapshot snapshot = controller.startupDiagnostics().snapshot();
    if (snapshot == null) return;
    StartupLogDigest.Outcome outcome = outcome(controller, snapshot, ready);
    logPanel.setFinalStageLabel(ready ? SERVICE_READY : null);
    logPanel.resumeFollow();
    logPanel.render(snapshot, outcome, snapshot.log, "");
  }

  /** 整体结果只取宿主给出的真实状态：ready 优先，其余与启动页概览同口径，不从日志文本推测。 */
  private static StartupLogDigest.Outcome outcome(
      HarnessController controller, StartupTrace.Snapshot snapshot, boolean ready) {
    if (ready) return StartupLogDigest.Outcome.READY;
    if (controller.isStarting() || controller.isRestoringWebSession())
      return StartupLogDigest.Outcome.RUNNING;
    if (snapshot.entries.isEmpty()) return StartupLogDigest.Outcome.IDLE;
    if (snapshot.browserReady || controller.isStopping() || controller.isUserStopped())
      return StartupLogDigest.Outcome.STOPPED;
    return StartupLogDigest.Outcome.FAILED;
  }
}
