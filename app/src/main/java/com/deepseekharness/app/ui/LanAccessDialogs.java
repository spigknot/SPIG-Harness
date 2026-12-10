package com.deepseekharness.app.ui;

import androidx.appcompat.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.List;

/**
 * LAN settings dialogs with a visible explanation header plus selectable
 * rows. A plain {@code AlertDialog} shows either the message or the list —
 * never both — so {@code setMessage} combined with {@code setItems} /
 * {@code setSingleChoiceItems} silently hides every row (and {@code setView}
 * hides the message). These helpers put the explanation and the rows in one
 * custom view, so both stay visible and clickable. Callers dismiss explicitly,
 * preserving the existing validation-keep-open contract.
 */
final class LanAccessDialogs {
  private LanAccessDialogs() {}

  interface ItemClick {
    void onItem(AlertDialog dialog, int which);
  }

  interface InputSave {
    void onSave(AlertDialog dialog, String text);
  }

  /** Header text above an arbitrary body, in one scrollable-friendly column. */
  static LinearLayout headerBody(Context context, CharSequence header, View body) {
    LinearLayout root = new LinearLayout(context);
    root.setOrientation(LinearLayout.VERTICAL);
    int pad = Math.round(4 * context.getResources().getDisplayMetrics().density);
    if (header != null && header.length() > 0) {
      TextView explanation = new TextView(context);
      explanation.setText(header);
      explanation.setPadding(0, 0, 0, pad);
      root.addView(explanation);
    }
    if (body != null) root.addView(body);
    return root;
  }

  /**
   * Visible header plus plain clickable rows. Rows navigate or select
   * immediately (no draft), so the footer just closes: pass Close/Done,
   * never Cancel. Draft editing keeps showInput with Cancel + Save.
   */
  static AlertDialog showList(
      Context context,
      CharSequence title,
      CharSequence header,
      List<String> items,
      CharSequence neutral,
      DialogInterface.OnClickListener neutralListener,
      ItemClick onItem,
      CharSequence dismiss) {
    return showListInternal(
        context,
        title,
        header,
        items,
        -1,
        neutral,
        neutralListener,
        onItem,
        dismiss,
        android.R.layout.select_dialog_item);
  }

  /**
   * Visible header plus single-choice (radio) rows with a pre-checked one.
   * Rows apply on tap (no draft), so the footer just closes: pass Done/Close,
   * never Cancel.
   */
  static AlertDialog showSingleChoice(
      Context context,
      CharSequence title,
      CharSequence header,
      List<String> items,
      int checked,
      CharSequence neutral,
      DialogInterface.OnClickListener neutralListener,
      ItemClick onItem,
      CharSequence dismiss) {
    return showListInternal(
        context,
        title,
        header,
        items,
        checked,
        neutral,
        neutralListener,
        onItem,
        dismiss,
        android.R.layout.select_dialog_singlechoice);
  }

  private static AlertDialog showListInternal(
      Context context,
      CharSequence title,
      CharSequence header,
      List<String> items,
      int checked,
      CharSequence neutral,
      DialogInterface.OnClickListener neutralListener,
      ItemClick onItem,
      CharSequence dismiss,
      int rowLayout) {
    ListView list = new ListView(context);
    list.setId(android.R.id.list);
    ArrayAdapter<String> adapter =
        new ArrayAdapter<>(context, rowLayout, android.R.id.text1, items);
    list.setAdapter(adapter);
    if (checked >= 0) {
      list.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
      list.setItemChecked(checked, true);
    }
    final AlertDialog[] shown = new AlertDialog[1];
    list.setOnItemClickListener(
        (parent, view, position, id) -> {
          if (shown[0] != null) onItem.onItem(shown[0], position);
        });
    // Separate statements keep the DshaDialogBuilder static type, so its
    // setView/show overrides apply (chained parent-typed calls would bypass
    // the custom sizing). Behavior otherwise matches existing dialogs.
    DshaDialogBuilder builder = new DshaDialogBuilder(context);
    builder.setTitle(title);
    builder.setView(headerBody(context, header, list));
    builder.setNegativeButton(dismiss, null);
    if (neutral != null) builder.setNeutralButton(neutral, neutralListener);
    shown[0] = builder.show();
    return shown[0];
  }

