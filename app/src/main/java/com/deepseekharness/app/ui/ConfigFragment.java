package com.deepseekharness.app.ui;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.deepseekharness.app.DeviceBridgeService;
import com.deepseekharness.app.DshaAccessibilityService;
import com.deepseekharness.app.OverlayController;
import com.deepseekharness.app.R;
import com.deepseekharness.app.bridge.AdbBridge;
import com.deepseekharness.app.core.ConfigStore;
import com.deepseekharness.app.core.HarnessController;
import com.deepseekharness.app.util.ConfigDraft;
import com.deepseekharness.app.util.Constants;
import com.deepseekharness.app.util.UiText;

/**
 * 配置子页：接口、显示与运行行为；设备授权由独立页面管理。
 * 所有开关都落到 ConfigStore / SharedPreferences，并真正影响启动与预览。
 */
public class ConfigFragment extends Fragment {
  // Settings 没有在所有 compileSdk stub 中暴露该常量，使用公开的 action 字符串保持 API 26+ 兼容。
  private static final String ACTION_PICTURE_IN_PICTURE_SETTINGS =
      "android.settings.PICTURE_IN_PICTURE_SETTINGS";
  private View pictureSettings;
  private TextView pictureStatus;
  private CompoundButton pictureEnabled;
  private boolean renderingPictureInPicture;
  private CompoundButton entryWeb;
  private boolean renderingEntryTarget;
  private View root;
  private ConfigDraft savedDraft;
  private final DisclosureCard.Memory disclosure = new DisclosureCard.Memory();
  private final DisclosureCard.Model pageDisclosure = new DisclosureCard.Model();
  private final DisclosureCard.Model entryDisclosure = new DisclosureCard.Model();
  private static final java.util.concurrent.atomic.AtomicBoolean savingLanPassword =
      new java.util.concurrent.atomic.AtomicBoolean();

