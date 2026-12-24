package com.deepseekharness.app.ui;

import android.app.Activity;
import android.app.Application;
import android.content.ComponentCallbacks;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;
import com.deepseekharness.app.core.ConfigStore;
import com.deepseekharness.app.util.AppLocaleDispatch;
import com.deepseekharness.app.util.UiLanguagePreference;
import com.deepseekharness.app.util.UiText;
import java.util.Locale;
import java.util.WeakHashMap;

/**
 * 切换界面语言只重建 Activity；终端进程、Web 服务和业务任务保留。
 *
 * <p>语言来源有两条：用户显式选择支持的 BCP-47 语言，或「跟随系统」（默认）。
 * 后者用 {@link com.deepseekharness.app.util.SystemLanguage} 解析，而不是
 * {@code Locale.getDefault()} —— 本类会把默认 Locale 改成界面语言，读它会让
 * 「跟随系统」在切换一次之后自我锁死。
 *
 * <p>Android 13+ 不向 {@link android.app.LocaleManager} 写入单语种应用覆盖，
 * 并清理历史残留覆盖：IMEs（如 Gboard 语音输入）会读取
 * {@code LocaleManager.getApplicationLocales(packageName)}，非空覆盖会把语音识别锁死在界面语言，
 * 破坏自动语言检测。界面本地化由进程内资源配置与 {@link LocaleHook} 负责。
 */
public final class LanguageController {
  private static final WeakHashMap<Application, Boolean> HOOKED = new WeakHashMap<>();

  private LanguageController() {}

  /** Apply the resolved language to in-process resources and keep platform IME locale hints clear. */
  public static void apply(Context context) {
    String language = new ConfigStore(context).getUiLanguage();
    applyResources(context, language);
    Context app = context.getApplicationContext();
    ensureHooks(app);
    
    AppLocaleDispatch.apply(
        Build.VERSION.SDK_INT,
        language,
        new AppLocaleDispatch.Writer() {
          @Override
          public void platform(String value) {
            Api33.clearApplicationLocales(app);
          }

          @Override
          public void compat(String value) {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(value));
          }
        });
  }

  /** Re-apply the resolved UI language to resources after system config changes or WebView init. */
  public static void reapplyResources(Context context) {
    applyResources(context, new ConfigStore(context).getUiLanguage());
  }

  private static void applyResources(Context context, String language) {
    if (!UiLanguagePreference.isSupportedLanguage(language))
      throw new IllegalArgumentException("UI_LANGUAGE");
    UiText.setLanguage(language);
    Locale locale = Locale.forLanguageTag(language);
    Locale.setDefault(locale);
    Context app = context.getApplicationContext();
    Configuration configuration = new Configuration(app.getResources().getConfiguration());
    configuration.setLocale(locale);
    configuration.setLayoutDirection(locale);
    // 通知、悬浮界面和后台任务使用 Application 资源；Activity 由 LocaleHook / AppCompat 更新。
    app.getResources().updateConfiguration(configuration, app.getResources().getDisplayMetrics());
    // 当前页面与后台资源同时更新。
    if (context.getResources() != app.getResources()) {
      Configuration activityConfiguration =
          new Configuration(context.getResources().getConfiguration());
      activityConfiguration.setLocale(locale);
      activityConfiguration.setLayoutDirection(locale);
      context
          .getResources()
          .updateConfiguration(activityConfiguration, context.getResources().getDisplayMetrics());
    }
  }

  /**
   * Loaded only on API 33+. Clears any persisted per-app locale override so IMEs (e.g. Gboard
   * voice typing) keep automatic language detection like Chrome instead of locking to the UI
   * language.
   */
  private static final class Api33 {
    static void clearApplicationLocales(Context context) {
      if (Build.VERSION.SDK_INT < 33) throw new IllegalStateException("LOCALE_MANAGER_API");
      android.app.LocaleManager manager = context.getSystemService(android.app.LocaleManager.class);
      if (manager == null) throw new IllegalStateException("LOCALE_MANAGER_UNAVAILABLE");
      if (!manager.getApplicationLocales().isEmpty()) {
        manager.setApplicationLocales(android.os.LocaleList.getEmptyLocaleList());
      }
    }
  }

  /**
   * 保存语言偏好并立即应用。
   *
   * <p>接受 {@code system}：此时按当前系统语言落地为支持的语言，但保存的仍是
   * {@code system}，这样系统语言以后变了应用会跟着变。
   */
  public static void select(Context context, String preference) {
    if (!UiLanguagePreference.supported(preference)) return;
    ConfigStore config = new ConfigStore(context);
    if (preference.equals(config.getUiLanguagePreference())) return;
    config.setUiLanguage(preference);
    apply(context);
    if (Build.VERSION.SDK_INT >= 33) {
      Activity activity = findActivity(context);
      if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) {
        activity.recreate();
      }
    }
  }

  private static void ensureHooks(Context appContext) {
    if (!(appContext instanceof Application)) return;
    Application app = (Application) appContext;
    synchronized (HOOKED) {
      if (HOOKED.containsKey(app)) return;
      HOOKED.put(app, Boolean.TRUE);
    }
    app.registerActivityLifecycleCallbacks(new LocaleHook());
    app.registerComponentCallbacks(
        new ComponentCallbacks() {
          @Override
          public void onConfigurationChanged(Configuration newConfig) {
            reapplyResources(app);
          }

          @Override
          public void onLowMemory() {}
        });
  }

  private static Activity findActivity(Context context) {
    Context current = context;
    for (int depth = 0; current != null && depth < 16; depth++) {
      if (current instanceof Activity) return (Activity) current;
      if (!(current instanceof ContextWrapper)) return null;
      current = ((ContextWrapper) current).getBaseContext();
    }
    return null;
  }

  /**
   * 每个 Activity 在 onCreate 前应用界面语言，并记下所用语言；语言变化后，旧页面回到前台时重建。
   */
  public static final class LocaleHook implements Application.ActivityLifecycleCallbacks {
    private final java.util.WeakHashMap<Activity, String> applied = new java.util.WeakHashMap<>();

    @Override
    public void onActivityPreCreated(Activity activity, Bundle saved) {
      String language = new ConfigStore(activity).getUiLanguage();
      applied.put(activity, language);
      applyResources(activity, language);
    }

    @Override
    public void onActivityCreated(Activity activity, Bundle saved) {}

    @Override
    public void onActivityStarted(Activity activity) {}

    @Override
    public void onActivityResumed(Activity activity) {
      String used = applied.get(activity);
      String current = new ConfigStore(activity).getUiLanguage();
      if (used != null
          && !used.equals(current)
          && !activity.isFinishing()
          && !activity.isChangingConfigurations()) {
        activity.recreate();
      }
    }

    @Override
    public void onActivityPaused(Activity activity) {}

    @Override
    public void onActivityStopped(Activity activity) {}

    @Override
    public void onActivitySaveInstanceState(Activity activity, Bundle out) {}

    @Override
    public void onActivityDestroyed(Activity activity) {
      applied.remove(activity);
    }
  }
}