  /** Holder for the header-plus-input dialog: caller reads the field on save. */
  static final class InputShown {
    final AlertDialog dialog;
    final EditText input;

    InputShown(AlertDialog dialog, EditText input) {
      this.dialog = dialog;
      this.input = input;
    }
  }

  /** One-tap adoption of a suggested name: appends to the field, never saves. */
  interface NameTap {
    void onAdopt(String name);
  }

  /** Current effective serving mode per interface name (e.g. OPEN), from the live run. */
  interface LiveModes {
    java.util.Map<String, String> currentIfaceModes();
  }

  /** One-tap approval of the exact discovered pair: fills the field, never saves. */
  interface PairTap {
    void onApprove(java.util.List<String> pair);
  }

  /** Holder for the hostname dialog: rows track the field as it is edited. */
  static final class SuggestShown {
    final AlertDialog dialog;
    final EditText input;
    final LinearLayout suggestions;
    final List<String> persisted;
    final boolean serving;
    final NameTap adopt;
    final String ifName;
    final LiveModes live;
    final PairTap onPair;
    List<String> lastNames;

    SuggestShown(
        AlertDialog dialog,
        EditText input,
        LinearLayout suggestions,
        List<String> persisted,
        boolean serving,
        NameTap adopt,
        String ifName,
        LiveModes live,
        PairTap onPair) {
      this.dialog = dialog;
      this.input = input;
      this.suggestions = suggestions;
      this.persisted = persisted;
      this.serving = serving;
      this.adopt = adopt;
      this.ifName = ifName;
      this.live = live;
      this.onPair = onPair;
      this.lastNames = new java.util.ArrayList<>();
    }

    /** Show probed names; later edits and taps re-render from this set. */
    void showNames(List<String> names) {
      lastNames =
          names == null
              ? null
              : java.util.Collections.unmodifiableList(
                  new java.util.ArrayList<>(names));
      refresh();
    }

    /** Re-render the box against the current field text. */
    void refresh() {
      java.util.List<String> field = new java.util.ArrayList<>();
      if (input.getText() != null) {
        for (String part : input.getText().toString().split(",", -1)) {
          String trimmed = part.trim();
          if (!trimmed.isEmpty()) field.add(trimmed);
        }
      }
      String liveMode = null;
      try {
        if (live != null) liveMode = live.currentIfaceModes().get(ifName);
      } catch (RuntimeException unavailable) {
        liveMode = null;
      }
      fillSuggestions(
          suggestions, lastNames, field, persisted, serving, liveMode, this::onTap);
      renderPairButton(field);
    }

    /** One-tap registration of the exact discovered pair (fills the field only). */
    private void renderPairButton(java.util.List<String> field) {
      if (lastNames == null || lastNames.size() < 2 || onPair == null) return;
      String fqdn = null;
      String shortName = null;
      for (String name : lastNames) {
        if (name == null) continue;
        String trimmed = name.trim();
        if (trimmed.isEmpty()) continue;
        if (trimmed.indexOf('.') >= 0 && fqdn == null) fqdn = trimmed;
        else if (trimmed.indexOf('.') < 0 && shortName == null) shortName = trimmed;
      }
      if (fqdn == null || shortName == null) return;
      com.deepseekharness.app.util.LanAutoIdentity.Approval pair =
          com.deepseekharness.app.util.LanAutoIdentity.approve(ifName, fqdn, shortName, null);
      if (pair == null) return;
      if (covered(pair.fqdn(), field) && covered(pair.shortName(), field)) return;
      Button row = new Button(suggestions.getContext());
      row.setText(
          com.deepseekharness.app.util.UiText.format(
              com.deepseekharness.app.util.UiText.choose(
                  "+ 批准本机名对：%1$s, %2$s", "+ Approve local pair: %1$s, %2$s"),
              pair.shortName(),
              pair.fqdn()));
      row.setAllCaps(false);
      final java.util.List<String> approved =
          java.util.Arrays.asList(pair.fqdn(), pair.shortName());
      row.setOnClickListener(ignored -> onApprove(approved));
      suggestions.addView(row, 0);
    }

