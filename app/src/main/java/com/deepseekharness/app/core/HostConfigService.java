package com.deepseekharness.app.core;

import android.content.Context;
import com.deepseekharness.app.backup.AndroidBackupFileSystem;
import com.deepseekharness.app.backup.HostDataTransaction;
import com.deepseekharness.app.backup.NativeConfigurationReset;
import com.deepseekharness.app.util.UiText;
import java.io.File;
import java.io.IOException;
import java.util.Map;

/** Native configuration transactions are separate from the Web lifetime. */
final class HostConfigService {
  private final Context context;
  private final ConfigStore config;

  HostConfigService(Context context, ConfigStore config) {
    this.context = context;
    this.config = config;
  }

  String reset() throws IOException {
    if (!MaintenanceCoordinator.isOwner()) throw new IOException("RESET_REQUIRES_MAINTENANCE");
    File files = context.getFilesDir().getCanonicalFile();
    String workdir = config.getWorkdir();
    // Segredos (.env) nunca vão para o compartilhado: vacina de reset continua fail-closed.
    // Workdir compartilhado é preservado; só o ambiente reseta no privado, declarado abaixo.
    boolean shared = com.deepseekharness.app.util.SigSharedWorkdir.isShared(workdir);
    String envWorkspace =
        com.deepseekharness.app.util.SigSharedWorkdir.privateEnvWorkspace(workdir);
    File saved =
        NativeConfigurationReset.reset(
            new AndroidBackupFileSystem(),
            files,
            envWorkspace,
            NativeConfigurationReset.environment(config.readApiKey()),
            settings(),
            null,
            BackupTask.currentControl(null));
    if (shared)
      return UiText.format(
          UiText.choose(
              "配置已重置，对话及原生凭据保留。工作目录共享已保留（%s，未触碰共享文件）；环境文件在私有目录重置。重置前配置原件：\n%s",
              "Configuration was reset; conversations and native credentials were kept. Workdir sharing was kept (%s; shared files untouched); environment files were reset in the private directory. Pre-reset configuration original:\n%s"),
          workdir,
          saved);
    return UiText.format("配置已重置，对话及原生凭据保留。重置前配置原件：\n%s", saved);
  }

  HostDataTransaction.Settings settings() {
    return new HostDataTransaction.Settings() {
      public Map<String, Object> current() {
        return config.hostSettingsState();
      }

      public void apply(Map<String, Object> values) throws IOException {
        config.applyHostSettings(values);
      }
    };
  }
}
