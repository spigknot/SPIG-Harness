package com.deepseekharness.app.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import com.deepseekharness.app.core.ConfigStore;
import com.deepseekharness.app.util.Constants;
import com.deepseekharness.app.util.LanMode;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadow.api.Shadow;
import org.robolectric.shadows.ShadowActivity;
import org.robolectric.shadows.ShadowPackageManager;

/**
 * Contrato do default fork no fim do onboarding, ponta a ponta no host: a ordem
 * {@code ensureForkLanDefaults()}-antes-de-{@code setWelcomed(true)} em
 * {@link OnboardingActivity#enterMain()} decide instalação nova (LAN aberta sem
 * senha + boot ligado por padrão) vs upgrade preservado (tudo fechado como estava).
 *
 * <p>Cobre o vão entre os testes existentes: decisão pura ({@code LanForkDefaultsTest}),
 * fixture de host (fresh/upgrade preservado) e boot/resume (serviço real). Não toca produção.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE, application = android.app.Application.class)
public final class OnboardingForkDefaultsTest {
  private Context app;
  private SharedPreferences prefs;

  @Before
  public void clearPreferencesAndInstallFreshPackage() {
    app = RuntimeEnvironment.getApplication();
    prefs = app.getSharedPreferences(Constants.PREFS, Context.MODE_PRIVATE);
    assertTrue(prefs.edit().clear().commit());
    assertTrue(
        app.getSharedPreferences(FirstRunWebStart.PREFS, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit());
    long now = System.currentTimeMillis();
    installPackage(now, now);
  }

  @After
  public void wipePreferences() {
    assertTrue(prefs.edit().clear().commit());
    assertTrue(
        app.getSharedPreferences(FirstRunWebStart.PREFS, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit());
  }

  private void installPackage(long firstInstallTime, long lastUpdateTime) {
    PackageInfo info = new PackageInfo();
    info.packageName = app.getPackageName();
    info.firstInstallTime = firstInstallTime;
    info.lastUpdateTime = lastUpdateTime;
    Shadow.<ShadowPackageManager>extract(app.getPackageManager()).installPackage(info);
  }

  private OnboardingActivity onboarding() {
    // Sem onCreate: enterMain() só precisa de contexto + prefs + intents com sombra.
    return Robolectric.buildActivity(OnboardingActivity.class).get();
  }

  private void assertMainLaunchedWithFirstSetup(OnboardingActivity activity) {
    Intent next =
        Shadow.<ShadowActivity>extract(activity).getNextStartedActivity();
    assertNotNull("enterMain deve abrir a Main", next);
    assertEquals(MainActivity.class.getName(), next.getComponent().getClassName());
    assertTrue(next.getBooleanExtra(FirstRunWebStart.EXTRA, false));
    assertTrue(
        app.getSharedPreferences(FirstRunWebStart.PREFS, Context.MODE_PRIVATE)
            .getBoolean("pending", false));
  }

  @Test
  public void freshInstallOpensLanWithoutPasswordAndBootsOn() {
    OnboardingActivity activity = onboarding();
    activity.enterMain();

    ConfigStore config = new ConfigStore(app);
    assertTrue(prefs.contains(Constants.KEY_LAN_SCOPE_V));
    assertEquals(1, prefs.getInt(Constants.KEY_LAN_SCOPE_V, 0));
    assertTrue(config.isLanMode());
    assertEquals(LanMode.OPEN, config.lanPolicy());
    assertFalse(config.hasLanPassword());
    assertTrue(config.isWelcomed());
    // Boot ON por padrão em instalação nova (chave ausente).
    assertTrue(config.isBackgroundStartOnBoot());
    assertFalse(config.hasLanPassword());
    assertMainLaunchedWithFirstSetup(activity);
  }

  @Test
  public void updatedInstallKeepsLegacyClosed() {
    long now = System.currentTimeMillis();
    installPackage(now - 120_000L, now);
    OnboardingActivity activity = onboarding();
    activity.enterMain();

    ConfigStore config = new ConfigStore(app);
    assertTrue(prefs.contains(Constants.KEY_LAN_SCOPE_V));
    assertFalse(config.isLanMode());
    assertEquals(LanMode.PASSWORD, config.lanPolicy());
    assertTrue(config.isWelcomed());
    // Boot segue a regra própria (ausente = ON); LAN continua fechada.
    assertTrue(config.isBackgroundStartOnBoot());
    assertMainLaunchedWithFirstSetup(activity);
  }

  @Test
  public void explicitLanOptOutSurvivesOnboarding() {
    assertTrue(prefs.edit().putBoolean(Constants.KEY_LAN_MODE, false).commit());
    OnboardingActivity activity = onboarding();
    activity.enterMain();

    ConfigStore config = new ConfigStore(app);
    assertFalse(config.isLanMode());
    assertTrue(config.isWelcomed());
    assertMainLaunchedWithFirstSetup(activity);
  }

  @Test
  public void explicitPasswordPolicySurvivesOnboarding() {
    assertTrue(prefs.edit().putString(Constants.KEY_LAN_POLICY, "password").commit());
    OnboardingActivity activity = onboarding();
    activity.enterMain();

    ConfigStore config = new ConfigStore(app);
    assertEquals(LanMode.PASSWORD, config.lanPolicy());
    assertFalse(config.isLanMode());
    assertTrue(config.isWelcomed());
    assertMainLaunchedWithFirstSetup(activity);
  }

  @Test
  public void keptApiKeyCountsAsPriorUse() {
    assertTrue(prefs.edit().putString(Constants.KEY_API_KEY, "ciphertext").commit());
    OnboardingActivity activity = onboarding();
    activity.enterMain();

    ConfigStore config = new ConfigStore(app);
    assertFalse(config.isLanMode());
    assertEquals(LanMode.PASSWORD, config.lanPolicy());
    assertTrue(config.isWelcomed());
    assertMainLaunchedWithFirstSetup(activity);
  }

  @Test
  public void staleInstallWithWipedPrefsStaysClosed() {
    // Aparelho com app instalado há 72h mas sem nenhum rastro: corrupção/limpeza,
    // nunca instalação nova.
    long now = System.currentTimeMillis();
    installPackage(now - 72L * 3600L * 1000L, now - 72L * 3600L * 1000L);
    OnboardingActivity activity = onboarding();
    activity.enterMain();

    ConfigStore config = new ConfigStore(app);
    assertFalse(config.isLanMode());
    assertEquals(LanMode.PASSWORD, config.lanPolicy());
    assertTrue(config.isWelcomed());
    assertMainLaunchedWithFirstSetup(activity);
  }
}