    private boolean covered(String normalized, java.util.List<String> field) {
      for (String raw : field) {
        if (raw == null) continue;
        if (normalized.equals(
            com.deepseekharness.app.LanRequestOrigin.normalizeHostname(raw.trim()))) return true;
      }
      for (String raw : persisted) {
        if (raw == null) continue;
        if (normalized.equals(
            com.deepseekharness.app.LanRequestOrigin.normalizeHostname(raw.trim()))) return true;
      }
      return false;
    }

    private void onTap(String name) {
      adopt.onAdopt(name);
      refresh();
    }

    private void onApprove(java.util.List<String> pair) {
      onPair.onApprove(pair);
      refresh();
    }
  }

  /**
   * Visible header plus a suggestion box plus an {@link EditText}. Suggestion
   * rows are read-only: tapping adopts one name into the field (never saves),
   * manual edits re-render the rows, and saving and validation stay exactly
   * the {@code showInput} path.
   */
  static SuggestShown showInputWithSuggestions(
      Context context,
      CharSequence title,
      CharSequence header,
      CharSequence hint,
      String initial,
      CharSequence positive,
      List<String> persistedNames,
      boolean serving,
      InputSave onSave,
      NameTap onAdopt,
      String ifName,
      LiveModes live,
      PairTap onPair) {
    EditText input = new EditText(context);
    input.setHint(hint);
    input.setText(initial == null ? "" : initial);
    input.setMinLines(2);
    LinearLayout suggestions = new LinearLayout(context);
    suggestions.setOrientation(LinearLayout.VERTICAL);
    LinearLayout fields = new LinearLayout(context);
    fields.setOrientation(LinearLayout.VERTICAL);
    fields.addView(suggestions);
    fields.addView(input);
    DshaDialogBuilder builder = new DshaDialogBuilder(context);
    builder.setTitle(title);
    builder.setView(headerBody(context, header, fields));
    builder.setNegativeButton(android.R.string.cancel, null);
    builder.setPositiveButton(positive, null);
    AlertDialog shown = builder.create();
    shown.show();
    shown
        .getButton(DialogInterface.BUTTON_POSITIVE)
        .setOnClickListener(ignored -> onSave.onSave(shown, input.getText().toString()));
    SuggestShown holder =
        new SuggestShown(
            shown,
            input,
            suggestions,
            persistedNames == null
                ? java.util.Collections.emptyList()
                : java.util.Collections.unmodifiableList(
                    new java.util.ArrayList<>(persistedNames)),
            serving,
            onAdopt,
            ifName,
            live,
            onPair);
    input.addTextChangedListener(
        new android.text.TextWatcher() {
          @Override
          public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

          @Override
          public void onTextChanged(CharSequence s, int start, int before, int count) {}

          @Override
          public void afterTextChanged(android.text.Editable s) {
            if (holder.dialog.isShowing()) holder.refresh();
          }
        });
    return holder;
  }

