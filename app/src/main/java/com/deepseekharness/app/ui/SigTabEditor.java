package com.deepseekharness.app.ui;

import android.app.Activity;
import android.widget.EditText;
import android.widget.LinearLayout;
import com.deepseekharness.app.util.RemoteClientTabs;
import com.deepseekharness.app.util.RemoteClientText;
import com.deepseekharness.app.util.RemoteOriginPolicy;
import java.util.function.Consumer;

/** 直接在当前宿主上编辑；取消对话框不切换页面。 */
final class SigTabEditor {
  private final Activity host;
  private final RemoteClientTabs tabs;
  private final Consumer<String> changed;

  private SigTabEditor(Activity host, Consumer<String> changed) {
    this.host = host;
    this.tabs = SigShell.load(host);
    this.changed = changed;
  }

  static void show(Activity host, String key, Consumer<String> changed) {
    SigTabEditor editor = new SigTabEditor(host, changed);
    int index = -1;
    if (key != null) {
      var list = editor.tabs.tabs();
      for (int i = 0; i < list.size(); i++) if (key.equals(list.get(i).url())) index = i;
      if (index < 0) return;
    }
    editor.open(index);
  }

  private int dp(int value) {
    return Math.round(value * host.getResources().getDisplayMetrics().density);
  }

  private void open(int index) {
    LinearLayout form = new LinearLayout(host);
    form.setOrientation(LinearLayout.VERTICAL);
    int pad = dp(24);
    form.setPadding(pad, dp(8), pad, 0);
    EditText name = new EditText(host);
    name.setHint(RemoteClientText.get("标签名", "Tab name"));
    name.setSingleLine(true);
    form.addView(name, new LinearLayout.LayoutParams(-1, -2));
    EditText address = new EditText(host);
    address.setHint(
        RemoteClientText.get("地址（例：192.168.1.50:3080）", "Address (e.g. 192.168.1.50:3080)"));
    address.setSingleLine(true);
    form.addView(address, new LinearLayout.LayoutParams(-1, -2));
    if (index >= 0) {
      RemoteClientTabs.Tab tab = tabs.tabs().get(index);
      name.setText(tab.label());
      address.setText(tab.url());
    }
    DshaDialogBuilder builder = new DshaDialogBuilder(host);
    builder.setTitle(
        RemoteClientText.get(
            index < 0 ? "添加远程标签" : "编辑远程标签", index < 0 ? "Add remote tab" : "Edit remote tab"));
    var scroll = new android.widget.ScrollView(host);
    scroll.addView(form);
    builder.setView(scroll);
    builder.setNegativeButton(android.R.string.cancel, null);
    builder.setPositiveButton(android.R.string.ok, null);
    if (index >= 0) builder.setNeutralButton(RemoteClientText.get("删除", "Remove"), null);
    androidx.appcompat.app.AlertDialog dialog = builder.create();
    dialog.show();
    dialog
        .getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
        .setOnClickListener(
            v -> {
              String title = name.getText().toString().trim();
              if (title.isEmpty()) {
                name.setError(RemoteClientText.get("请输入标签名", "Enter a tab name."));
                return;
              }
              String url = RemoteOriginPolicy.normalizeAddress(address.getText().toString());
              if (url == null) {
                address.setError(
                    RemoteClientText.get(
                        "用 HTTP/HTTPS 并注明端口（例：192.168.1.50:3080）。",
                        "Use HTTP/HTTPS with a port (e.g. 192.168.1.50:3080)."));
                return;
              }
              boolean ok = index < 0 ? tabs.add(title, url) : tabs.update(index, title, url);
              if (!ok) {
                address.setError(
                    RemoteClientText.get("地址无效或已存在", "Invalid or duplicated address."));
                return;
              }
              SigShell.save(host, tabs);
              dialog.dismiss();
              changed.accept(url);
            });
    if (index >= 0) {
      dialog
          .getButton(androidx.appcompat.app.AlertDialog.BUTTON_NEUTRAL)
          .setOnClickListener(
              v -> {
                tabs.remove(index);
                SigShell.save(host, tabs);
                dialog.dismiss();
                changed.accept(null);
              });
    }
  }

}
