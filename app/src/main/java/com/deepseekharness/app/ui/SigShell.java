package com.deepseekharness.app.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import com.deepseekharness.app.R;
import com.deepseekharness.app.util.RemoteClientTabs;
import com.deepseekharness.app.util.SigLocalFlow.Request;
import com.deepseekharness.app.util.UiText;
import java.util.UUID;
import java.util.function.Consumer;

/** 各宿主共享同一栏和标签存储，不把本机浏览能力交给远端页面。 */
final class SigShell extends LinearLayout {
  static final String LOCAL = RemoteClientTabs.LOCAL_KEY;
  private static final String PREFS = "cliente_tabs", KEY = "tabs";
  private static final String NAV = "sig-tab-navigation";
  private static final String FADE = "sig-tab-fade";
  private static final int FLAGS =
      Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
          | Intent.FLAG_ACTIVITY_SINGLE_TOP
          | Intent.FLAG_ACTIVITY_NO_ANIMATION;

  // 两个入口都可由外部调用。只接受本进程刚刚发出的单次请求，不能靠 extras 伪造启动或重启。
  record Navigation(String nonce, Class<?> target, String key, Request request) {}

  private static Navigation pending;
  private final Activity host;
  private final SigTabBar bar;
  final FrameLayout body;
  private final Consumer<String> select;

  SigShell(Activity host, View page, Consumer<String> select, Runnable settings, Runnable reload) {
    super(host);
    this.host = host;
    this.select = select;
    setOrientation(VERTICAL);
    setBackgroundColor(host.getColor(R.color.shell_bg));
    bar = new SigTabBar(host, () -> edit(null), settings, reload);
    addView(bar, new LayoutParams(-1, -2));
    body = new FrameLayout(host);
    body.addView(page, new FrameLayout.LayoutParams(-1, -1));
    addView(body, new LayoutParams(-1, 0, 1f));
  }

  static SigShell nativePage(Activity host, View page, Runnable settings) {
    SigShell shell =
        new SigShell(
            host,
            page,
            key -> {
              if (LOCAL.equals(key)) {
                if (!(host instanceof PictureInPictureActivity)) local(host, Request.SELECT);
              } else central(host, key);
            },
            settings,
            () -> confirmRestart(host));
    shell.refresh(LOCAL);
    return shell;
  }

  void refresh(String selected) {
    bar.clearTabs();
    bar.addTab(
        UiText.choose("本机", "Local"), LOCAL.equals(selected), () -> select.accept(LOCAL), null);
    for (var tab : load(host).tabs()) {
      String key = tab.url();
      bar.addTab(tab.label(), key.equals(selected), () -> select.accept(key), () -> edit(key));
    }
    bar.finishTabs();
  }

  private void edit(String key) {
    SigTabEditor.show(
        host,
        key,
        next -> {
          if (host instanceof ClienteLauncherActivity launcher) launcher.tabsChanged(next);
          else if (next != null) central(host, next);
          else refresh(LOCAL);
        });
  }

  void compact(boolean picture) {
    bar.setVisibility(picture ? GONE : VISIBLE);
  }

  int headerHeight() {
    return bar.getVisibility() == VISIBLE ? bar.getHeight() : 0;
  }

  static RemoteClientTabs load(Context context) {
    RemoteClientTabs tabs = new RemoteClientTabs();
    tabs.restore(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, ""));
    return tabs;
  }

  static void save(Context context, RemoteClientTabs tabs) {
    context
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .edit()
        .putString(KEY, tabs.serialize())
        .apply();
  }

  static void confirmRestart(Activity host) {
    new DshaDialogBuilder(host)
        .setTitle(UiText.choose("重启本机 DSH？", "Restart local DSH?"))
        .setMessage(UiText.choose("当前本机连接将断开。", "This will disconnect active local sessions."))
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(R.string.ui2_restart, (dialog, which) -> local(host, Request.RESTART))
        .show();
  }

  static boolean local(Activity host, Request request) {
    if (host instanceof MainActivity main) {
      main.selectLocal(request);
      return true;
    }
    return route(host, BrowserTasks.navigationIntent(host), MainActivity.class, LOCAL, request);
  }

  static boolean settings(Activity host) {
    String origin =
        host instanceof ClienteLauncherActivity launcher ? launcher.selectedTabKey() : LOCAL;
    return route(host, BrowserTasks.homeIntent(host), MainActivity.class, origin, null);
  }

  static boolean central(Activity host, String key) {
    return route(
        host,
        new Intent(host, ClienteLauncherActivity.class),
        ClienteLauncherActivity.class,
        key,
        null);
  }

  private static boolean route(
      Activity host, Intent intent, Class<?> target, String key, Request request) {
    BrowserTasks.nativeNavigation();
    pending = new Navigation(UUID.randomUUID().toString(), target, key, request);
    intent.putExtra(NAV, pending.nonce()).addFlags(FLAGS);
    try {
      host.startActivity(intent);
      // 终端会话归进程所有；关闭的只是 Activity，释放 Main 的 result 门闩。
      if (host instanceof TerminalActivity) host.finish();
      return true;
    } catch (RuntimeException unavailable) {
      pending = null;
      android.widget.Toast.makeText(
              host,
              UiText.choose("无法切换标签", "Could not switch tabs."),
              android.widget.Toast.LENGTH_SHORT)
          .show();
      return false;
    }
  }

  static Navigation consume(Activity host, Intent intent) {
    if (intent == null
        || pending == null
        || pending.target() != host.getClass()
        || !pending.nonce().equals(intent.getStringExtra(NAV))) return null;
    Navigation navigation = pending;
    pending = null;
    intent.removeExtra(NAV);
    return navigation;
  }

  static String centralKey(Activity host, Intent intent) {
    Navigation navigation = consume(host, intent);
    return navigation == null ? null : navigation.key();
  }

  static void openBrowser(
      Activity host,
      com.deepseekharness.app.util.PreviewPageSession.Identity identity,
      boolean fade) {
    Intent intent =
        WebPreviewActivity.intent(host, identity.authUrl(), null)
            .addFlags(FLAGS)
            .putExtra(BrowserConversationRoute.GENERATION, identity.generation())
            .putExtra(BrowserConversationRoute.INSTANCE, identity.instanceId());
    if (fade) intent.putExtra(FADE, true);
    host.startActivity(intent);
  }

  static void forwardFade(Intent original, Intent handoff) {
    if (original.getBooleanExtra(FADE, false))
      handoff.putExtra(FADE, true).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION);
  }

  void fadeIn(Intent intent) {
    if (intent == null || !intent.getBooleanExtra(FADE, false)) return;
    intent.removeExtra(FADE);
    body.setAlpha(0f);
    body.animate()
        .alpha(1f)
        .setDuration(com.deepseekharness.app.util.SigLocalFlow.HALF_FADE_MS)
        .start();
  }
}