  @Nullable
  @Override
  public View onCreateView(
      @NonNull LayoutInflater inflater,
      @Nullable ViewGroup container,
      @Nullable Bundle savedInstanceState) {
    View v = inflater.inflate(R.layout.fragment_config, container, false);
    PressFeedback.attachButtons(v);
    ConfigStore c = new ConfigStore(requireContext());
    Context ctx = requireContext();
    root = v;
    android.widget.RadioGroup dns = v.findViewById(R.id.config_dns_mode);
    dns.check(
        "ipv4".equals(c.getDnsMode())
            ? R.id.dns_ipv4
            : "native".equals(c.getDnsMode()) ? R.id.dns_native : R.id.dns_auto);
    ((TextView) v.findViewById(R.id.dns_auto)).setText(UiText.choose("自动", "Auto"));
    ((TextView) v.findViewById(R.id.dns_native)).setText(UiText.choose("原生", "Native"));

    Button workspace = v.findViewById(R.id.config_workspace_entry);
    workspace.setText(UiText.text("数据与备份"));
    workspace.setOnClickListener(x -> open(new WorkspaceFragment()));

    EditText port = v.findViewById(R.id.config_port);
    CompoundButton automaticPort = v.findViewById(R.id.config_automatic_port);
    v.findViewById(R.id.config_restore_port_drafts)
        .setOnClickListener(x -> BrowserOriginRestore.show(requireContext()));
    CompoundButton checkUpdate = v.findViewById(R.id.config_check_update);
    CompoundButton desktop = v.findViewById(R.id.config_desktop_mode);
    bindEntryTarget(v);
    pictureEnabled = v.findViewById(R.id.config_picture_in_picture);
    pictureEnabled.setChecked(c.isPictureInPictureEnabled());
    pictureEnabled.setOnCheckedChangeListener(
        (button, enabled) -> {
          if (renderingPictureInPicture) return;
          c.setPictureInPictureEnabled(enabled);
          renderPictureInPictureStatus();
        });
    pictureSettings = v.findViewById(R.id.config_picture_in_picture_settings);
    ((TextView) pictureSettings).setText(UiText.choose("系统设置", "System"));
    pictureStatus = v.findViewById(R.id.config_picture_in_picture_status);
    pictureSettings.setOnClickListener(x -> openPictureInPictureSettings());
    bindRowToggle(v, R.id.config_picture_in_picture_text, pictureEnabled);
    renderPictureInPictureStatus();
    CompoundButton staticLoader = v.findViewById(R.id.config_static_loader),
        noSeccomp = v.findViewById(R.id.config_no_seccomp);
    staticLoader.setChecked(c.isProrootStaticLoader());
    noSeccomp.setChecked(c.isProotSeccompDisabled());
    CompoundButton proroot = v.findViewById(R.id.config_proroot);
    CompoundButton lan = v.findViewById(R.id.config_lan_mode);
    CompoundButton overlay = v.findViewById(R.id.config_overlay_stream);
    Button save = v.findViewById(R.id.config_save);
    Button undo = v.findViewById(R.id.config_undo);
    undo.setText(UiText.choose("撤销改动", "Undo"));

    // 运行时兼容选项：默认折叠，摘要显示当前值；偏离默认值时标「已改」。
    View advHeader = v.findViewById(R.id.config_adv_header);
    View advBody = v.findViewById(R.id.config_adv_body);
    ((TextView) v.findViewById(R.id.config_adv_badge)).setText(UiText.choose("已改", "Changed"));
    advHeader.setOnClickListener(
        x -> {
          advBody.setVisibility(advBody.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
          renderCompatibility();
        });

    // 这里只编辑运行选项；模型与凭据统一由 Web UI 管理。
    port.setText(c.getPort());
    automaticPort.setChecked("auto".equals(c.getWebPortMode()));
    port.setEnabled(!automaticPort.isChecked());
    checkUpdate.setChecked(c.isCheckUpdate());
    desktop.setChecked(c.isDesktopMode());
    CompoundButton gecko = v.findViewById(R.id.config_gecko_core);
    gecko.setVisibility(View.GONE);
    v.findViewById(R.id.config_gecko_hint).setVisibility(View.GONE);
    gecko.setChecked(c.isGeckoCore());
    // 网页内核目前只有 System WebView 一项，作为桌面布局行的副文案显示，不再给出单选下拉。
    ((TextView) v.findViewById(R.id.config_core_choice))
        .setText(UiText.choose("网页内核", "Browser engine: System WebView"));
    proroot.setChecked(c.isProroot());
    lan.setChecked(c.isLanMode());
    TextView lanPasswordStatus = v.findViewById(R.id.config_lan_password_status);
    renderLanPassword(c.hasLanPassword(), false);
    v.findViewById(R.id.config_lan_password)
        .setOnClickListener(x -> showLanPasswordDialog(c, lanPasswordStatus));
    ((TextView) v.findViewById(R.id.config_lan_access_title))
        .setText(UiText.choose("按接口的访问策略", "Per-interface access policy"));
    ((androidx.appcompat.widget.AppCompatButton) v.findViewById(R.id.config_lan_access_button))
        .setText(UiText.choose("管理", "Manage"));
    renderLanAccess(c);
    v.findViewById(R.id.config_lan_access_row).setOnClickListener(x -> showLanAccessDialog(c));
    v.findViewById(R.id.config_lan_access_button).setOnClickListener(x -> showLanAccessDialog(c));
    overlay.setChecked(pref(ctx, "overlay_stream", false));
    ((TextView) v.findViewById(R.id.config_overlay_style))
        .setText(UiText.choose("外观与行为", "Appearance"));
    ((TextView) v.findViewById(R.id.config_repo_link))
        .setText(UiText.choose("项目主页", "Project page"));
    ((TextView) v.findViewById(R.id.config_runtime_title)).setText(UiText.text("运行方式"));
    DshaSelectView runtime =
        bindChoice(
            v,
            R.id.config_runtime_choice,
            UiText.choose("运行方式", "Runtime"),
            new String[] {
              UiText.choose("proot（默认，稳定）", "proot (default, stable)"),
              UiText.choose("proroot（可选，实验）", "proroot (optional, experimental)")
            },
            c.isProroot() ? 1 : 0,
            index -> {
              proroot.setChecked(index == 1);
              renderRuntimeDescription();
            });
    // 行内值显示：去掉下拉框底与内边距，整行点按打开同一个底部选择面板。
    runtime.setBackground(null);
    runtime.setPadding(0, 0, 0, 0);
    v.findViewById(R.id.config_runtime_row).setOnClickListener(x -> runtime.performClick());
    renderRuntimeDescription();

    // 悬浮条外观与行为（照 1.1.9.1：底色预设 + 不透明度/行数/字号/停留 + 行为开关）
    v.findViewById(R.id.config_overlay_style).setOnClickListener(x -> showOverlayStyleDialog());

    v.findViewById(R.id.config_repo_link).setOnClickListener(x -> openRepo(ctx));

    // 多句说明行内只留第一句，完整内容展开后才创建（替代 ⓘ）；文案仍是原有已翻译资源。
    TextView pageHint = v.findViewById(R.id.config_page_hint);
    com.deepseekharness.app.util.SummaryText.Split pageSplit =
        com.deepseekharness.app.util.SummaryText.split(getString(R.string.ui2_runtime_config));
    pageHint.setText(pageSplit.summary);
    pageDisclosure.key = "config-page";
    pageDisclosure.detail = pageSplit.full;
    // 说明行嵌在水平标签行里：详情容器插到该行之后的竖向列容器。
    DisclosureCard.bind(
        pageHint,
        pageDisclosure,
        disclosure,
        null,
        (android.view.View) pageHint.getParent().getParent());

    // 标题列点按与开关等价；无障碍焦点落在开关上，读出标题与副文案。
    bindRowToggle(v, R.id.config_automatic_port_text, automaticPort);
    bindRowToggle(v, R.id.config_lan_text, lan);
    bindRowToggle(v, R.id.config_desktop_text, desktop);
    bindRowToggle(v, R.id.config_overlay_text, overlay);

    savedDraft = storedDraft(c);
    Runnable validateInputs =
        () -> {
          boolean valid = portError() == null;
          save.setEnabled(valid);
          if (valid) port.setError(null);
          renderDraft();
        };
    android.text.TextWatcher inputWatcher =
        new android.text.TextWatcher() {
          public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

          public void onTextChanged(CharSequence s, int start, int before, int count) {
            validateInputs.run();
          }

          public void afterTextChanged(android.text.Editable text) {}
        };
    automaticPort.setOnCheckedChangeListener(
        (button, checked) -> {
          port.setEnabled(!checked);
          renderPort();
          validateInputs.run();
        });
    port.addTextChangedListener(inputWatcher);
    CompoundButton.OnCheckedChangeListener draftChanged = (button, checked) -> renderDraft();
    for (CompoundButton b :
        new CompoundButton[] {proroot, staticLoader, noSeccomp, desktop, checkUpdate, overlay})
      b.setOnCheckedChangeListener(draftChanged);
    lan.setOnCheckedChangeListener(
        (button, checked) -> {
          renderLanPassword(new ConfigStore(requireContext()).hasLanPassword(), false);
          renderDraft();
        });
    dns.setOnCheckedChangeListener((group, id) -> renderDraft());
    undo.setOnClickListener(
        x -> {
          restoreDraft(savedDraft);
          toast(UiText.choose("已撤销未保存的改动", "Unsaved changes discarded"));
        });
    renderPort();
    validateInputs.run();
    save.setOnClickListener(
        x -> {
          final int chosenPort;
          try {
            chosenPort =
                automaticPort.isChecked()
                    ? c.getPortInt()
                    : com.deepseekharness.app.util.ConfigInput.port(port.getText().toString());
          } catch (IllegalArgumentException e) {
            port.setError(e.getMessage());
            port.requestFocus();
            return;
          }
          port.setError(null);
          com.deepseekharness.app.util.EnvironmentTaskGate.Lease saving =
              com.deepseekharness.app.util.EnvironmentTaskGate.tryAcquire(
                  com.deepseekharness.app.util.UiText.text("保存配置"));
          if (saving == null) {
            toast(
                com.deepseekharness.app.util.UiText.format(
                    "正在%s，完成后再保存配置",
                    com.deepseekharness.app.util.EnvironmentTaskGate.activeKind()));
            return;
          }
          try {
            saving.run(
                () -> {
                  c.setWebPort(automaticPort.isChecked() ? "auto" : "fixed", chosenPort);
                  c.setCheckUpdate(checkUpdate.isChecked());
                  c.setDesktopMode(desktop.isChecked());
                  if (false) c.setGeckoCore(gecko.isChecked());
                  c.setProroot(proroot.isChecked());
                  c.setProrootStaticLoader(staticLoader.isChecked());
                  c.setProotSeccompDisabled(noSeccomp.isChecked());
                  c.setDnsMode(
                      dns.getCheckedRadioButtonId() == R.id.dns_ipv4
                          ? "ipv4"
                          : dns.getCheckedRadioButtonId() == R.id.dns_native ? "native" : "auto");
                  c.setLanMode(lan.isChecked());
                  boolean overlayEnabled = overlay.isChecked();
                  setPref(ctx, "overlay_stream", overlayEnabled);
                  // The settings switch is also the lifecycle switch for the
                  // WindowManager overlay.  Previously only the preference changed;
                  // an already visible bar stayed alive after disabling and a newly
                  // enabled bar did not receive the refreshed style until a later
                  // process event, which looked like the control did nothing.
                  if (!overlayEnabled) OverlayController.teardown(ctx.getApplicationContext());
                  else if (OverlayController.permitted(ctx))
                    OverlayController.applyStyleNow(ctx.getApplicationContext());
                  boolean lanApplied = applyLanMode(ctx, lan.isChecked());
                  int lanMessage =
                      lanSettingsMessage(lan.isChecked(), c.hasLanPassword(), lanApplied);
                  if (lanMessage != 0) Toast.makeText(ctx, lanMessage, Toast.LENGTH_LONG).show();
                  if (lan.isChecked() && getActivity() instanceof MainActivity)
                    ((MainActivity) getActivity()).requestLocalNetwork();
                  Toast.makeText(
                          ctx,
                          com.deepseekharness.app.util.UiText.text(
                              "已保存；网页显示选项重新进入对话生效，端口与运行时需重启 Web"),
                          Toast.LENGTH_LONG)
                      .show();
                  if (overlay.isChecked() && !OverlayController.permitted(ctx))
                    openOverlayPermission();
                  return null;
                });
            savedDraft = storedDraft(c);
            renderDraft();
          } catch (Exception e) {
            toast(
                com.deepseekharness.app.util.UiText.format(
                    "配置保存未完成：%s",
                    com.deepseekharness.app.util.SensitiveData.redact(String.valueOf(e))));
          } finally {
            saving.close();
          }
        });

    // 详情窗格足够宽时两列；按实际宽度判断，分屏/双栏/旋转都适用。
    View columns = v.findViewById(R.id.config_columns);
    columns.addOnLayoutChangeListener(
        (view, l, t, r, b, ol, ot, orr, ob) -> {
          if (r - l != orr - ol) view.post(this::applyColumns);
        });
    // 页尾技术说明（B3）：运行方式 / 端口 / DNS 与配置存放位置；展开后才创建明细。
    ConfigStore techConfig = new ConfigStore(requireContext());
    String runtimeMode = techConfig.isProroot() ? "proroot" : "proot";
    String portMode =
        techConfig.getRequestedWebPort() > 0
            ? String.valueOf(techConfig.getRequestedWebPort())
            : com.deepseekharness.app.util.UiText.text("自动");
    String dnsMode =
        "ipv4".equals(techConfig.getDnsMode())
            ? "IPv4"
            : "native".equals(techConfig.getDnsMode())
                ? com.deepseekharness.app.util.UiText.text("原生")
                : com.deepseekharness.app.util.UiText.text("自动");
    TechNote.Model tech = new TechNote.Model();
    tech.key = "config-tech";
    tech.detail =
        com.deepseekharness.app.util.UiText.format(
            "运行方式：%s · 端口：%s\nDNS：%s\n配置保存在应用私有目录，本机 API Key 默认不参与导出。",
            runtimeMode, portMode, dnsMode);
    TechNote.attach((LinearLayout) v.findViewById(R.id.config_column_end), tech, disclosure, null);
    return v;
  }

  @Override
  public void onViewStateRestored(@Nullable Bundle savedInstanceState) {
    super.onViewStateRestored(savedInstanceState);
    // 系统恢复的开关/输入可能晚于 onCreateView，重新渲染一次派生文案与未保存数。
    renderPort();
    renderRuntimeDescription();
    if (root != null) {
      ConfigStore c = new ConfigStore(requireContext());
      renderLanPassword(c.hasLanPassword(), false);
    }
    renderDraft();
  }

  /** 标题列（含副文案）点按时切换同一行的开关；开关的无障碍描述同步为标题 + 副文案。 */
  private void bindRowToggle(View root, int textColumn, CompoundButton target) {
    View column = root.findViewById(textColumn);
    column.setOnClickListener(
        x -> {
          if (target.isEnabled()) target.toggle();
        });
    describe(column, target);
  }

  private static void describe(View column, CompoundButton target) {
    if (!(column instanceof ViewGroup)) return;
    StringBuilder text = new StringBuilder();
    ViewGroup group = (ViewGroup) column;
    for (int i = 0; i < group.getChildCount(); i++) {
      View child = group.getChildAt(i);
      if (child instanceof TextView
          && child.getVisibility() == View.VISIBLE
          && ((TextView) child).getText().length() > 0) {
        if (text.length() > 0) text.append(UiText.text("，"));
        text.append(((TextView) child).getText());
      }
    }
    target.setContentDescription(text.toString());
  }

  /** 无障碍描述用的分句连接；分隔符走现有已翻译的「，」。 */
  private static String join(CharSequence... parts) {
    StringBuilder text = new StringBuilder();
    for (CharSequence part : parts) {
      if (part == null || part.length() == 0) continue;
      if (text.length() > 0) text.append(UiText.text("，"));
      text.append(part);
    }
    return text.toString();
  }

  private void redescribe(int textColumn, int switchId) {
    if (root == null) return;
    describe(root.findViewById(textColumn), root.findViewById(switchId));
  }

  /** 自动端口副文案与固定端口行显隐。 */
  private void renderPort() {
    if (root == null) return;
    CompoundButton automatic = root.findViewById(R.id.config_automatic_port);
    TextView hint = root.findViewById(R.id.config_port_hint);
    View row = root.findViewById(R.id.config_port_row);
    String saved =
        savedDraft != null ? savedDraft.port : new ConfigStore(requireContext()).getPort();
    if (automatic.isChecked()) {
      hint.setText(UiText.format("首选 %s，占用时自动换用", saved));
      hint.setVisibility(View.VISIBLE);
      row.setVisibility(View.GONE);
    } else {
      hint.setText("");
      hint.setVisibility(View.GONE);
      row.setVisibility(View.VISIBLE);
    }
    redescribe(R.id.config_automatic_port_text, R.id.config_automatic_port);
  }

  private void renderRuntimeDescription() {
    if (root == null) return;
    DshaSelectView runtime = root.findViewById(R.id.config_runtime_choice);
    Object selected = runtime.getSelectedItem();
    root.findViewById(R.id.config_runtime_row)
        .setContentDescription(
            join(UiText.text("运行方式"), selected == null ? "" : String.valueOf(selected)));
  }

  /** 局域网副文案、设密码按钮与开启后的未加密提示。{@code saving} 时显示保存中。 */
  private void renderLanPassword(boolean hasPassword, boolean saving) {
    if (root == null) return;
    boolean enabled = ((CompoundButton) root.findViewById(R.id.config_lan_mode)).isChecked();
    TextView status = root.findViewById(R.id.config_lan_password_status);
    if (saving) {
      status.setText(R.string.lan_password_saving);
      status.setTextColor(requireContext().getColor(R.color.shell_text_secondary));
    } else {
      status.setText(
          hasPassword
              ? UiText.choose("已设密码 · 用户名 dsha", "Password set · user dsha")
              : UiText.choose("未设密码 · 用户名 dsha", "No password · user dsha"));
      status.setTextColor(
          requireContext()
              .getColor(
                  !hasPassword && enabled ? R.color.shell_warn : R.color.shell_text_secondary));
    }
    ((TextView) root.findViewById(R.id.config_lan_password))
        .setText(
            hasPassword ? UiText.choose("改密码", "Change") : UiText.choose("设密码", "Set password"));
    TextView hint = root.findViewById(R.id.config_lan_hint);
    hint.setVisibility(enabled ? View.VISIBLE : View.GONE);
    String unencrypted = getString(R.string.ui_lan_unencrypted);
    boolean remembered =
        hasPassword
            && requireContext()
                .getSharedPreferences(
                    com.deepseekharness.app.util.Constants.PREFS, Context.MODE_PRIVATE)
                .getBoolean(com.deepseekharness.app.util.Constants.KEY_LAN_REMEMBER, false);
    hint.setText(
        !hasPassword
            ? UiText.format(
                "%s %s",
                UiText.choose("未设密码时监听不会启动。", "Without a password the listener won't start."),
                unencrypted)
            : remembered
                ? UiText.format(
                    "%s %s",
                    unencrypted,
                    UiText.choose(
                        "已记住登录设备：90 天内免密码；取消勾选或改密码即撤销全部配对。",
                        "Logged-in devices stay paired: no password for 90 days. Uncheck the option or change the password to revoke all pairings."))
                : UiText.format(
                    "%s %s",
                    unencrypted,
                    UiText.choose(
                        "未记住设备：每次打开浏览器都需用密码登录。",
                        "Devices are not remembered: each new browser session needs a password login.")));
    redescribe(R.id.config_lan_text, R.id.config_lan_mode);
  }

  private void renderCompatibility() {
    if (root == null) return;
    CompoundButton staticLoader = root.findViewById(R.id.config_static_loader);
    CompoundButton noSeccomp = root.findViewById(R.id.config_no_seccomp);
    View body = root.findViewById(R.id.config_adv_body);
    boolean open = body.getVisibility() == View.VISIBLE;
    boolean changed = !staticLoader.isChecked() || noSeccomp.isChecked();
    root.findViewById(R.id.config_adv_badge).setVisibility(changed ? View.VISIBLE : View.GONE);
    root.findViewById(R.id.config_adv_chevron).setRotation(open ? 90f : 0f);
    String summary =
        UiText.format(
            "静态加载器 %s · seccomp 加速 %s",
            staticLoader.isChecked() ? UiText.text("开") : UiText.text("关"),
            noSeccomp.isChecked() ? UiText.text("已禁用") : UiText.text("开"));
    ((TextView) root.findViewById(R.id.config_adv_summary)).setText(summary);
    View header = root.findViewById(R.id.config_adv_header);
    header.setContentDescription(
        changed
            ? join(getString(R.string.ui2_runtime_compat), summary, UiText.choose("已改", "Changed"))
            : join(getString(R.string.ui2_runtime_compat), summary));
    androidx.core.view.ViewCompat.setStateDescription(
        header, open ? UiText.choose("已展开", "Expanded") : UiText.choose("已收起", "Collapsed"));
  }

  private void renderOverlayStatus() {
    if (root == null) return;
    Context ctx = requireContext();
    boolean on = ((CompoundButton) root.findViewById(R.id.config_overlay_stream)).isChecked();
    TextView status = root.findViewById(R.id.config_overlay_status);
    boolean needsPermission = on && !OverlayController.permitted(ctx);
    status.setVisibility(needsPermission ? View.VISIBLE : View.GONE);
    status.setText(
        needsPermission
            ? UiText.choose("保存后需授予悬浮窗权限", "Grant overlay permission after saving")
            : "");
    redescribe(R.id.config_overlay_text, R.id.config_overlay_stream);
  }

  /** 端口校验错误；自动端口时不校验输入框。 */
  @Nullable
  private String portError() {
    if (root == null) return null;
    if (((CompoundButton) root.findViewById(R.id.config_automatic_port)).isChecked()) return null;
    try {
      com.deepseekharness.app.util.ConfigInput.port(
          ((EditText) root.findViewById(R.id.config_port)).getText().toString());
      return null;
    } catch (IllegalArgumentException invalid) {
      return invalid.getMessage();
    }
  }

  private ConfigDraft storedDraft(ConfigStore c) {
    return new ConfigDraft(
        c.isProroot(),
        "auto".equals(c.getWebPortMode()),
        c.getPort(),
        c.getDnsMode(),
        c.isLanMode(),
        c.isProrootStaticLoader(),
        c.isProotSeccompDisabled(),
        c.isDesktopMode(),
        c.isCheckUpdate(),
        pref(requireContext(), "overlay_stream", false));
  }

  @Nullable
  private ConfigDraft currentDraft() {
    if (root == null) return null;
    int dns =
        ((android.widget.RadioGroup) root.findViewById(R.id.config_dns_mode))
            .getCheckedRadioButtonId();
    return new ConfigDraft(
        checked(R.id.config_proroot),
        checked(R.id.config_automatic_port),
        ((EditText) root.findViewById(R.id.config_port)).getText().toString(),
        dns == R.id.dns_ipv4 ? "ipv4" : dns == R.id.dns_native ? "native" : "auto",
        checked(R.id.config_lan_mode),
        checked(R.id.config_static_loader),
        checked(R.id.config_no_seccomp),
        checked(R.id.config_desktop_mode),
        checked(R.id.config_check_update),
        checked(R.id.config_overlay_stream));
  }

  private boolean checked(int id) {
    return ((CompoundButton) root.findViewById(id)).isChecked();
  }

  /** 保存条状态：端口错误 > 未保存数 > 已是最新；同时刷新折叠摘要与悬浮条提示。 */
  private void renderDraft() {
    if (root == null) return;
    renderCompatibility();
    renderOverlayStatus();
    ConfigDraft current = currentDraft();
    int changes = current == null ? 0 : current.changesFrom(savedDraft);
    String error = portError();
    TextView status = root.findViewById(R.id.config_save_status);
    View undo = root.findViewById(R.id.config_undo);
    if (error != null) {
      // 错误态：文字与颜色都走 120–150ms 过渡，不再瞬切（审计 D-03）。
      UiMotion.crossFadeTextColor(status, requireContext().getColor(R.color.shell_bad));
      UiMotion.crossFadeText(status, UiText.choose("端口无效，修正后才能保存", "Invalid port; fix it to save"));
      undo.setVisibility(changes > 0 ? View.VISIBLE : View.GONE);
      return;
    }
    UiMotion.crossFadeTextColor(status, requireContext().getColor(R.color.shell_text_secondary));
    if (changes > 0) {
      android.text.SpannableStringBuilder text = new android.text.SpannableStringBuilder();
      String count = UiText.format("%d 项未保存", changes);
      text.append(count);
      text.setSpan(
          new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
          0,
          count.length(),
          android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      text.setSpan(
          new android.text.style.ForegroundColorSpan(requireContext().getColor(R.color.shell_text)),
          0,
          count.length(),
          android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      text.append("  ")
          .append(UiText.choose("端口与运行时需重启 Web", "Port and runtime apply after restarting Web"));
      UiMotion.crossFadeText(status, text);
      undo.setVisibility(View.VISIBLE);
    } else {
      UiMotion.crossFadeText(status, UiText.choose("配置已是最新", "Settings are up to date"));
      undo.setVisibility(View.GONE);
    }
  }

  private void restoreDraft(@Nullable ConfigDraft d) {
    if (root == null || d == null) return;
    DshaSelectView runtime = root.findViewById(R.id.config_runtime_choice);
    runtime.setSelection(d.proroot ? 1 : 0);
    ((CompoundButton) root.findViewById(R.id.config_proroot)).setChecked(d.proroot);
    ((CompoundButton) root.findViewById(R.id.config_automatic_port)).setChecked(d.automaticPort);
    EditText port = root.findViewById(R.id.config_port);
    port.setText(d.port);
    port.setError(null);
    ((android.widget.RadioGroup) root.findViewById(R.id.config_dns_mode))
        .check(
            "ipv4".equals(d.dnsMode)
                ? R.id.dns_ipv4
                : "native".equals(d.dnsMode) ? R.id.dns_native : R.id.dns_auto);
    ((CompoundButton) root.findViewById(R.id.config_lan_mode)).setChecked(d.lan);
    ((CompoundButton) root.findViewById(R.id.config_static_loader)).setChecked(d.staticLoader);
    ((CompoundButton) root.findViewById(R.id.config_no_seccomp)).setChecked(d.seccompDisabled);
    ((CompoundButton) root.findViewById(R.id.config_desktop_mode)).setChecked(d.desktop);
    ((CompoundButton) root.findViewById(R.id.config_check_update)).setChecked(d.checkUpdate);
    ((CompoundButton) root.findViewById(R.id.config_overlay_stream)).setChecked(d.overlay);
    renderPort();
    renderRuntimeDescription();
    renderDraft();
  }

  /** 内容宽度 ≥ config_two_column_dp 时左右两列；超过最大内容宽度时两侧留白居中。 */
  private void applyColumns() {
    if (root == null) return;
    LinearLayout columns = root.findViewById(R.id.config_columns);
    View start = root.findViewById(R.id.config_column_start);
    View end = root.findViewById(R.id.config_column_end);
    float density = getResources().getDisplayMetrics().density;
    int width = columns.getWidth();
    if (width == 0) return;
    int widthDp = Math.round(width / density);
    boolean two = widthDp >= getResources().getInteger(R.integer.config_two_column_dp);
    int basePad = getResources().getDimensionPixelSize(R.dimen.config_page_pad_h);
    int maxContent =
        Math.round(getResources().getInteger(R.integer.config_max_content_dp) * density);
    int side = two ? Math.max(Math.round(28 * density), (width - maxContent) / 2) : basePad;
    if (columns.getPaddingStart() != side || columns.getPaddingEnd() != side)
      columns.setPaddingRelative(side, columns.getPaddingTop(), side, columns.getPaddingBottom());
    int orientation = two ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL;
    if (columns.getOrientation() == orientation) return;
    columns.setOrientation(orientation);
    int gap = getResources().getDimensionPixelSize(R.dimen.config_column_gap);
    LinearLayout.LayoutParams a = (LinearLayout.LayoutParams) start.getLayoutParams();
    LinearLayout.LayoutParams b = (LinearLayout.LayoutParams) end.getLayoutParams();
    a.width = two ? 0 : ViewGroup.LayoutParams.MATCH_PARENT;
    b.width = two ? 0 : ViewGroup.LayoutParams.MATCH_PARENT;
    a.weight = two ? 1f : 0f;
    b.weight = two ? 1f : 0f;
    a.setMarginEnd(two ? gap / 2 : 0);
    b.setMarginStart(two ? gap / 2 : 0);
    start.setLayoutParams(a);
    end.setLayoutParams(b);
  }

  @Override
  public void onResume() {
    super.onResume();
    renderPictureInPictureStatus();
    // Web 页内的“启动目标”插件可能已改写该值；回到本页时按宿主真实值重绘。
    renderEntryTarget();
  }

  /** 启动目标即时生效于下一次桌面图标启动；不保存其它字段，也不启动或停止 Web。 */
  private void bindEntryTarget(View root) {
    entryWeb = root.findViewById(R.id.config_entry_web);
    entryWeb.setText(
        com.deepseekharness.app.util.UiText.choose("从桌面图标直接进入 Web", "Open Web from the app icon"));
    TextView entryHint = root.findViewById(R.id.config_entry_web_hint);
    String entryDetail =
        com.deepseekharness.app.util.UiText.choose(
            "开启后点击桌面图标或常驻通知先显示加载页，Web 就绪即进入；在 Web 里返回到底会回到桌面。应用被系统回收后，离开前停在 Web 就回到 Web。环境需要维护或启动失败时仍进入主界面。也可在 Web 的「设置 → 启动目标」中修改；禁用 dsh-launch-target 插件不会改变这里的选择。",
            "When on, the app icon and the ongoing notification show a loading screen and open Web once it is ready; going back from the first Web page returns to the home screen. After the system reclaims the app, it returns to Web if you left from Web. Maintenance or startup failures still open the main screen. You can also change this in Web under Settings → Launch target; disabling the dsh-launch-target plugin keeps this choice.");
    // 行内只留行为摘要；系统回收、维护例外与插件说明展开后再创建。
    entryHint.setText(
        com.deepseekharness.app.util.UiText.choose(
            "开启后从图标直接进入 Web，返回回到桌面", "Open Web straight from the icon; Back returns to home"));
    entryDisclosure.key = "config-entry";
    entryDisclosure.detail = entryDetail;
    DisclosureCard.bind(entryHint, entryDisclosure, disclosure, null);
    entryWeb.setOnCheckedChangeListener(
        (button, enabled) -> {
          if (renderingEntryTarget) return;
          boolean saved =
              new ConfigStore(button.getContext())
                  .setEntryTarget(
                      enabled
                          ? com.deepseekharness.app.util.EntryTarget.WEB
                          : com.deepseekharness.app.util.EntryTarget.MAIN);
          if (!saved)
            Toast.makeText(
                    button.getContext(),
                    com.deepseekharness.app.util.UiText.choose(
                        "启动目标未能保存，请重试", "The launch target was not saved. Try again."),
                    Toast.LENGTH_SHORT)
                .show();
          renderEntryTarget();
        });
    renderEntryTarget();
  }

  private void renderEntryTarget() {
    Context ctx = getContext();
    if (ctx == null || entryWeb == null) return;
    renderingEntryTarget = true;
    entryWeb.setChecked(
        com.deepseekharness.app.util.EntryTarget.WEB.equals(new ConfigStore(ctx).getEntryTarget()));
    renderingEntryTarget = false;
  }

  @Override
  public void onDestroyView() {
    entryWeb = null;
    pictureSettings = null;
    pictureStatus = null;
    pictureEnabled = null;
    root = null;
    super.onDestroyView();
  }

  private void openPictureInPictureSettings() {
    Context ctx = getContext();
    if (ctx == null) return;
    if (!PictureInPictureActivity.supported(ctx)) {
      Toast.makeText(ctx, R.string.picture_in_picture_unsupported, Toast.LENGTH_LONG).show();
      return;
    }
    Uri app = Uri.parse("package:" + ctx.getPackageName());
    try {
      startActivity(new Intent(ACTION_PICTURE_IN_PICTURE_SETTINGS, app));
    } catch (RuntimeException unavailable) {
      try {
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app));
      } catch (RuntimeException ignored) {
        Toast.makeText(ctx, R.string.picture_in_picture_settings_unavailable, Toast.LENGTH_LONG)
            .show();
      }
    }
  }

  private void renderPictureInPictureStatus() {
    Context ctx = getContext();
    if (ctx == null || pictureSettings == null || pictureStatus == null) return;
    boolean supported = PictureInPictureActivity.supported(ctx);
    if (pictureEnabled != null) {
      renderingPictureInPicture = true;
      pictureEnabled.setChecked(new ConfigStore(ctx).isPictureInPictureEnabled());
      pictureEnabled.setEnabled(supported);
      renderingPictureInPicture = false;
    }
    pictureSettings.setEnabled(supported);
    pictureSettings.setAlpha(supported ? 1f : 0.55f);
    boolean enabled = new ConfigStore(ctx).isPictureInPictureEnabled();
    boolean allowed = supported && enabled && PictureInPictureActivity.allowed(ctx);
    // 行内只显示短状态；完整说明（原有已翻译资源）交给开关的无障碍描述。
    pictureStatus.setText(
        !supported
            ? UiText.choose("设备不支持", "Not supported")
            : !enabled
                ? UiText.text("已关闭")
                : allowed
                    ? UiText.choose("系统已允许", "Allowed by system")
                    : UiText.choose("系统已关闭小窗", "Blocked by system"));
    pictureStatus.setTextColor(
        ctx.getColor(
            supported && enabled && !allowed ? R.color.shell_warn : R.color.shell_text_secondary));
    if (pictureEnabled != null)
      pictureEnabled.setContentDescription(
          join(
              getString(R.string.picture_in_picture_enable),
              getString(
                  !supported
                      ? R.string.picture_in_picture_unsupported
                      : !enabled
                          ? R.string.picture_in_picture_opted_out
                          : allowed
                              ? R.string.picture_in_picture_allowed
                              : R.string.picture_in_picture_disabled)));
  }

  private void openOverlayPermission() {
    try {
      startActivity(
          new Intent(
              Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
              Uri.parse("package:" + requireContext().getPackageName())));
    } catch (Exception e) {
      toast(com.deepseekharness.app.util.UiText.text("请授予悬浮窗权限"));
    }
  }

  private void showLanPasswordDialog(ConfigStore config, TextView status) {
    if (savingLanPassword.get()) {
      Toast.makeText(requireContext(), R.string.lan_password_saving, Toast.LENGTH_SHORT).show();
      return;
    }
    Context context = requireContext();
    LinearLayout fields = new LinearLayout(context);
    fields.setOrientation(LinearLayout.VERTICAL);
    int padding = (int) (20 * getResources().getDisplayMetrics().density);
    fields.setPadding(padding, 0, padding, 0);
    EditText password = new EditText(context);
    password.setHint(R.string.lan_password_new);
    password.setInputType(
        android.text.InputType.TYPE_CLASS_TEXT
            | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
    password.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
    EditText confirmation = new EditText(context);
    confirmation.setHint(R.string.lan_password_confirm);
    confirmation.setInputType(
        android.text.InputType.TYPE_CLASS_TEXT
            | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
    confirmation.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
    fields.addView(password);
    fields.addView(confirmation);
    // Remembered pairing opt-in (default off): when checked, every device
    // that logs in with the password stays paired for 90 days, across dsh
    // restarts, until unchecked or the password changes (both revoke all).
    // The session cookie itself stays 12h and generation-bound either way.
    android.widget.CheckBox remember = new android.widget.CheckBox(context);
    remember.setText(
        UiText.choose(
            "记住用密码登录的设备（90 天内免密码，可随时撤销）",
            "Remember devices that log in with the password (no password for 90 days; revocable anytime)"));
    remember.setChecked(config.isLanRememberDevices());
    fields.addView(remember);
    // The prompt must stay visible next to the fields: setMessage would be
    // hidden by setView on the same dialog, so it becomes the header instead.
    var dialog =
        new DshaDialogBuilder(context)
            .setTitle(R.string.lan_password_button)
            .setView(
                LanAccessDialogs.headerBody(
                    context, getString(R.string.lan_password_prompt), fields))
            .setNegativeButton(R.string.lan_password_cancel, null)
            .setPositiveButton(R.string.lan_password_save, null)
            .create();
    dialog.show();
    dialog
        .getButton(android.content.DialogInterface.BUTTON_POSITIVE)
        .setOnClickListener(
            ignored -> {
              String value = password.getText().toString();
              if (!com.deepseekharness.app.util.LanPassword.validPassword(value)
                  || !value.equals(confirmation.getText().toString())) {
                confirmation.setError(getString(R.string.lan_password_invalid));
                return;
              }
              if (!savingLanPassword.compareAndSet(false, true)) return;
              boolean rememberDevices = remember.isChecked();
              password.setText("");
              confirmation.setText("");
              dialog.dismiss();
              renderLanPassword(config.hasLanPassword(), true);
              Context app = context.getApplicationContext();
              new Thread(
                      () -> {
                        boolean saved = false;
                        try {
                          config.setLanPassword(value);
                          config.setLanRememberDevices(rememberDevices);
                          saved = true;
                        } catch (RuntimeException ignoredFailure) {
                          // Do not log exception details: the input is a secret.
                        }
                        final boolean success = saved;
                        new android.os.Handler(android.os.Looper.getMainLooper())
                            .post(
                                () -> {
                                  boolean enabled = config.isLanMode();
                                  boolean applied = success && applyLanMode(app, enabled);
                                  savingLanPassword.set(false);
                                  if (!isAdded() || getView() == null) return;
                                  renderLanPassword(config.hasLanPassword(), false);
                                  int message = lanPasswordSavedMessage(success, enabled, applied);
                                  Toast.makeText(app, message, Toast.LENGTH_LONG).show();
                                });
                      },
                      "dsha-lan-password")
                  .start();
            });
  }

  /** Access-policy row: global policy plus per-interface exceptions, with inheritance shown. */
  private void renderLanAccess(ConfigStore config) {
    if (root == null) return;
    TextView summary = root.findViewById(R.id.config_lan_access_summary);
    boolean open = config.lanPolicy() == com.deepseekharness.app.util.LanMode.OPEN;
    java.util.List<String> parts = new java.util.ArrayList<>();
    parts.add(
        open
            ? UiText.choose("全局：所有接口免密码", "Global: open on all interfaces")
            : UiText.choose("全局：需密码", "Global: password required"));
    for (java.util.Map.Entry<String, com.deepseekharness.app.util.LanMode> entry :
        config.lanIfaceModes().entrySet()) {
      String mode =
          entry.getValue() == com.deepseekharness.app.util.LanMode.OPEN
              ? UiText.choose("免密码", "open")
              : entry.getValue() == com.deepseekharness.app.util.LanMode.PASSWORD
                  ? UiText.choose("需密码", "password")
                  : UiText.choose("关闭", "off");
      parts.add(entry.getKey() + UiText.choose("：", ": ") + mode);
    }
    summary.setText(android.text.TextUtils.join(" · ", parts));
  }

  /** First level: global policy plus one row per known interface name. */
  private void showLanAccessDialog(ConfigStore config) {
    if (!isAdded()) return;
    Context context = requireContext();
    java.util.Map<String, java.util.List<String>> byName = lanInterfaceNames();
    java.util.Map<String, com.deepseekharness.app.util.LanMode> exceptions = config.lanIfaceModes();
    java.util.List<String> names = new java.util.ArrayList<>(exceptions.keySet());
    for (String name : byName.keySet()) if (!names.contains(name)) names.add(name);
    java.util.Collections.sort(names);
    boolean open = config.lanPolicy() == com.deepseekharness.app.util.LanMode.OPEN;
    java.util.List<String> items = new java.util.ArrayList<>();
    items.add(
        open
            ? UiText.choose("全局策略：所有接口免密码", "Global policy: open on all interfaces")
            : UiText.choose("全局策略：需密码", "Global policy: password required"));
    for (String name : names) {
      com.deepseekharness.app.util.LanMode mode = exceptions.get(name);
      String addresses = String.join(", ", byName.getOrDefault(name, java.util.List.of()));
      items.add(
          name
              + (addresses.isEmpty() ? "" : " (" + addresses + ")")
              + UiText.choose("：", ": ")
              + (mode == null
                  ? UiText.format(
                      UiText.choose("继承（当前%1$s）", "inherit (currently %1$s)"),
                      UiText.choose(open ? "免密码" : "需密码", open ? "open" : "password"))
                  : mode == com.deepseekharness.app.util.LanMode.OPEN
                      ? UiText.choose("免密码（例外）", "open (exception)")
                      : mode == com.deepseekharness.app.util.LanMode.PASSWORD
                          ? UiText.choose("需密码（例外）", "password (exception)")
                          : UiText.choose("关闭（例外）", "off (exception)")));
    }
    // Explanation and rows share one custom view: setMessage would hide the
    // setItems list on the same dialog, leaving only message + Cancel visible.
    LanAccessDialogs.showList(
        context,
        UiText.choose("按接口的访问策略", "Per-interface access policy"),
        UiText.choose(
            "主开关关闭则全部不监听。接口名相同的设备走同一条例外；新出现的接口自动沿用全局策略（包括已明确选择的免密码）。",
            "The master switch off disables everything. Same-named interfaces share one exception; newly appearing interfaces inherit the global policy automatically (including an expressly chosen open)."),
        items,
        null,
        null,
        (dialog, which) -> {
          if (!isAdded()) return;
          if (which == 0) showGlobalPolicyDialog(config);
          else showIfaceModeDialog(config, names.get(which - 1));
        },
        UiText.choose("关闭", "Close"));
  }

  /** Global policy choice; opening every interface requires explicit confirmation. */
  private void showGlobalPolicyDialog(ConfigStore config) {
    if (!isAdded()) return;
    Context context = requireContext();
    boolean open = config.lanPolicy() == com.deepseekharness.app.util.LanMode.OPEN;
    new DshaDialogBuilder(context)
        .setTitle(UiText.choose("全局策略", "Global policy"))
        .setSingleChoiceItems(
            new String[] {
              UiText.choose("需密码", "Password required"),
              UiText.choose("所有接口免密码", "Open on all interfaces")
            },
            open ? 1 : 0,
            (dialog, which) -> {
              if (!isAdded()) return;
              if (which == 1 && !open) {
                dialog.dismiss();
                confirmOpenEverywhere(config, null);
                return;
              }
              if (which == 0 && open)
                config.setLanPolicy(com.deepseekharness.app.util.LanMode.PASSWORD);
              dialog.dismiss();
              renderLanAccess(config);
            })
        .setNegativeButton(UiText.choose("完成", "Done"), null)
        .show();
  }

  /** Per-interface exception; opening one interface also requires explicit confirmation. */
  private void showIfaceModeDialog(ConfigStore config, String ifName) {
    if (!isAdded()) return;
    Context context = requireContext();
    boolean open = config.lanPolicy() == com.deepseekharness.app.util.LanMode.OPEN;
    com.deepseekharness.app.util.LanMode current = config.lanIfaceModes().get(ifName);
    int checked =
        current == null
            ? 0
            : current == com.deepseekharness.app.util.LanMode.OPEN
                ? 2
                : current == com.deepseekharness.app.util.LanMode.PASSWORD ? 1 : 3;
    java.util.List<String> ifNames =
        config.lanHostnames().getOrDefault(ifName, java.util.List.of());
    String namesLine =
        ifNames.isEmpty()
            ? UiText.choose("主机名：仅数字 IP", "Hostnames: numeric IPs only")
            : UiText.format(
                UiText.choose("主机名：%1$s", "Hostnames: %1$s"),
                android.text.TextUtils.join(", ", ifNames));
    // The hostname line and the radio rows share one custom view: setMessage
    // would hide the setSingleChoiceItems list on the same dialog, leaving
    // only the line plus Cancel visible.
    LanAccessDialogs.showSingleChoice(
        context,
        ifName,
        namesLine,
        java.util.Arrays.asList(
            UiText.format(
                UiText.choose("继承全局（当前%1$s）", "Inherit global (currently %1$s)"),
                UiText.choose(open ? "免密码" : "需密码", open ? "open" : "password")),
            UiText.choose("需密码", "Password required"),
            UiText.choose("免密码", "Open, no password"),
            UiText.choose("关闭此接口", "Off for this interface")),
        checked,
        UiText.choose("主机名…", "Hostnames…"),
        (dialog, which) -> {
          if (!isAdded()) return;
          dialog.dismiss();
          showIfaceHostnamesDialog(config, ifName);
        },
        (dialog, which) -> {
          if (!isAdded()) return;
          com.deepseekharness.app.util.LanMode mode =
              which == 1
                  ? com.deepseekharness.app.util.LanMode.PASSWORD
                  : which == 2
                      ? com.deepseekharness.app.util.LanMode.OPEN
                      : which == 3
                          ? com.deepseekharness.app.util.LanMode.OFF
                          : com.deepseekharness.app.util.LanMode.INHERIT;
          if (mode == com.deepseekharness.app.util.LanMode.OPEN
              && current != com.deepseekharness.app.util.LanMode.OPEN) {
            dialog.dismiss();
            confirmOpenEverywhere(config, ifName);
            return;
          }
          dialog.dismiss();
          config.setLanIfaceMode(ifName, mode);
          renderLanAccess(config);
        },
        UiText.choose("完成", "Done"));
  }

  /**
   * Operator-allowlisted hostnames for one interface (comma-separated).
   * Entries are normalized strictly (lowercase, single optional trailing
   * dot); invalid ones are rejected with their names, nothing is resolved
   * and nothing is inferred from past requests. Saving revokes sessions.
   */
  private void showIfaceHostnamesDialog(ConfigStore config, String ifName) {
    if (!isAdded()) return;
    Context context = requireContext();
    java.util.List<String> current =
        config.lanHostnames().getOrDefault(ifName, java.util.List.of());
    // The explanation and the field share one custom view: setView would
    // hide setMessage on the same dialog, losing the scope text.
    final LanAccessDialogs.SuggestShown[] shownRef = new LanAccessDialogs.SuggestShown[1];
    LanAccessDialogs.NameTap adopt =
        name -> {
          if (!isAdded() || shownRef[0] == null) return;
          com.deepseekharness.app.LanVpnNetworks.VpnInfo now = null;
          try {
            now = com.deepseekharness.app.LanVpnNetworks.current(context);
          } catch (RuntimeException unavailable) {
            now = null;
          }
          java.util.List<String> live = java.util.Collections.emptyList();
          if (now != null
              && now.network != null
              && now.ifName != null
              && now.ifName.equals(ifName)) {
            try {
              live =
                  com.deepseekharness.app.util.LanTailscaleNames.candidates(
                      com.deepseekharness.app.util.LanAddressPolicy.currentDiscovery().entries(),
                      now.ifName);
            } catch (RuntimeException unavailable) {
              live = java.util.Collections.emptyList();
            }
          }
          java.util.List<String> fresh =
              (now == null || now.network == null || live.isEmpty())
                  ? java.util.Collections.emptyList()
                  : com.deepseekharness.app.util.LanTailnetSuggester.peek(
                      ifName, live.get(0), now.network, System.currentTimeMillis());
          if (!fresh.contains(name)) {
            // Stale suggestion (swap/rename/TTL): never adopt it.
            android.widget.Toast.makeText(
                    context,
                    UiText.choose("建议已过期，请重新选择", "Suggestion expired, pick again"),
                    android.widget.Toast.LENGTH_SHORT)
                .show();
            probeTailscaleSuggestions(context, config, ifName, shownRef[0]);
            return;
          }
          java.util.List<String> parts = new java.util.ArrayList<>();
          for (String part : shownRef[0].input.getText().toString().split(",", -1)) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) parts.add(trimmed);
          }
          shownRef[0].input.setText(
              android.text.TextUtils.join(
                  ", ",
                  com.deepseekharness.app.util.LanTailscaleNames.union(
                      parts, java.util.Collections.singletonList(name))));
        };
    LanAccessDialogs.SuggestShown shown =
        LanAccessDialogs.showInputWithSuggestions(
            context,
            UiText.format(UiText.choose("接口 %1$s 的主机名", "Interface %1$s hostnames"), ifName),
            UiText.choose(
                "仅这些主机名可用于此接口（需带正确端口，如 oneplus15:3080）。比较只看小写与单一点结尾，不做 DNS 解析，不从请求中学习新名。不配置则只接受数字 IP。",
                "Only these hostnames work on this interface (with the correct port, e.g. oneplus15:3080). Comparison is lowercase plus an optional single trailing dot only; no DNS resolution, nothing learned from requests. Empty means numeric IPs only."),
            UiText.choose(
                "如 oneplus15, phone.tailnet.ts.net（逗号分隔，留空清除）",
                "e.g. oneplus15, phone.tailnet.ts.net (comma-separated, empty clears)"),
            android.text.TextUtils.join(", ", current),
            UiText.choose("保存", "Save"),
            persistedNames(config, ifName),
            servingAllowed(config, ifName),
            (dialog, raw) -> {
              if (!isAdded()) return;
              java.util.List<String> names = new java.util.ArrayList<>();
              java.util.List<String> bad = new java.util.ArrayList<>();
              for (String part : raw.split(",")) {
                String trimmed = part.trim();
                if (trimmed.isEmpty()) continue;
                String normalized =
                    com.deepseekharness.app.LanRequestOrigin.normalizeHostname(trimmed);
                if (normalized == null) bad.add(trimmed);
                else if (!names.contains(normalized)) names.add(normalized);
              }
              if (!bad.isEmpty()) {
                Toast.makeText(
                        context,
                        UiText.format(
                            UiText.choose("主机名无效，已拒绝：%1$s", "Invalid hostnames, rejected: %1$s"),
                            android.text.TextUtils.join(", ", bad)),
                        Toast.LENGTH_LONG)
                    .show();
                return;
              }
              java.util.Map<String, java.util.List<String>> table = config.lanHostnames();
              java.util.Map<String, java.util.List<String>> next =
                  new java.util.LinkedHashMap<>(table);
              if (names.isEmpty()) next.remove(ifName);
              else next.put(ifName, names);
              dialog.dismiss();
              config.setLanHostnames(next);
              renderLanAccess(config);
            },
            adopt,
            ifName,
            () -> liveIfaceModes(context),
            pair -> {
              if (!isAdded() || shownRef[0] == null || pair == null || pair.size() < 2) return;
              String fqdn = pair.get(0);
              com.deepseekharness.app.LanVpnNetworks.VpnInfo pairVpn = null;
              try {
                pairVpn = com.deepseekharness.app.LanVpnNetworks.current(context);
              } catch (RuntimeException unavailable) {
                pairVpn = null;
              }
              java.util.List<String> pairLive = java.util.Collections.emptyList();
              if (pairVpn != null
                  && pairVpn.network != null
                  && pairVpn.ifName != null
                  && pairVpn.ifName.equals(ifName)) {
                try {
                  pairLive =
                      com.deepseekharness.app.util.LanTailscaleNames.candidates(
                          com.deepseekharness.app.util.LanAddressPolicy.currentDiscovery()
                              .entries(),
                          pairVpn.ifName);
                } catch (RuntimeException unavailable) {
                  pairLive = java.util.Collections.emptyList();
                }
              }
              java.util.List<String> pairFresh =
                  (pairVpn == null || pairVpn.network == null || pairLive.isEmpty())
                      ? java.util.Collections.emptyList()
                      : com.deepseekharness.app.util.LanTailnetSuggester.peek(
                          ifName, pairLive.get(0), pairVpn.network, System.currentTimeMillis());
              if (fqdn == null || !pairFresh.contains(fqdn)) {
                android.widget.Toast.makeText(
                        context,
                        UiText.choose("建议已过期，请重新选择", "Suggestion expired, pick again"),
                        android.widget.Toast.LENGTH_SHORT)
                    .show();
                probeTailscaleSuggestions(context, config, ifName, shownRef[0]);
                return;
              }
              java.util.List<String> pairParts = new java.util.ArrayList<>();
              for (String part : shownRef[0].input.getText().toString().split(",", -1)) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) pairParts.add(trimmed);
              }
              shownRef[0].input.setText(
                  android.text.TextUtils.join(
                      ", ",
                      com.deepseekharness.app.util.LanTailscaleNames.union(pairParts, pair)));
            });
    shownRef[0] = shown;
    probeTailscaleSuggestions(context, config, ifName, shown);
  }

  /** Live effective serving mode per interface, from the bound run; empty when unbound. */
  private static java.util.Map<String, String> liveIfaceModes(Context context) {
    java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
    try {
      if (!com.deepseekharness.app.LanProxyService.isBound()) return out;
      long gen = HarnessController.get(context).getWebGeneration();
      java.util.Map<String, String> ifaces =
          com.deepseekharness.app.LanProxyService.boundInterfaces(gen);
      java.util.Map<String, String> modes =
          com.deepseekharness.app.LanProxyService.boundModes(gen);
      for (java.util.Map.Entry<String, String> entry : ifaces.entrySet()) {
        String mode = modes.get(entry.getKey());
        if (entry.getValue() != null && mode != null) out.put(entry.getValue(), mode);
      }
    } catch (RuntimeException unavailable) {
    }
    return out;
  }

  /** Persisted manual hostnames for one interface (the allowlist source of truth). */
  private static java.util.List<String> persistedNames(ConfigStore config, String ifName) {
    if (config == null || ifName == null) return java.util.Collections.emptyList();
    java.util.List<String> names = config.lanHostnames().get(ifName);
    return names == null ? java.util.Collections.emptyList() : names;
  }

  /** Whether the interface actually serves right now (master on, mode not OFF). */
  private static boolean servingAllowed(ConfigStore config, String ifName) {
    if (config == null || !config.isLanMode()) return false;
    com.deepseekharness.app.util.LanMode mode =
        config.lanIfaceModes().getOrDefault(ifName, com.deepseekharness.app.util.LanMode.INHERIT);
    if (mode == null) mode = com.deepseekharness.app.util.LanMode.INHERIT;
    return mode.resolve(config.lanPolicy()).serves();
  }

  /**
   * One-shot, UI-thread-initiated Tailscale self-name probe: cached entries
   * render immediately; otherwise a single background lookup runs (2s budget)
   * and refills only if the dialog is still open for the same interface on
   * the same VPN network with the address still current — a late answer
   * after a swap is dropped.
   */
  private void probeTailscaleSuggestions(
      Context context,
      ConfigStore config,
      String ifName,
      LanAccessDialogs.SuggestShown shown) {
    com.deepseekharness.app.LanVpnNetworks.VpnInfo vpn = null;
    try {
      vpn = com.deepseekharness.app.LanVpnNetworks.current(context);
    } catch (RuntimeException unavailable) {
      vpn = null;
    }
    if (vpn == null
        || vpn.network == null
        || vpn.ifName == null
        || !vpn.ifName.equals(ifName)
        || vpn.dnsServers.isEmpty()) return;
    final com.deepseekharness.app.LanVpnNetworks.VpnInfo active = vpn;
    java.util.List<String> ips;
    try {
      ips =
          com.deepseekharness.app.util.LanTailscaleNames.candidates(
              com.deepseekharness.app.util.LanAddressPolicy.currentDiscovery().entries(),
              active.ifName);
    } catch (RuntimeException unavailable) {
      return;
    }
    if (ips.isEmpty()) return;
    final String selfIp = ips.get(0);
    final Object selfNet = active.network;
    final long nowMs = System.currentTimeMillis();
    java.util.List<String> cached =
        com.deepseekharness.app.util.LanTailnetSuggester.peek(ifName, selfIp, selfNet, nowMs);
    if (!cached.isEmpty()) {
      shown.showNames(cached);
      return;
    }
    shown.showNames(null);
    new Thread(
            () -> {
              java.util.List<String> found;
              try {
                found =
                    com.deepseekharness.app.util.LanTailnetSuggester.probe(
                        selfIp,
                        active.dnsServers,
                        active.domains,
                        2000,
                        active.network::bindSocket);
              } catch (RuntimeException dropped) {
                found = java.util.Collections.emptyList();
              }
              // Adopt only while the probed network+address is still live;
              // otherwise the late answer is discarded and nothing is re-shown.
              final java.util.List<String> landed = found;
              new android.os.Handler(android.os.Looper.getMainLooper())
                  .post(
                      () -> {
                        if (!isAdded() || !shown.dialog.isShowing()) return;
                        com.deepseekharness.app.LanVpnNetworks.VpnInfo now = null;
                        try {
                          now = com.deepseekharness.app.LanVpnNetworks.current(context);
                        } catch (RuntimeException unavailable) {
                          now = null;
                        }
                        if (now == null
                            || now.network == null
                            || !now.network.equals(selfNet)) return;
                        java.util.List<String> live;
                        try {
                          live =
                              com.deepseekharness.app.util.LanTailscaleNames.candidates(
                                  com.deepseekharness.app.util.LanAddressPolicy.currentDiscovery()
                                      .entries(),
                                  active.ifName);
                        } catch (RuntimeException unavailable) {
                          return;
                        }
                        if (!live.contains(selfIp)) return;
                        com.deepseekharness.app.util.LanTailnetSuggester.adopt(
                            ifName,
                            selfIp,
                            landed,
                            System.currentTimeMillis(),
                            live,
                            selfNet);
                        shown.showNames(
                            com.deepseekharness.app.util.LanTailnetSuggester.peek(
                                ifName, selfIp, selfNet, System.currentTimeMillis()));
                      });
            },
            "dsha-lan-suggest")
        .start();
  }

  /**
   * Explicit confirmation before any passwordless exposure. Saving revokes
   * every LAN session at once, so previously issued cookies stop working.
   */
  private void confirmOpenEverywhere(ConfigStore config, String onlyIface) {
    if (!isAdded()) return;
    Context context = requireContext();
    String scope =
        onlyIface == null
            ? UiText.choose(
                "所有可达接口（Wi-Fi、VPN/组网、蜂窝数据/热点及将来出现的新接口，包括公网 IP）上的设备都将直接访问，无需密码。",
                "Devices reachable on any interface (Wi-Fi, VPN/mesh, cellular/hotspot and future interfaces, including public IPs) will have direct access without a password.")
            : UiText.format(
                UiText.choose(
                    "接口 %1$s 上的设备将直接访问，无需密码。",
                    "Devices on interface %1$s will have direct access without a password."),
                onlyIface);
    new DshaDialogBuilder(context)
        .setTitle(UiText.choose("确认为免密码开放？", "Confirm passwordless exposure?"))
        .setMessage(
            UiText.format(
                UiText.choose(
                    "%1$s\n\n按接口例外仍可收紧单个接口。密码仍需保留：作为备用登录、记住设备与撤销凭证；改密码或关选项会立即撤销全部会话。",
                    "%1$s\n\nPer-interface exceptions can still tighten single interfaces. A password stays configured as fallback login, device pairing and revocation anchor; changing it or turning options off revokes all sessions immediately."),
                scope))
        .setPositiveButton(
            UiText.choose("确认开放", "Confirm exposure"),
            (dialog, which) -> {
              if (!isAdded()) return;
              if (onlyIface == null) config.setLanPolicy(com.deepseekharness.app.util.LanMode.OPEN);
              else config.setLanIfaceMode(onlyIface, com.deepseekharness.app.util.LanMode.OPEN);
              renderLanAccess(config);
            })
        .setNegativeButton(android.R.string.cancel, null)
        .show();
  }

  /** Live interface names grouped with their current addresses; saved exceptions included. */
  private java.util.Map<String, java.util.List<String>> lanInterfaceNames() {
    java.util.Map<String, java.util.List<String>> byName = new java.util.LinkedHashMap<>();
    for (com.deepseekharness.app.util.LanAddressPolicy.Candidate candidate :
        com.deepseekharness.app.util.LanAddressPolicy.currentDiscovery().entries()) {
      if (candidate == null || candidate.interfaceName() == null) continue;
      java.util.List<String> addresses =
          byName.computeIfAbsent(candidate.interfaceName(), k -> new java.util.ArrayList<>());
      if (candidate.address() != null && !addresses.contains(candidate.address()))
        addresses.add(candidate.address());
    }
    return byName;
  }

  // Submission is not proof of a successful asynchronous bind. The Launch page
  // observes the actual listener and network state.
  static int lanSettingsMessage(boolean enabled, boolean hasPassword, boolean submitted) {
    if (!enabled) return submitted ? 0 : R.string.lan_apply_failed;
    if (!hasPassword) return R.string.lan_password_missing;
    return submitted ? R.string.lan_apply_check : R.string.lan_apply_failed;
  }

  static int lanPasswordSavedMessage(boolean saved, boolean enabled, boolean submitted) {
    if (!saved) return R.string.lan_password_failed;
    if (!submitted) return R.string.lan_password_listener_failed;
    return enabled ? R.string.lan_password_saved_check : R.string.lan_password_waiting;
  }

  /** Submit the desired state; successful submission does not mean binding succeeded. */
  private static boolean applyLanMode(Context context, boolean on) {
    try {
      if (!on) {
        com.deepseekharness.app.LanProxyService.stopLanListener();
        com.deepseekharness.app.HarnessService.refreshPowerMode(context);
        return true;
      }
      com.deepseekharness.app.HarnessService.ensureLanForeground(context);
      HarnessController hc = HarnessController.get(context);
      long gen = hc.getWebGeneration();
      if (gen <= 0 || !com.deepseekharness.app.LanProxyService.hasDshAuth(gen)) return true;
      com.deepseekharness.app.LanProxyService.start(
          hc.proot().getRootfsDir().getAbsolutePath(), context, hc.getWebPort(), gen);
      return true;
    } catch (RuntimeException failure) {
      return false;
    }
  }

  private void open(Fragment f) {
    // 设置双栏里留在右侧详情窗格；单栏或从启动页进入时仍整页推进。
    SettingsPanes.open(this, f, null);
  }

  private void showOverlayStyleDialog() {
    SettingsPanes.open(this, new OverlayFragment(), "config");
  }

  private void openRepo(Context ctx) {
    try {
      startActivity(
          new Intent(
              Intent.ACTION_VIEW,
              Uri.parse(com.deepseekharness.app.util.Constants.REPOSITORY_URL)));
    } catch (Exception e) {
      toast(com.deepseekharness.app.util.UiText.text("无法打开浏览器"));
    }
  }

  private boolean pref(Context ctx, String k, boolean def) {
    return ctx.getSharedPreferences(Constants.PREFS, Context.MODE_PRIVATE).getBoolean(k, def);
  }

  private void setPref(Context ctx, String k, boolean v) {
    ctx.getSharedPreferences(Constants.PREFS, Context.MODE_PRIVATE).edit().putBoolean(k, v).apply();
  }

  private void toast(String s) {
    Context context = getContext();
    if (context != null) Toast.makeText(context, s, Toast.LENGTH_SHORT).show();
  }

  private DshaSelectView bindChoice(
      View root,
      int id,
      String prompt,
      String[] labels,
      int selected,
      java.util.function.IntConsumer action) {
    DshaSelectView choice = root.findViewById(id);
    choice.setPrompt(prompt);
    android.widget.ArrayAdapter<String> adapter =
        new android.widget.ArrayAdapter<>(requireContext(), R.layout.item_config_value, labels);
    choice.setAdapter(adapter);
    choice.setSelection(selected);
    choice.setOnItemSelectedListener(
        new android.widget.AdapterView.OnItemSelectedListener() {
          public void onNothingSelected(android.widget.AdapterView<?> parent) {}

          public void onItemSelected(
              android.widget.AdapterView<?> parent, View view, int position, long item) {
            action.accept(position);
          }
        });
    return choice;
  }
}
