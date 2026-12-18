package com.deepseekharness.app.ui;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.PopupMenu;
import android.widget.TextView;
import androidx.appcompat.app.AlertDialog;
import com.deepseekharness.app.DshaApp;
import com.deepseekharness.app.R;
import com.deepseekharness.app.util.RemoteClientTabs;
import com.deepseekharness.app.util.SigLocalFlow;
import com.deepseekharness.app.util.UiText;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowPopupMenu;
import org.robolectric.shadows.ShadowWebView;

/**
 * Navegação real da central do cliente ({@link ClienteLauncherActivity} + {@link SigShell}):
 * página local inicial com "Start DSHA", intenções Start/Settings para a Main, menu de
 * overflow, confirmação de restart cancelada sem aceitar, e duas abas remotas com a mesma
 * WebView preservada ao alternar (o botão de reload é o F5 da casca: só a aba atual recarrega).
 *
 * <p>Robolectric sdk 34 com Application inerte (subclasse sem {@code onCreate}): nenhum
 * serviço real é iniciado — {@code ClienteLauncherActivity} só roteia intenções, capturadas
 * pela sombra de Activity — e nenhum socket é aberto: as WebViews são sombras do Robolectric
 * ({@code loadUrl} apenas registra a URL). O runner padrão fornece tema/recursos do manifesto
 * mesclado, necessários para inflar os layouts e construir o AppCompatActivity.
 */
