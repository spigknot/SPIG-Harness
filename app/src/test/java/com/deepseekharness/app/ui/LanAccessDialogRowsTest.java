package com.deepseekharness.app.ui;

import static org.junit.Assert.*;

import androidx.appcompat.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import com.deepseekharness.app.R;
import com.deepseekharness.app.util.UiText;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowDialog;

/**
 * Regression test for the empty "Manage" dialog: {@code setMessage} combined
 * with {@code setItems}/{@code setSingleChoiceItems} on one AlertDialog shows
 * only the message plus Cancel (Android prioritizes the message), and
 * {@code setView} hides the message the same way. These tests drive the real
 * dialog builders and assert the rows are VISIBLE and clickable — with no LAN
 * state involved at all.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
@LooperMode(LooperMode.Mode.PAUSED)
public final class LanAccessDialogRowsTest {
  private Context themed;

  @Before
  public void setUp() {
    UiText.setLanguage("en");
    themed =
        new android.view.ContextThemeWrapper(
            RuntimeEnvironment.getApplication(), R.style.Theme_DeepseekHarness);
  }

  @After
  public void tearDown() {
    UiText.setLanguage("zh");
  }

  private static AlertDialog latest() {
    AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
    assertNotNull("a dialog must be shown", dialog);
    assertTrue("the dialog must be showing", dialog.isShowing());
    return dialog;
  }

  private static ListView requireList(AlertDialog dialog) {
    ListView list = dialog.findViewById(android.R.id.list);
    assertNotNull("the option list must exist in the shown dialog", list);
    assertEquals(
        "the option list must be visible, not swallowed by the message",
        View.VISIBLE,
        list.getVisibility());
    assertNotNull(list.getAdapter());
    return list;
  }

  private static String headerText(ListView list) {
    // The helper lays out header first, list second: no R id needed.
    assertTrue("the list must live in the helper column", list.getParent() instanceof ViewGroup);
    ViewGroup column = (ViewGroup) list.getParent();
    assertTrue(
        "the explanation header must be the first row", column.getChildAt(0) instanceof TextView);
    return ((TextView) column.getChildAt(0)).getText().toString();
  }

  private static String inputHeaderText(EditText input) {
    assertTrue(input.getParent() instanceof ViewGroup);
    ViewGroup column = (ViewGroup) input.getParent();
    assertTrue(column.getChildAt(0) instanceof TextView);
    return ((TextView) column.getChildAt(0)).getText().toString();
  }

  private static View rowView(ListView list, int position) {
    return list.getAdapter().getView(position, null, list);
  }

  @Test
  public void accessListShowsExplanationAndClickableRowsWithLanOff() {
    // No LAN state is touched anywhere here: the dialog is pure UI over data.
    AtomicInteger clicked = new AtomicInteger(-1);
    List<String> items =
        Arrays.asList(
            "Global policy: password required",
            "tun0 (100.114.88.45): inherit (currently password)");
    LanAccessDialogs.showList(
        themed,
        "Per-interface access policy",
        "The master switch off disables everything.",
        items,
        null,
        null,
        (dialog, which) -> clicked.set(which),
        "Close");
    AlertDialog dialog = latest();
    ListView list = requireList(dialog);
    // The explanation that used to hide the rows must be visible too.
    assertTrue(headerText(list).contains("master switch off"));
    assertEquals(2, list.getAdapter().getCount());
    assertTrue(
        ((TextView) rowView(list, 0).findViewById(android.R.id.text1))
            .getText()
            .toString()
            .contains("Global policy"));
    assertTrue(
        ((TextView) rowView(list, 1).findViewById(android.R.id.text1))
            .getText()
            .toString()
            .contains("tun0"));
    list.performItemClick(rowView(list, 1), 1, list.getAdapter().getItemId(1));
    assertEquals("tapping a row must report its exact index", 1, clicked.get());
    assertTrue("the caller dismisses explicitly; the helper must not", dialog.isShowing());
    dialog.dismiss();
  }

  @Test
  public void singleChoiceShowsCheckedRowAndNeutralAction() {
    AtomicInteger clicked = new AtomicInteger(-1);
    AtomicInteger neutral = new AtomicInteger(0);
    List<String> items =
        Arrays.asList(
            "Inherit global (currently password)",
            "Password required",
            "Open, no password",
            "Off for this interface");
    LanAccessDialogs.showSingleChoice(
        themed,
        "tun0",
        "Hostnames: numeric IPs only",
        items,
        2,
        "Hostnames…",
        (dialog, which) -> neutral.incrementAndGet(),
        (dialog, which) -> clicked.set(which),
        "Done");
    AlertDialog dialog = latest();
    ListView list = requireList(dialog);
    assertTrue(headerText(list).contains("Hostnames: numeric IPs only"));
    assertEquals(ListView.CHOICE_MODE_SINGLE, list.getChoiceMode());
    assertEquals(4, list.getAdapter().getCount());
    assertEquals("the pre-checked row must stay checked", 2, list.getCheckedItemPosition());
    assertTrue(
        ((TextView) rowView(list, 2).findViewById(android.R.id.text1))
            .getText()
            .toString()
            .contains("Open, no password"));
    list.performItemClick(rowView(list, 0), 0, list.getAdapter().getItemId(0));
    assertEquals(0, clicked.get());
    assertNotNull(dialog.getButton(DialogInterface.BUTTON_NEUTRAL));
    assertEquals(View.VISIBLE, dialog.getButton(DialogInterface.BUTTON_NEUTRAL).getVisibility());
    assertTrue(dialog.getButton(DialogInterface.BUTTON_NEUTRAL).performClick());
    org.robolectric.shadows.ShadowLooper.shadowMainLooper().idle();
    assertEquals(1, neutral.get());
    dialog.dismiss();
  }

  @Test
  public void inputDialogKeepsExplanationAndFieldAndStaysOpenOnSave() {
    AtomicReference<String> saved = new AtomicReference<>();
    LanAccessDialogs.InputShown shown =
        LanAccessDialogs.showInput(
            themed,
            "Interface tun0 hostnames",
            "Only these hostnames work on this interface.",
            "e.g. oneplus15",
            "oneplus15",
            "Save",
            (dialog, text) -> saved.set(text));
    AlertDialog dialog = latest();
    assertSame(shown.dialog, dialog);
    assertTrue(inputHeaderText(shown.input).contains("Only these hostnames"));
    assertEquals("oneplus15", shown.input.getText().toString());
    assertEquals("e.g. oneplus15", shown.input.getHint().toString());
    // The stock positive button would auto-dismiss; the helper must not, so a
    // validation error keeps the typed text on screen.
    assertTrue(dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick());
    assertEquals("oneplus15", saved.get());
    assertTrue("failed validation must keep the dialog open", dialog.isShowing());
    dialog.dismiss();
  }

  @Test
  public void suggestionBoxShowsSearchingNoneAndOneTapAdopt() {
    // Suggestion rows are read-only adoption into the field: tapping appends
    // without saving, and the manual Save path is unchanged.
    java.util.concurrent.atomic.AtomicReference<String> tapped =
        new java.util.concurrent.atomic.AtomicReference<>();
    java.util.Map<String, String> liveOpen = new java.util.HashMap<>();
    liveOpen.put("tun0", "OPEN");
    LanAccessDialogs.SuggestShown shown =
        LanAccessDialogs.showInputWithSuggestions(
            themed,
            "Interface tun0 hostnames",
            "Only these hostnames work on this interface.",
            "e.g. oneplus15",
            "office",
            "Save",
            java.util.Collections.emptyList(),
            true,
            (dialog, text) -> {},
            tapped::set,
            "tun0",
            () -> liveOpen,
            pair -> {});
    AlertDialog dialog = latest();
    assertSame(shown.dialog, dialog);
    // Searching state while the background probe runs.
    LanAccessDialogs.fillSuggestions(
        shown.suggestions,
        null,
        java.util.Collections.singletonList("office"),
        java.util.Collections.emptyList(),
        true,
        "OPEN",
        tapped::set);
    assertTrue(shown.suggestions.getChildCount() > 0);
    assertTrue(shown.suggestions.getChildAt(0) instanceof TextView);
    assertTrue(
        ((TextView) shown.suggestions.getChildAt(0)).getText().toString().contains("Looking up"));
    // One tap per name, no typing: each row appends to the field.
    // "office" is already in the field but is not a suggestion, so both rows
    // stay tappable.
    LanAccessDialogs.fillSuggestions(
        shown.suggestions,
        Arrays.asList("oneplus15", "oneplus15.tailnet.ts.net"),
        java.util.Collections.singletonList("office"),
        java.util.Collections.emptyList(),
        true,
        "OPEN",
        tapped::set);
    assertEquals(2, shown.suggestions.getChildCount());
    android.widget.Button first = (android.widget.Button) shown.suggestions.getChildAt(0);
    assertTrue(first.getText().toString().contains("oneplus15"));
    assertTrue(first.performClick());
    assertEquals("oneplus15", tapped.get());
    assertTrue(shown.input.getText().toString().contains("office"));
    // An empty probe result explains itself and changes nothing.
    LanAccessDialogs.fillSuggestions(
        shown.suggestions,
        java.util.Collections.emptyList(),
        java.util.Collections.singletonList("office"),
        java.util.Collections.emptyList(),
        true,
        "OPEN",
        tapped::set);
    assertTrue(shown.suggestions.getChildAt(0) instanceof TextView);
    dialog.dismiss();
  }

  @Test
  public void suggestionBoxHidesAdoptedNamesAndShowsAuthorized() {
    // PJA110: a suggested short name already in the field must not be offered
    // again; manual edits re-render without any tap.
    java.util.concurrent.atomic.AtomicReference<String> tapped =
        new java.util.concurrent.atomic.AtomicReference<>();
    java.util.Map<String, String> liveOpen = new java.util.HashMap<>();
    liveOpen.put("tun0", "OPEN");
    final LanAccessDialogs.SuggestShown[] box = new LanAccessDialogs.SuggestShown[1];
    LanAccessDialogs.SuggestShown shown =
        LanAccessDialogs.showInputWithSuggestions(
            themed,
            "Interface tun0 hostnames",
            "Only these hostnames work on this interface.",
            "e.g. oneplus15",
            "Oneplus15. ",
            "Save",
            java.util.Collections.singletonList("oneplus15"),
            true,
            (dialog, text) -> {},
            name -> {
              tapped.set(name);
              shownRefAppend(box[0], name);
            },
            "tun0",
            () -> liveOpen,
            pair -> {});
    box[0] = shown;
    AlertDialog dialog = latest();
    // Unrelated suggestions form no pair: live OPEN shows active/no-password.
    shown.showNames(Arrays.asList("oneplus15", "phone.tailnet.ts.net"));
    assertEquals(2, shown.suggestions.getChildCount());
    assertTrue(shown.suggestions.getChildAt(0) instanceof TextView);
    assertTrue(
        ((TextView) shown.suggestions.getChildAt(0)).getText().toString().contains("no password"));
    assertTrue(
        ((TextView) shown.suggestions.getChildAt(0)).getText().toString().contains("oneplus15"));
    // A fresh name stays tappable; tapping appends and flips it to pending.
    android.widget.Button fresh = (android.widget.Button) shown.suggestions.getChildAt(1);
    assertTrue(fresh.getText().toString().contains("phone.tailnet.ts.net"));
    assertTrue(fresh.performClick());
    assertEquals("phone.tailnet.ts.net", tapped.get());
    assertTrue(
        ((TextView) shown.suggestions.getChildAt(1))
            .getText()
            .toString()
            .contains("save to apply"));
    // Manual edit to a pending name re-renders without any tap; clearing
    // offers the fresh button again.
    shown.input.setText("phone.tailnet.ts.net");
    assertTrue(
        ((TextView) shown.suggestions.getChildAt(1))
            .getText()
            .toString()
            .contains("save to apply"));
    shown.input.setText("");
    assertTrue(shown.suggestions.getChildAt(1) instanceof android.widget.Button);
    // A persisted name on a non-serving interface is saved, not authorized.
    LanAccessDialogs.SuggestShown idle =
        LanAccessDialogs.showInputWithSuggestions(
            themed,
            "Interface tun0 hostnames",
            "Only these hostnames work on this interface.",
            "e.g. oneplus15",
            "",
            "Save",
            java.util.Collections.singletonList("oneplus15"),
            false,
            (dialog2, text) -> {},
            tapped::set,
            "tun0",
            () -> java.util.Collections.emptyMap(),
            pair -> {});
    AlertDialog dialog2 = latest();
    idle.showNames(Arrays.asList("oneplus15"));
    assertEquals(1, idle.suggestions.getChildCount());
    assertTrue(
        ((TextView) idle.suggestions.getChildAt(0)).getText().toString().contains("not serving"));
    dialog2.dismiss();
    dialog.dismiss();
  }

  @Test
  public void authorizedRowDistinguishesOpenPasswordAndUnbound() {
    // Faithful effective state: "released" is never shown for saved-only,
    // unbound, or password-gated names.
    java.util.Map<String, String> livePassword = new java.util.HashMap<>();
    livePassword.put("tun0", "PASSWORD");
    LanAccessDialogs.SuggestShown gated =
        LanAccessDialogs.showInputWithSuggestions(
            themed,
            "Interface tun0 hostnames",
            "Only these hostnames work on this interface.",
            "e.g. oneplus15",
            "oneplus15",
            "Save",
            java.util.Collections.singletonList("oneplus15"),
            true,
            (dialog, text) -> {},
            name -> {},
            "tun0",
            () -> livePassword,
            pair -> {});
    AlertDialog gatedDialog = latest();
    gated.showNames(Arrays.asList("oneplus15"));
    assertTrue(
        ((TextView) gated.suggestions.getChildAt(0))
            .getText()
            .toString()
            .contains("password required"));
    gatedDialog.dismiss();
    // Serving-configured but listener not bound yet: waiting, not released.
    LanAccessDialogs.SuggestShown waiting =
        LanAccessDialogs.showInputWithSuggestions(
            themed,
            "Interface tun0 hostnames",
            "Only these hostnames work on this interface.",
            "e.g. oneplus15",
            "oneplus15",
            "Save",
            java.util.Collections.singletonList("oneplus15"),
            true,
            (dialog, text) -> {},
            name -> {},
            "tun0",
            () -> java.util.Collections.emptyMap(),
            pair -> {});
    AlertDialog waitingDialog = latest();
    waiting.showNames(Arrays.asList("oneplus15"));
    assertTrue(
        ((TextView) waiting.suggestions.getChildAt(0))
            .getText()
            .toString()
            .contains("waiting for service"));
    waitingDialog.dismiss();
  }

  @Test
  public void approvePairButtonRegistersExactPair() {
    // One tap approves the exact discovered pair; unknown names never appear.
    java.util.concurrent.atomic.AtomicReference<java.util.List<String>> approved =
        new java.util.concurrent.atomic.AtomicReference<>();
    java.util.Map<String, String> liveOpen = new java.util.HashMap<>();
    liveOpen.put("tun0", "OPEN");
    final LanAccessDialogs.SuggestShown[] box = new LanAccessDialogs.SuggestShown[1];
    LanAccessDialogs.SuggestShown shown =
        LanAccessDialogs.showInputWithSuggestions(
            themed,
            "Interface tun0 hostnames",
            "Only these hostnames work on this interface.",
            "e.g. oneplus15",
            "",
            "Save",
            java.util.Collections.emptyList(),
            true,
            (dialog, text) -> {},
            name -> {},
            "tun0",
            () -> liveOpen,
            pair -> {
              approved.set(pair);
              shownRefAppendPair(box[0], pair);
            });
    box[0] = shown;
    AlertDialog dialog = latest();
    shown.showNames(Arrays.asList("oneplus15.tailnet.ts.net", "oneplus15"));
    assertEquals(3, shown.suggestions.getChildCount());
    android.widget.Button approve = (android.widget.Button) shown.suggestions.getChildAt(0);
    assertTrue(approve.getText().toString().contains("oneplus15"));
    assertTrue(approve.performClick());
    assertEquals(Arrays.asList("oneplus15.tailnet.ts.net", "oneplus15"), approved.get());
    assertTrue(shown.input.getText().toString().contains("oneplus15.tailnet.ts.net"));
    // Both names are now covered: the approve row disappears.
    assertEquals(2, shown.suggestions.getChildCount());
    assertTrue(shown.suggestions.getChildAt(0) instanceof TextView);
    dialog.dismiss();
  }

  private static void shownRefAppendPair(
      LanAccessDialogs.SuggestShown shown, java.util.List<String> pair) {
    java.util.List<String> parts = new java.util.ArrayList<>();
    for (String part : shown.input.getText().toString().split(",", -1)) {
      String trimmed = part.trim();
      if (!trimmed.isEmpty()) parts.add(trimmed);
    }
    shown.input.setText(
        android.text.TextUtils.join(
            ", ", com.deepseekharness.app.util.LanTailscaleNames.union(parts, pair)));
  }

  private static void shownRefAppend(LanAccessDialogs.SuggestShown shown, String name) {
    java.util.List<String> parts = new java.util.ArrayList<>();
    for (String part : shown.input.getText().toString().split(",", -1)) {
      String trimmed = part.trim();
      if (!trimmed.isEmpty()) parts.add(trimmed);
    }
    shown.input.setText(
        android.text.TextUtils.join(
            ", ",
            com.deepseekharness.app.util.LanTailscaleNames.union(
                parts, java.util.Collections.singletonList(name))));
  }

  @Test
  public void manageFooterSaysCloseAndClosingUndoesNothing() {
    // Manage rows navigate immediately (no draft): the footer is Close, and
    // closing after a tap does not undo the navigation.
    AtomicInteger navigated = new AtomicInteger(-1);
    LanAccessDialogs.showList(
        themed,
        "Per-interface access policy",
        "The master switch off disables everything.",
        Arrays.asList("Global policy: password required", "tun0 (100.114.88.45): open"),
        null,
        null,
        (dialog, which) -> navigated.set(which),
        "Close");
    AlertDialog dialog = latest();
    assertEquals(
        "immediate navigation must not offer Cancel",
        "Close",
        dialog.getButton(DialogInterface.BUTTON_NEGATIVE).getText().toString());
    ListView list = requireList(dialog);
    list.performItemClick(rowView(list, 1), 1, list.getAdapter().getItemId(1));
    assertEquals(1, navigated.get());
    assertTrue(dialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick());
    org.robolectric.shadows.ShadowLooper.shadowMainLooper().idle();
    assertFalse(dialog.isShowing());
    assertEquals("closing must not undo the tap", 1, navigated.get());
  }

  @Test
  public void modeChoiceFooterSaysDoneAndSelectionAppliesImmediately() {
    // Mode rows apply on tap (no draft): the footer is Done, and closing
    // after a tap does not revert the applied mode.
    AtomicInteger applied = new AtomicInteger(-1);
    LanAccessDialogs.showSingleChoice(
        themed,
        "tun0",
        "Hostnames: numeric IPs only",
        Arrays.asList("Inherit global (currently password)", "Open, no password"),
        0,
        null,
        null,
        (dialog, which) -> applied.set(which),
        "Done");
    AlertDialog dialog = latest();
    assertEquals(
        "immediate selection must not offer Cancel",
        "Done",
        dialog.getButton(DialogInterface.BUTTON_NEGATIVE).getText().toString());
    ListView list = requireList(dialog);
    list.performItemClick(rowView(list, 1), 1, list.getAdapter().getItemId(1));
    assertEquals("tapping must apply immediately", 1, applied.get());
    assertTrue(dialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick());
    org.robolectric.shadows.ShadowLooper.shadowMainLooper().idle();
    assertFalse(dialog.isShowing());
    assertEquals("closing must not revert the tap", 1, applied.get());
  }

  @Test
  public void cancelOfHostnameEditingDiscardsDraftWithoutSaving() {
    // Hostname editing keeps Cancel + Save: typing then Cancel writes nothing.
    java.util.concurrent.atomic.AtomicReference<String> saved =
        new java.util.concurrent.atomic.AtomicReference<>();
    java.util.Map<String, String> liveOpen = new java.util.HashMap<>();
    liveOpen.put("tun0", "OPEN");
    LanAccessDialogs.SuggestShown shown =
        LanAccessDialogs.showInputWithSuggestions(
            themed,
            "Interface tun0 hostnames",
            "Only these hostnames work on this interface.",
            "e.g. oneplus15",
            "oneplus15",
            "Save",
            java.util.Collections.singletonList("oneplus15"),
            true,
            (dialog, text) -> saved.set(text),
            name -> {},
            "tun0",
            () -> liveOpen,
            pair -> {});
    AlertDialog dialog = latest();
    shown.input.setText("oneplus15, otherbox");
    assertTrue(dialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick());
    org.robolectric.shadows.ShadowLooper.shadowMainLooper().idle();
    assertFalse(dialog.isShowing());
    assertNull("Cancel must not save the draft", saved.get());
  }

  @Test
  public void emptyInterfaceListStillShowsTheGlobalRow() {
    // This is the reported "empty Manage" shape: with no interfaces and no
    // exceptions the dialog must still offer its single global row.
    AtomicInteger clicked = new AtomicInteger(-1);
    LanAccessDialogs.showList(
        themed,
        "Per-interface access policy",
        "The master switch off disables everything.",
        java.util.Collections.singletonList("Global policy: password required"),
        null,
        null,
        (dialog, which) -> clicked.set(which),
        "Close");
    AlertDialog dialog = latest();
    ListView list = requireList(dialog);
    assertEquals(1, list.getAdapter().getCount());
    list.performItemClick(rowView(list, 0), 0, list.getAdapter().getItemId(0));
    assertEquals(0, clicked.get());
    dialog.dismiss();
  }
}
