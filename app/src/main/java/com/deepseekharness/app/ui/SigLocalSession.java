package com.deepseekharness.app.ui;

import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.Toast;
import androidx.lifecycle.Lifecycle;
import com.deepseekharness.app.core.HarnessController;
import com.deepseekharness.app.util.PreviewPageSession;
import com.deepseekharness.app.util.SigLocalFlow;
import com.deepseekharness.app.util.SigLocalFlow.Request;
import com.deepseekharness.app.util.UiText;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** 仅在 Main 的环境门禁通过后工作；切换页面只解绑显示，绝不停止服务。 */
final class SigLocalSession {
  private static final Executor IO = Executors.newSingleThreadExecutor();
  private final MainActivity host;
  private final HarnessController controller;
  private final SigShell shell;
  private final View settings;
  private final Handler ui = new Handler(Looper.getMainLooper());
  private final Runnable tick = this::render;
  private SigLocalPanel panel;
  private boolean submitting, fading, opening;
  private long previous = -1;
  private int idleChecks;

  /** 只读查询；新进程先复用既有的异步鉴权，不按端口猜测，也不发起启动。 */
  static void checkExisting(
      android.content.Context context, java.util.function.Consumer<Boolean> result) {
    if (!new com.deepseekharness.app.core.ConfigStore(context).isWelcomed()) {
      result.accept(false);
      return;
    }
    HarnessController current = HarnessController.get(context);
    Runnable checked = () -> result.accept(hasLocalContent(current));
    if (current.needsWebSessionRestore() || current.isRestoringWebSession())
      current.restoreRunningWebSession(checked);
    else checked.run();
  }

  static boolean hasLocalContent(HarnessController current) {
    return !current.isStopping()
        && !current.isUserStopped()
        && !current.hasUnresolvedWebSession()
        && (current.getReadyWebPageIdentity() != null
            || current.isStarting()
            || current.webStartProtection().hasPreparing());
  }

  SigLocalSession(MainActivity host, SigShell shell) {
    this.host = host;
    this.shell = shell;
    controller = HarnessController.get(host);
    settings = shell.body.getChildAt(0);
  }

  boolean active() {
    return panel != null;
  }

  boolean watching() {
    return active() && !opening;
  }

  long previousGeneration() {
    return previous;
  }

  void restore(long oldGeneration) {
    close();
    previous = oldGeneration;
    watch(); // 已提交请求由运行时持有；旋转只恢复观察，绝不重复提交。
  }

  private boolean visible() {
    return host.hasWindowFocus()
        && !host.isFinishing()
        && !host.isDestroyed()
        && host.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED);
  }

  void enter(Request request) {
    if (!visible()) return;
    if (watching() && (request != Request.RESTART || submitting || controller.isStarting())) {
      resume();
      return;
    }
    close();
    var identity = controller.getReadyWebPageIdentity();
    boolean busy = controller.isStarting() || controller.webStartProtection().hasPreparing();
    boolean blocked =
        controller.isStopping()
            || controller.hasUnresolvedWebSession()
            || controller.isRestoringWebSession()
            || controller.config().isStartupRecoveryRequested()
            || com.deepseekharness.app.core.EnvironmentAccess.needsRecovery(controller);
    switch (SigLocalFlow.decide(request, identity != null, busy, blocked)) {
      case SETTINGS -> {
        return;
      }
      case LANDING -> SigShell.central(host, SigShell.LOCAL);
      case OPEN -> open(identity, false);
      case WATCH, REUSE -> watch();
      case SUBMIT -> {
        previous = identity == null ? -1 : identity.generation();
        FirstRunWebStart.cancel(host);
        submitting = true;
        watch();
        SigLocalPanel owner = panel;
        if (!FirstRunWebStart.enqueueVisible(
            host,
            IO,
            false,
            false,
            null,
            accepted -> {
              if (owner != panel) return;
              submitting = false;
              if (!accepted) failed();
              else render();
            })) failed();
      }
    }
  }

  private void watch() {
    panel = new SigLocalPanel(host, null);
    panel.setClickable(true);
    panel.setSaveFromParentEnabled(false);
    settings.setVisibility(View.INVISIBLE);
    shell.body.addView(panel, new FrameLayout.LayoutParams(-1, -1));
    resume();
  }

  void resume() {
    if (!active() || !visible()) return;
    if (opening) {
      close();
      return;
    }
    controller.removeReadyWebPageListener(tick);
    controller.addReadyWebPageListener(tick);
    render();
  }

  void pause() {
    ui.removeCallbacks(tick);
    controller.removeReadyWebPageListener(tick);
    if (!active()) return;
    panel.animate().cancel();
    if (!opening) panel.setAlpha(1f);
    fading = false;
  }

  void close() {
    pause();
    if (panel != null) shell.body.removeView(panel);
    settings.setVisibility(View.VISIBLE);
    panel = null;
    previous = -1;
    idleChecks = 0;
    submitting = fading = opening = false;
  }

  private void render() {
    ui.removeCallbacks(tick);
    if (!visible() || !active() || fading || opening) return;
    var identity = controller.getReadyWebPageIdentity();
    boolean busy =
        submitting
            || controller.isStarting()
            || controller.isRestoringWebSession()
            || controller.webStartProtection().hasPreparing();
    boolean ready =
        SigLocalFlow.canOpen(
            visible(), identity != null, busy, previous, controller.getWebGeneration());
    if (!busy && !ready) {
      // 与 DirectWebLaunch 一样，只有启动已结束而仍无鉴权身份时才退出；不限制启动时长。
      if (++idleChecks >= 5) {
        failed();
        return;
      }
    } else idleChecks = 0;
    if (submitting || previous != -1 && previous == controller.getWebGeneration()) panel.showLogo();
    else panel.showProgress(controller, ready);
    if (ready) {
      fading = true;
      panel
          .animate()
          .alpha(0f)
          .setDuration(SigLocalFlow.HALF_FADE_MS)
          .withEndAction(
              () -> {
                if (!fading || !visible()) return;
                if (identity.equals(controller.getReadyWebPageIdentity())) open(identity, true);
                else close();
              })
          .start();
    } else ui.postDelayed(tick, 400);
  }

  private void open(PreviewPageSession.Identity identity, boolean fade) {
    if (!visible() || identity == null || !identity.equals(controller.getReadyWebPageIdentity())) {
      close();
      return;
    }
    opening = true;
    try {
      SigShell.openBrowser(host, identity, fade);
    } catch (RuntimeException unavailable) {
      failed();
    }
  }

  private void failed() {
    close();
    if (visible())
      Toast.makeText(
              host,
              UiText.choose(
                  "未能打开本机 DSH，请查看启动日志。", "Could not open local DSH. Check the startup log."),
              Toast.LENGTH_LONG)
          .show();
  }
}