@RunWith(RobolectricTestRunner.class)
@Config(
    sdk = 34,
    application = SigShellNavigationTest.App.class,
    qualifiers = "en-rUS-w360dp-h740dp-mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
public final class SigShellNavigationTest {

  public static final class App extends DshaApp {
    @Override
    public void onCreate() {}
  }

  private static final String ALPHA_URL = "http://192.168.1.51:3080/";
  private static final String BETA_URL = "http://192.168.1.52:3080/";
  private static final String NAV_EXTRA = "sig-tab-navigation";

  private ActivityController<ClienteLauncherActivity> controller;
  private String previousLanguage;

  @Before
  public void seedTabsAndResetShellState() {
    previousLanguage = UiText.language();
    UiText.setLanguage("en");
    setShellStatic("pending", null);
    Context context = RuntimeEnvironment.getApplication();
    assertTrue(
        context
            .getSharedPreferences("cliente_tabs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit());
    RemoteClientTabs tabs = new RemoteClientTabs();
    assertTrue(tabs.add("Alpha", "192.168.1.51:3080"));
    assertTrue(tabs.add("Beta", "192.168.1.52:3080"));
    SigShell.save(context, tabs);
  }

  @After
  public void tearDown() {
    if (controller != null) controller.pause().stop().destroy();
    controller = null;
    UiText.setLanguage(previousLanguage);
  }

  private ClienteLauncherActivity openCentral() {
    controller = Robolectric.buildActivity(ClienteLauncherActivity.class).setup();
    ShadowLooper.idleMainLooper();
    return controller.get();
  }

  @Test
  public void initialLocalPageShowsStartDshaAndCreatesNoRemotePageYet() {
    ClienteLauncherActivity activity = openCentral();
    View root = decor(activity);

    View start = activity.findViewById(R.id.sig_local_start);
    assertNotNull("a página local inicial é a do botão Start", start);
    assertEquals("Start DSHA", ((TextView) start).getText().toString());
    assertTrue(start.isEnabled());
    assertTrue(isEffectivelyShown(start));
    assertEquals(
        View.GONE, activity.findViewById(R.id.sig_local_progress).getVisibility());

    TextView local = findText(root, "Local");
    assertNotNull(local);
    assertTrue("Local começa selecionado", local.isSelected());
    assertNotNull(findText(root, "Alpha"));
    assertNotNull(findText(root, "Beta"));
    assertFalse(findText(root, "Alpha").isSelected());
    assertTrue(
        "nenhuma WebView remota existe antes da primeira troca de aba",
        collectWebViews(root).isEmpty());
  }

  @Test
  public void startButtonSendsStartIntentToMainAndStartsNoService() {
    ClienteLauncherActivity activity = openCentral();
    View start = activity.findViewById(R.id.sig_local_start);
    assertNotNull(start);
    assertTrue(start.performClick());
    ShadowLooper.idleMainLooper();

    ShadowActivity shadow = Shadow.extract(activity);
    assertMainNavigation(
        shadow.getNextStartedActivity(), SigLocalFlow.Request.START, RemoteClientTabs.LOCAL_KEY);
    assertNull("exatamente uma navegação", shadow.getNextStartedActivity());
    assertTrue("Start não inicia serviço real", shadow.getAllStartedServices().isEmpty());
  }

  @Test
  public void overflowMenuSettingsSendsSettingsIntentToMainAndStartsNoService() {
    ClienteLauncherActivity activity = openCentral();
    PopupMenu popup = openOverflowMenu(decor(activity));
    assertEquals("Add tab", popup.getMenu().findItem(1).getTitle().toString());
    assertEquals("Settings", popup.getMenu().findItem(2).getTitle().toString());

    assertTrue(clickMenuItem(popup, 2));
    ShadowLooper.idleMainLooper();

    ShadowActivity shadow = Shadow.extract(activity);
    Intent settings = shadow.getNextStartedActivity();
    assertMainNavigation(settings, null, SigShell.LOCAL);
    assertTrue("Settings retorna à primeira seção", settings.getBooleanExtra("open_launch", false));
    assertNull(shadow.getNextStartedActivity());
    assertTrue(shadow.getAllStartedServices().isEmpty());
  }

  @Test
  public void overflowMenuAddTabCancelledPersistsAndNavigatesNothing() {
    ClienteLauncherActivity activity = openCentral();
    PopupMenu popup = openOverflowMenu(decor(activity));

    assertTrue(clickMenuItem(popup, 1));
    ShadowLooper.idleMainLooper();

    AlertDialog dialog = latestDialog();
    assertTrue(dialog.isShowing());
    assertNotNull(findText(dialog.getWindow().getDecorView(), "Add remote tab"));
    assertNotNull(dialog.getButton(DialogInterface.BUTTON_NEGATIVE));

    // Sem aceitar: cancela o editor e nada muda.
    assertTrue(dialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick());
    ShadowLooper.idleMainLooper();
    assertFalse(dialog.isShowing());

    RemoteClientTabs tabs = SigShell.load(activity);
    assertEquals(2, tabs.tabs().size());
    assertEquals(RemoteClientTabs.LOCAL_KEY, tabs.selectedKey());
    assertNoNavigationOrService(activity);
  }

  @Test
  public void reloadOnLocalOpensRestartConfirmationAndCancelStartsNothing() {
    ClienteLauncherActivity activity = openCentral();
    View root = decor(activity);

    clickReloadButton(root);
    ShadowLooper.idleMainLooper();

    AlertDialog dialog = latestDialog();
    assertTrue(dialog.isShowing());
    View dialogRoot = dialog.getWindow().getDecorView();
    assertNotNull(findText(dialogRoot, "Restart local DSH?"));
    assertNotNull(findText(dialogRoot, "This will disconnect active local sessions."));
    assertEquals("Restart", dialog.getButton(DialogInterface.BUTTON_POSITIVE).getText().toString());
    assertEquals("Cancel", dialog.getButton(DialogInterface.BUTTON_NEGATIVE).getText().toString());

    // Sem aceitar a confirmação: nenhum intent de restart sai daqui.
    assertTrue(dialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick());
    ShadowLooper.idleMainLooper();
    assertFalse(dialog.isShowing());

    assertNoNavigationOrService(activity);
    assertNull("cancelar não agenda navegação pendente", shellStatic("pending"));
  }

  @Test
  public void confirmRestartOnlyRoutesToMainAndDoesNotStartServiceInLauncher() {
    ClienteLauncherActivity activity = openCentral();
    clickReloadButton(decor(activity));
    ShadowLooper.idleMainLooper();
    assertNoNavigationOrService(activity);
    latestDialog().getButton(DialogInterface.BUTTON_POSITIVE).performClick();
    ShadowLooper.idleMainLooper();
    ShadowActivity shadow = Shadow.extract(activity);
    assertMainNavigation(shadow.getNextStartedActivity(), SigLocalFlow.Request.RESTART, SigShell.LOCAL);
    assertNoNavigationOrService(activity);
  }

  @Test
  public void switchingBetweenTwoRemoteTabsPreservesWebViewsAndReloadRefreshesOnlyCurrent() {
    ClienteLauncherActivity activity = openCentral();
    View root = decor(activity);
    assertTrue(collectWebViews(root).isEmpty());

    TextView alphaTab = findText(root, "Alpha");
    assertNotNull(alphaTab);
    alphaTab.performClick();
    ShadowLooper.idleMainLooper();
    WebView alpha = webViewForUrl(root, ALPHA_URL);
    assertNotNull(alpha);
    assertEquals(0, shadowWebView(alpha).getReloadInvocations());
    assertTrue(isEffectivelyShown(alpha));
    assertFalse(isEffectivelyShown(activity.findViewById(R.id.sig_local_start)));

    TextView betaTab = findText(root, "Beta");
    assertNotNull(betaTab);
    betaTab.performClick();
    ShadowLooper.idleMainLooper();
    WebView beta = webViewForUrl(root, BETA_URL);
    assertNotNull(beta);
    assertNotSame(alpha, beta);
    assertEquals(2, collectWebViews(root).size());
    assertFalse(isEffectivelyShown(alpha));
    assertTrue(isEffectivelyShown(beta));

    // F5 da casca (botão ↻): recarrega somente a aba atual.
    clickReloadButton(root);
    ShadowLooper.idleMainLooper();
    assertEquals(1, shadowWebView(beta).getReloadInvocations());
    assertEquals(0, shadowWebView(alpha).getReloadInvocations());

    TextView alphaTabAgain = findText(root, "Alpha");
    assertNotNull(alphaTabAgain);
    alphaTabAgain.performClick();
    ShadowLooper.idleMainLooper();
    assertSame("ao voltar, a WebView da aba é a mesma instância", alpha, webViewForUrl(root, ALPHA_URL));
    assertEquals(2, collectWebViews(root).size());
    assertTrue(isEffectivelyShown(alpha));
    assertFalse(isEffectivelyShown(beta));

    clickReloadButton(root);
    ShadowLooper.idleMainLooper();
    assertEquals(1, shadowWebView(alpha).getReloadInvocations());
    assertEquals("Beta não recarrega em background", 1, shadowWebView(beta).getReloadInvocations());
  }

  @Test
  @Config(qualifiers = "en-rUS-w568dp-h320dp-land-night-mdpi")
  public void shortDarkLandscapeRetainsHeaderAndLocalButtonDuringTabChanges() {
    var activity = openCentral();
    View root = decor(activity);
    View start = activity.findViewById(R.id.sig_local_start);
    View reload = findByContentDescription(root, "Reload");
    View overflow = findText(root, "⋮");
    assertTrue(isEffectivelyShown(start));
    assertTrue(isEffectivelyShown(reload));
    assertNotNull(overflow);
    android.view.ViewGroup barRow = (android.view.ViewGroup) reload.getParent();
    assertSame(barRow, overflow.getParent());
    assertTrue(
        "Reload (↻) deve ficar à esquerda de ⋮",
        barRow.indexOfChild(reload) < barRow.indexOfChild(overflow));
    findText(root, "Alpha").performClick();
    WebView remote = webViewForUrl(root, ALPHA_URL);
    remote.scrollTo(0, 126);
    findText(root, "Local").performClick();
    assertTrue(isEffectivelyShown(start));
    assertSame(reload, findByContentDescription(root, "Reload"));
    findText(root, "Alpha").performClick();
    assertSame(remote, webViewForUrl(root, ALPHA_URL));
    assertEquals(126, remote.getScrollY());
    assertNoNavigationOrService(activity);
  }

  @Test
  public void fadeIsConsumedOnceAndNeverChangesTheHeader() {
    var activity = openCentral();
    var shell = new SigShell(activity, new View(activity), key -> {}, () -> {}, () -> {});
    Intent intent = new Intent();
    SigShell.forwardFade(new Intent().putExtra("sig-tab-fade", true), intent);
    assertTrue((intent.getFlags() & Intent.FLAG_ACTIVITY_NO_ANIMATION) != 0);
    shell.fadeIn(intent);
    assertFalse(intent.hasExtra("sig-tab-fade"));
    assertEquals(0f, shell.body.getAlpha(), 0f);
    assertEquals(1000, shell.body.animate().getDuration());
    assertEquals(1f, shell.getChildAt(0).getAlpha(), 0f);
    shell.body.setAlpha(1f);
    shell.fadeIn(intent);
    assertEquals(1f, shell.body.getAlpha(), 0f);
  }

  @Test
  public void addRenameAndRemoveLeaveOtherRemoteInstancesIntact() {
    var activity = openCentral();
    View root = decor(activity);
    findText(root, "Alpha").performClick();
    WebView alpha = webViewForUrl(root, ALPHA_URL);
    assertTrue(clickMenuItem(openOverflowMenu(root), 1));
    var add = latestDialog();
    var name = editorField(add, "Tab name");
    name.setText("Gamma");
    editorField(add, "Address (e.g. 192.168.1.50:3080)").setText("192.168.1.53:3080");
    add.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
    ShadowLooper.idleMainLooper();
    var gamma = webViewForUrl(root, "http://192.168.1.53:3080/");
    assertNotNull(gamma);
    assertTrue(findText(root, "Gamma").performLongClick());
    var rename = latestDialog();
    editorField(rename, "Tab name").setText("Delta");
    rename.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
    ShadowLooper.idleMainLooper();
    assertSame(gamma, webViewForUrl(root, "http://192.168.1.53:3080/"));
    assertTrue(findText(root, "Delta").performLongClick());
    latestDialog().getButton(DialogInterface.BUTTON_NEUTRAL).performClick();
    ShadowLooper.idleMainLooper();
    assertNull(findText(root, "Delta"));
    assertEquals(1, collectWebViews(root).size());
    assertSame(alpha, webViewForUrl(root, ALPHA_URL));
    assertTrue(isEffectivelyShown(activity.findViewById(R.id.sig_local_start)));
  }

  private static android.widget.EditText editorField(AlertDialog dialog, String hint) {
    var views = new ArrayList<View>();
    dialog.getWindow().getDecorView().addFocusables(views, View.FOCUS_FORWARD, View.FOCUSABLES_ALL);
    for (View view : views)
      if (view instanceof android.widget.EditText edit && hint.contentEquals(edit.getHint())) return edit;
    throw new AssertionError(hint);
  }

  // ------------------------------------------------------------------ navegação

  private static void assertMainNavigation(Intent intent, SigLocalFlow.Request request, String key) {
    assertNotNull("uma navegação deve ter sido registrada", intent);
    assertNotNull(intent.getComponent());
    assertEquals(MainActivity.class.getName(), intent.getComponent().getClassName());
    assertTrue(
        "navegação nativa da Main",
        intent.getBooleanExtra(BrowserTasks.NATIVE_HOME, false));
    int flags = intent.getFlags();
    assertTrue((flags & Intent.FLAG_ACTIVITY_REORDER_TO_FRONT) != 0);
    assertTrue((flags & Intent.FLAG_ACTIVITY_SINGLE_TOP) != 0);
    assertTrue((flags & Intent.FLAG_ACTIVITY_NO_ANIMATION) != 0);
    assertNotNull("nonce de navegação de uso único", intent.getStringExtra(NAV_EXTRA));
    assertEquals(MainActivity.class, pendingValue("target"));
    assertEquals(request, pendingValue("request"));
    assertEquals(key, pendingValue("key"));
  }

  private static void assertNoNavigationOrService(ClienteLauncherActivity activity) {
    ShadowActivity shadow = Shadow.extract(activity);
    assertNull(shadow.peekNextStartedActivity());
    assertTrue(shadow.getAllStartedServices().isEmpty());
  }

  private static PopupMenu openOverflowMenu(View root) {
    TextView overflow = findText(root, "⋮");
    assertNotNull("botão de overflow da barra", overflow);
    assertTrue(overflow.performClick());
    ShadowLooper.idleMainLooper();
    PopupMenu popup = ShadowPopupMenu.getLatestPopupMenu();
    assertNotNull("o menu de overflow deve abrir", popup);
    ShadowPopupMenu shadowPopup = Shadow.extract(popup);
    assertTrue(shadowPopup.isShowing());
    return popup;
  }

  /** Dispara o listener real registrado pelo PopupMenu da barra no item pedido. */
  private static boolean clickMenuItem(PopupMenu popup, int itemId) {
    MenuItem item = popup.getMenu().findItem(itemId);
    assertNotNull("item " + itemId + " do menu de overflow", item);
    ShadowPopupMenu shadowPopup = Shadow.extract(popup);
    assertNotNull(shadowPopup.getOnMenuItemClickListener());
    return shadowPopup.getOnMenuItemClickListener().onMenuItemClick(item);
  }

  private static void clickReloadButton(View root) {
    View reload = findByContentDescription(root, "Reload");
    assertNotNull("botão de reload (F5) da barra", reload);
    assertTrue(reload.performClick());
  }

  private static AlertDialog latestDialog() {
    AlertDialog dialog = (AlertDialog) ShadowDialog.getLatestDialog();
    assertNotNull("um diálogo deve estar visível", dialog);
    assertTrue(dialog.isShowing());
    return dialog;
  }

  // ------------------------------------------------------------------ estado interno da casca

  private static Object shellStatic(String name) {
    try {
      Field field = SigShell.class.getDeclaredField(name);
      field.setAccessible(true);
      return field.get(null);
    } catch (ReflectiveOperationException e) {
      throw new AssertionError(e);
    }
  }

  private static void setShellStatic(String name, Object value) {
    try {
      Field field = SigShell.class.getDeclaredField(name);
      field.setAccessible(true);
      field.set(null, value);
    } catch (ReflectiveOperationException e) {
      throw new AssertionError(e);
    }
  }

  private static Object pendingValue(String accessor) {
    Object pending = shellStatic("pending");
    assertNotNull("navegação pendente registrada pela casca", pending);
    try {
      Method method = pending.getClass().getDeclaredMethod(accessor);
      method.setAccessible(true);
      return method.invoke(pending);
    } catch (ReflectiveOperationException e) {
      throw new AssertionError(e);
    }
  }

  // ------------------------------------------------------------------ travessia de views

  private static View decor(ClienteLauncherActivity activity) {
    return activity.getWindow().getDecorView();
  }

  private static TextView findText(View root, String text) {
    List<TextView> found = new ArrayList<>();
    collect(root, TextView.class, found);
    for (TextView candidate : found)
      if (text.equals(candidate.getText().toString())) return candidate;
    return null;
  }

  private static View findByContentDescription(View root, String description) {
    List<View> all = new ArrayList<>();
    collect(root, View.class, all);
    for (View candidate : all)
      if (description.equals(String.valueOf(candidate.getContentDescription())))
        return candidate;
    return null;
  }

  private static List<WebView> collectWebViews(View root) {
    List<WebView> found = new ArrayList<>();
    collect(root, WebView.class, found);
    return found;
  }

  private static WebView webViewForUrl(View root, String url) {
    for (WebView web : collectWebViews(root))
      if (url.equals(shadowWebView(web).getLastLoadedUrl())) return web;
    return null;
  }

  private static ShadowWebView shadowWebView(WebView web) {
    return Shadow.extract(web);
  }

  private static <T extends View> void collect(View view, Class<T> type, List<T> out) {
    if (type.isInstance(view)) out.add(type.cast(view));
    if (view instanceof ViewGroup group)
      for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i), type, out);
  }

  private static boolean isEffectivelyShown(View view) {
    for (View current = view; current != null; ) {
      if (current.getVisibility() != View.VISIBLE) return false;
      current =
          current.getParent() instanceof View parent ? parent : null;
    }
    return true;
  }
}
