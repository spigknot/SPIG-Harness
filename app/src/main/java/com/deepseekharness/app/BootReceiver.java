package com.deepseekharness.app;

import com.deepseekharness.app.util.SensitiveData;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;

/**
 * 开机自启（参考 thedjchi/Shizuku 增强版的核心机制）：
 * 1. 若已获得 WRITE_SECURE_SETTINGS 权限（首次 ADB 配对成功后自动 pm grant）：
 *    → 开机广播直接 Settings.Global.adb_wifi_enabled=1 自动开启无线调试
 *      （无需用户手动去开发者选项开！这正是 thedjchi fork 的卖点）
 * 2. 拉起 DeviceBridgeService → 连接看门狗自动发现端口并重连已配对设备
 */
public class BootReceiver extends BroadcastReceiver {

  @Override
  public void onReceive(Context context, Intent intent) {
    try {
      String action = intent == null ? "" : intent.getAction();
      // Diagnóstico debug-only (sem efeito em release, sem mudar fluxo): prova
      // entrega e classifica a ação em enum fixo. Ausência da linha NÃO prova
      // ausência de entrega (buffer do logcat pode girar).
      if (BuildConfig.DEBUG) {
        android.util.Log.d(
            "DSHA",
            "BOOT_RECEIVE ENTRY kind="
                + (Intent.ACTION_BOOT_COMPLETED.equals(action)
                    ? "BOOT"
                    : Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)
                        ? "LOCKED"
                        : Intent.ACTION_MY_PACKAGE_REPLACED.equals(action) ? "REPLACED" : "OTHER")
                + " t="
                + android.os.SystemClock.elapsedRealtime());
      }
      if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
          && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
          && !Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)) {
        return;
      }
      if (!Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)) {
        com.deepseekharness.app.backup.AutomaticBackups.schedule(context);
        // Pré-seção concluída: separa "morreu/falhou antes do boot" (só ENTRY)
        // de gates/decisão posteriores. Sem mudar ordem ou fluxo.
        if (BuildConfig.DEBUG) {
          android.util.Log.d(
              "DSHA",
              "BOOT_RECEIVE PREBOOT ok=1 t=" + android.os.SystemClock.elapsedRealtime());
        }
      }
      if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
        com.deepseekharness.app.backup.PostUpgradeCleanupService.schedule(context);
        // T38：覆盖安装后旧 root / Shizuku 服务进程是否残留，留一份快照（不论 ADB 开关）。
        // 广播结束后进程会被冻结，必须在 goAsync 期限内写完（后台广播期限远大于 10 秒）。
        PendingResult pending = goAsync();
        Context app = context.getApplicationContext();
        Thread snapshot =
            new Thread(
                () -> {
                  try {
                    com.deepseekharness.app.device.DeviceChannelDiagnostics.recordNow(
                        app, "package-replaced", 15_000L);
                  } finally {
                    pending.finish();
                  }
                },
                "dsha-package-replaced-snapshot");
        snapshot.setDaemon(true);
        snapshot.start();
      }
      // 后台服务开机（独立于 ADB；LOCKED_BOOT 不触 prefs，upgrade 不自启）。
      // Tenta foreground service de verdade sem abrir Activity; se o sistema negar
      // (Android 12+ sem isenção), o ARM persiste e a próxima abertura visível consome.
      try {
        if (!Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)) {
          com.deepseekharness.app.core.ConfigStore bootConfig =
              new com.deepseekharness.app.core.ConfigStore(context);
          boolean bootEnabled = bootConfig.isBackgroundStartOnBoot();
          boolean bootWelcomed = bootConfig.isWelcomed();
          com.deepseekharness.app.util.ServiceBootPolicy.BootDecision decision =
              com.deepseekharness.app.util.ServiceBootPolicy.decide(
                  action, bootEnabled, bootWelcomed);
          // Decisão em enum fixo (nomes do enum, conjunto fechado — nunca a
          // action bruta). Separa opt-out/unwelcomed de falha de entrega.
          if (BuildConfig.DEBUG) {
            android.util.Log.d(
                "DSHA",
                "BOOT_RECEIVE DECISION outcome="
                    + decision.name()
                    + " enabled="
                    + (bootEnabled ? 1 : 0)
                    + " welcomed="
                    + (bootWelcomed ? 1 : 0));
          }
          if (decision
              == com.deepseekharness.app.util.ServiceBootPolicy.BootDecision.TRY_FOREGROUND) {
            bootConfig.setBackgroundBootArmed(true);
            try {
              Context app = context.getApplicationContext();
              android.content.Intent boot =
                  new Intent(app, HarnessService.class).setAction(HarnessService.ACTION_BOOT);
              androidx.core.content.ContextCompat.startForegroundService(app, boot);
              android.util.Log.i(
                  "DSHA",
                  com.deepseekharness.app.util.UiText.choose(
                      "开机已授权：后台服务启动中，无需打开界面",
                      "Boot authorized: background service is starting, no need to open the UI"));
            } catch (IllegalStateException | SecurityException denied) {
              // ForegroundServiceStartNotAllowedException é IllegalStateException:
              // capturada aqui sem referenciar classe de API 31 (minSdk 30).
              // Negação explícita: mantém o ARM; a próxima abertura visível consome via gate.
              try {
                com.deepseekharness.app.core.DiagnosticLog.record(
                    context, "BACKGROUND_BOOT_FGS_DENIED", denied.getClass().getSimpleName());
              } catch (Throwable ignored) {
              }
              android.util.Log.i(
                  "DSHA",
                  com.deepseekharness.app.util.UiText.choose(
                      "后台 FGS 被系统拒绝，已挂起，首次打开时经可见门禁接续",
                      "The system rejected the background foreground service; startup is pending and resumes through the visible gate on first open"));
            }
          }
        }
      } catch (Throwable ignored) {
        // Falha na seção de boot (após decisão): enum fixo, sem nome/classe
        // da exceção e sem mensagem (podem conter paths).
        if (BuildConfig.DEBUG) {
          android.util.Log.d("DSHA", "BOOT_RECEIVE FAIL phase=BOOT");
        }
      }
      // 用户没开 ADB 就不拉起（尊重开关）
      if (!DeviceBridgeService.isAdbEnabled(context)) return;
      android.util.Log.i(
          "DSHA-ADB", com.deepseekharness.app.util.UiText.text("开机/升级自启：尝试自动开启无线调试 + 拉起设备桥"));

      // 关键（thedjchi/Shizuku 机制）：有 WRITE_SECURE_SETTINGS 权限 → 直接开无线调试
      boolean hasSecure = false;
      try {
        hasSecure =
            context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
      } catch (Throwable ignored) {
      }
      if (hasSecure) {
        try {
          int cur = Settings.Global.getInt(context.getContentResolver(), "adb_wifi_enabled", 0);
          if (cur != 1) {
            Settings.Global.putInt(context.getContentResolver(), "adb_wifi_enabled", 1);
            android.util.Log.i(
                "DSHA-ADB",
                com.deepseekharness.app.util.UiText.text("已自动开启无线调试（WRITE_SECURE_SETTINGS）"));
          }
        } catch (Throwable e) {
          android.util.Log.w(
              "DSHA-ADB",
              com.deepseekharness.app.util.UiText.format(
                  "自动开无线调试失败: %s", SensitiveData.redact(String.valueOf(e))));
        }
      } else {
        android.util.Log.i(
            "DSHA-ADB",
            com.deepseekharness.app.util.UiText.text("无 WRITE_SECURE_SETTINGS 权限，靠 Shizuku/看门狗兜底"));
      }

      // 拉起设备桥（看门狗会自动发现端口重连）
      DeviceBridgeService.apply(context);
      // 重启后系统会清掉所有闹钟，Doze 兜底得重新排一次
      AdbKeepAliveReceiver.schedule(context);
    } catch (Throwable ignored) {
      // Falha fora da seção de boot (pré-seção, pós-boot/upgrade ou ADB):
      // combinada com presença/ausência de ENTRY/PREBOOT/DECISION, localiza o
      // trecho sem expor exceção, mensagem ou paths.
      if (BuildConfig.DEBUG) {
        android.util.Log.d("DSHA", "BOOT_RECEIVE FAIL phase=OUTER");
      }
    }
  }
}
