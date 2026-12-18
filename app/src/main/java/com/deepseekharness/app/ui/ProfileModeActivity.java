package com.deepseekharness.app.ui;

import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.R;
import com.deepseekharness.app.core.HarnessController;
import com.deepseekharness.app.core.PluginRepository;
import com.deepseekharness.app.util.DshaProfileMode;
import com.deepseekharness.app.util.ProfileModeState;
import com.deepseekharness.app.util.SensitiveData;
import com.deepseekharness.app.util.UiText;

/**
 * 运行 Profile 选择：官方 DSH 或 DSHA 适配（整档切换）。
 *
 * <p>状态来自 guest --profile-state 的真实 bundles，经 ProfileModeState 解析后用
 * DshaProfileMode.kindOf 判定；切换走串行 guest 队列（--use-official/--use-dsha），
 * 成功后提示重启 Web 生效。不读写原生设置，不经过 SettingsFragment。
 */
public final class ProfileModeActivity extends AppCompatActivity {
  private TextView status;
  private TextView detail;
  private TextView restart;
  private Button officialButton;
  private Button dshaButton;
  private volatile boolean busy;

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    setContentView(R.layout.activity_profile_mode);
    PressFeedback.attachButtons(findViewById(android.R.id.content));
    TextView title = findViewById(R.id.profile_mode_title);
    title.setText(UiText.choose("运行 Profile", "Runtime profile"));
    status = findViewById(R.id.profile_mode_status);
    detail = findViewById(R.id.profile_mode_detail);
    restart = findViewById(R.id.profile_mode_restart);
    officialButton = findViewById(R.id.profile_mode_official);
    dshaButton = findViewById(R.id.profile_mode_dsha);
    officialButton.setText(UiText.choose("使用官方", "Use official"));
    dshaButton.setText(UiText.choose("使用 SPIG Harness", "Use SPIG Harness"));
    restart.setText(
        UiText.choose(
            "已提交切换，重启 Web 后生效：返回后在启动页重启。",
            "Switch submitted. Restart Web to take effect from the Launch page."));
    Button done = findViewById(R.id.profile_mode_done);
    done.setText(UiText.choose("返回", "Back"));
    findViewById(R.id.profile_mode_close).setOnClickListener(v -> finish());
    done.setOnClickListener(v -> finish());
    officialButton.setOnClickListener(v -> switchProfile(false));
    dshaButton.setOnClickListener(v -> switchProfile(true));
    queryState();
  }

  private void setBusy(boolean value) {
    busy = value;
    officialButton.setEnabled(!value);
    dshaButton.setEnabled(!value);
  }

  private void queryState() {
    if (!HarnessController.get(this).isEnvironmentReady()) {
      status.setText(UiText.choose("请先完成首次初始化", "Complete SPIG Harness setup first"));
      detail.setText("");
      setBusy(true);
      return;
    }
    setBusy(true);
    status.setText(UiText.choose("正在读取当前 Profile…", "Reading current profile…"));
    detail.setText("");
    new Thread(
            () -> {
              String output;
              try {
                output = HarnessController.get(this).proot().profileModeState();
              } catch (Exception error) {
                output = "ERROR: " + error.getClass().getSimpleName();
              }
              ProfileModeState.Snapshot snapshot = ProfileModeState.parse(output);
              runOnUiThread(() -> render(snapshot));
            })
        .start();
  }

  private void render(ProfileModeState.Snapshot snapshot) {
    if (isFinishing() || isDestroyed()) return;
    setBusy(false);
    if (snapshot == null) {
      status.setText(UiText.choose("状态未知，请重试", "Unknown state, retry"));
      detail.setText("");
      return;
    }
    int optional = DshaProfileMode.bulkNames(snapshot.bundles).size();
    switch (snapshot.kind()) {
      case OFFICIAL:
        status.setText(UiText.choose("当前：官方 Profile", "Current: official profile"));
        officialButton.setEnabled(false);
        break;
      case DSHA:
        status.setText(
            UiText.format(
                UiText.choose(
                    "当前：SPIG Harness Profile（%d 项适配）", "Current: SPIG Harness profile (%d items)"),
                optional));
        dshaButton.setEnabled(false);
        break;
      case BROKEN:
        status.setText(UiText.choose("当前：官方缺失，无法启动", "Current: official missing"));
        break;
      case CUSTOM:
      default:
        status.setText(UiText.choose("当前：混合（自定义）", "Current: custom mix"));
        break;
    }
    detail.setText(
        UiText.format(
            UiText.choose("已选 %d 项，SPIG Harness 已禁用 %d 项", "Selected %d, SPIG Harness disabled %d"),
            snapshot.bundles.size(),
            snapshot.disabled.size()));
  }

  private void switchProfile(boolean dsha) {
    if (busy) return;
    setBusy(true);
    status.setText(UiText.choose("正在切换…", "Switching…"));
    new Thread(
            () -> {
              String output;
              try {
                output = HarnessController.get(this).proot().setProfileMode(dsha);
              } catch (Exception error) {
                output = "ERROR: " + error.getClass().getSimpleName();
              }
              final String result = output;
              final boolean ok = ProfileModeState.switchCompleted(result);
              runOnUiThread(
                  () -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (ok) {
                      restart.setVisibility(View.VISIBLE);
                      try {
                        PluginRepository.get(this).refresh();
                      } catch (Exception ignored) {
                        // 列表刷新失败不改变已提交的切换；返回插件页可手动刷新。
                      }
                    } else {
                      String proof = SensitiveData.redact(result);
                      if (proof.length() > 200) proof = proof.substring(0, 200);
                      status.setText(
                          UiText.format(
                              UiText.choose("切换失败，请重试：%s", "Switch failed, retry: %s"), proof));
                      setBusy(false);
                      return;
                    }
                    queryState();
                  });
            })
        .start();
  }
}
