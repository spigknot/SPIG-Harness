package com.deepseekharness.app.ui;

import androidx.appcompat.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.view.View;
import android.widget.ArrayAdapter;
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

  /** Visible header plus plain clickable rows. */
  static AlertDialog showList(
      Context context,
      CharSequence title,
      CharSequence header,
      List<String> items,
      CharSequence neutral,
      DialogInterface.OnClickListener neutralListener,
      ItemClick onItem) {
    return showListInternal(
        context,
        title,
        header,
        items,
        -1,
        neutral,
        neutralListener,
        onItem,
        android.R.layout.select_dialog_item);
  }

  /** Visible header plus single-choice (radio) rows with a pre-checked one. */
  static AlertDialog showSingleChoice(
      Context context,
      CharSequence title,
      CharSequence header,
      List<String> items,
      int checked,
      CharSequence neutral,
      DialogInterface.OnClickListener neutralListener,
      ItemClick onItem) {
    return showListInternal(
        context,
        title,
        header,
        items,
        checked,
        neutral,
        neutralListener,
        onItem,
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
    builder.setNegativeButton(android.R.string.cancel, null);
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