  /**
   * Render one-tap suggestion rows, a searching line, or a none-found line.
   * Already-field names are never offered again: persisted ones render as
   * already-authorized (only when the interface actually serves), field-only
   * ones as added-pending-save, and saved-but-idle ones as such. Only fresh
   * names stay tappable.
   */
  static void fillSuggestions(
      LinearLayout box,
      List<String> names,
      List<String> fieldNames,
      List<String> persistedNames,
      boolean serving,
      String liveMode,
      NameTap onTap) {
    box.removeAllViews();
    Context context = box.getContext();
    if (names == null) {
      TextView searching = new TextView(context);
      searching.setText(
          com.deepseekharness.app.util.UiText.choose(
              "正在查找 VPN 检测到的本机名…", "Looking up VPN-detected local names…"));
      box.addView(searching);
      return;
    }
    if (names.isEmpty()) {
      TextView none = new TextView(context);
      none.setText(
          com.deepseekharness.app.util.UiText.choose(
              "未检测到 VPN 本机名，可手动填写。", "No VPN-detected local names; manual entry still works."));
      box.addView(none);
      return;
    }
    for (String name : names) {
      if (name == null) continue;
      com.deepseekharness.app.util.LanTailscaleNames.NameState state =
          com.deepseekharness.app.util.LanTailscaleNames.classify(
              name, persistedNames, fieldNames, serving);
      if (state
          == com.deepseekharness.app.util.LanTailscaleNames.NameState.AUTHORIZED) {
        // Faithful effective state, never a bare "released": live open names
        // serve directly, live password-gated names still require auth, and
        // anything not currently bound is merely saved.
        String suffix;
        if ("OPEN".equals(liveMode)) {
          suffix =
              com.deepseekharness.app.util.UiText.choose(
                  "（生效中，无密码）", " (active — no password)");
        } else if ("PASSWORD".equals(liveMode)) {
          suffix =
              com.deepseekharness.app.util.UiText.choose(
                  "（已保存，需要密码）", " (saved — password required)");
        } else {
          suffix =
              com.deepseekharness.app.util.UiText.choose(
                  "（已保存，等待服务启动）", " (saved — waiting for service)");
        }
        TextView done = new TextView(context);
        done.setText("✓ " + name + suffix);
        box.addView(done);
        continue;
      }
      if (state == com.deepseekharness.app.util.LanTailscaleNames.NameState.PENDING) {
        TextView added = new TextView(context);
        added.setText(
            com.deepseekharness.app.util.UiText.format(
                com.deepseekharness.app.util.UiText.choose(
                    "• %1$s（已添加，保存后生效）", "• %1$s (Added — save to apply)"),
                name));
        box.addView(added);
        continue;
      }
      if (state == com.deepseekharness.app.util.LanTailscaleNames.NameState.SAVED_IDLE) {
        TextView idle = new TextView(context);
        idle.setText(
            com.deepseekharness.app.util.UiText.format(
                com.deepseekharness.app.util.UiText.choose(
                    "✓ %1$s（已保存，暂不提供服务）", "✓ %1$s (saved — not serving now)"),
                name));
        box.addView(idle);
        continue;
      }
      Button row = new Button(context);
      row.setText("+ " + name);
      row.setAllCaps(false);
      final String tapped = name;
      row.setOnClickListener(ignored -> onTap.onAdopt(tapped));
      box.addView(row);
    }
  }

  /**
   * Visible header plus an {@link EditText}. Like the password dialog, the
   * positive button is wired manually after {@code create()} so a stock
   * auto-dismiss cannot close it: the callback decides, and failed
   * validation keeps the dialog open exactly like before.
   */
  static InputShown showInput(
      Context context,
      CharSequence title,
      CharSequence header,
      CharSequence hint,
      String initial,
      CharSequence positive,
      InputSave onSave) {
    EditText input = new EditText(context);
    input.setHint(hint);
    input.setText(initial == null ? "" : initial);
    input.setMinLines(2);
    DshaDialogBuilder builder = new DshaDialogBuilder(context);
    builder.setTitle(title);
    builder.setView(headerBody(context, header, input));
    builder.setNegativeButton(android.R.string.cancel, null);
    builder.setPositiveButton(positive, null);
    AlertDialog shown = builder.create();
    shown.show();
    shown
        .getButton(DialogInterface.BUTTON_POSITIVE)
        .setOnClickListener(ignored -> onSave.onSave(shown, input.getText().toString()));
    return new InputShown(shown, input);
  }
}
