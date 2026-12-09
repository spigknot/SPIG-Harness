package com.deepseekharness.app.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import com.deepseekharness.app.util.Constants;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** Serviço em segundo plano: opções locais, independentes, desligadas por padrão, fora de backup. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE, application = android.app.Application.class)
public final class ConfigStoreBackgroundServiceTest {
  private SharedPreferences preferences;

  @Before
  public void clearBackgroundPreferences() {
    preferences =
        RuntimeEnvironment.getApplication()
            .getSharedPreferences(Constants.PREFS, Context.MODE_PRIVATE);
    preferences
        .edit()
        .remove(Constants.KEY_BACKGROUND_START_ON_BOOT)
        .remove(Constants.KEY_BACKGROUND_WATCHDOG)
        .remove(Constants.KEY_BACKGROUND_BOOT_ARMED)
        .remove(Constants.KEY_BACKGROUND_WATCHDOG_ATTEMPTS)
        .remove(Constants.KEY_BACKGROUND_WATCHDOG_LAST_RESTART)
        .remove(Constants.KEY_BACKGROUND_WATCHDOG_GENERATION)
        .commit();
  }

  @After
  public void restoreBackgroundPreferences() {
    preferences
        .edit()
        .remove(Constants.KEY_BACKGROUND_START_ON_BOOT)
        .remove(Constants.KEY_BACKGROUND_WATCHDOG)
        .remove(Constants.KEY_BACKGROUND_BOOT_ARMED)
        .remove(Constants.KEY_BACKGROUND_WATCHDOG_ATTEMPTS)
        .remove(Constants.KEY_BACKGROUND_WATCHDOG_LAST_RESTART)
        .remove(Constants.KEY_BACKGROUND_WATCHDOG_GENERATION)
        .commit();
  }

  @Test
  public void freshInstallBootsOnByDefaultWhileWatchdogStaysOff() {
    // Instalação nova (chave ausente): boot ON por padrão; watchdog continua OFF.
    ConfigStore config = new ConfigStore(RuntimeEnvironment.getApplication());
    assertTrue(config.isBackgroundStartOnBoot());
    assertFalse(config.isBackgroundWatchdogEnabled());
    assertFalse(config.isBackgroundBootArmed());
    assertEquals(0, config.getBackgroundWatchdogAttempts());
    assertEquals(0L, config.getBackgroundWatchdogLastRestart());
    assertEquals(-1L, config.getBackgroundWatchdogGeneration());
  }

  @Test
  public void missingPreferencesDefaultToOff() {
    ConfigStore config = new ConfigStore(RuntimeEnvironment.getApplication());
    assertFalse(config.isBackgroundWatchdogEnabled());
    assertFalse(config.isBackgroundBootArmed());
    assertEquals(0, config.getBackgroundWatchdogAttempts());
    assertEquals(0L, config.getBackgroundWatchdogLastRestart());
    assertEquals(-1L, config.getBackgroundWatchdogGeneration());
  }

  @Test
  public void explicitOptOutSurvivesUpgrade() {
    // Upgrade com opt-out explícito (chave presente = false): continua desligado.
    preferences.edit().putBoolean(Constants.KEY_BACKGROUND_START_ON_BOOT, false).commit();
    assertTrue(
        preferences.contains(Constants.KEY_BACKGROUND_START_ON_BOOT));
    ConfigStore upgraded = new ConfigStore(RuntimeEnvironment.getApplication());
    assertFalse(upgraded.isBackgroundStartOnBoot());
    // Watchdog não mudou: continua OFF por padrão.
    assertFalse(upgraded.isBackgroundWatchdogEnabled());
  }

  @Test
  public void explicitOptInSurvivesUpgrade() {
    preferences.edit().putBoolean(Constants.KEY_BACKGROUND_START_ON_BOOT, true).commit();
    ConfigStore upgraded = new ConfigStore(RuntimeEnvironment.getApplication());
    assertTrue(upgraded.isBackgroundStartOnBoot());
  }

  @Test
  public void optionsAreIndependentAndSurviveReload() {
    ConfigStore first = new ConfigStore(RuntimeEnvironment.getApplication());
    first.setBackgroundStartOnBoot(true);
    assertTrue(new ConfigStore(RuntimeEnvironment.getApplication()).isBackgroundStartOnBoot());
    assertFalse(new ConfigStore(RuntimeEnvironment.getApplication()).isBackgroundWatchdogEnabled());

    first.setBackgroundWatchdogEnabled(true);
    assertTrue(new ConfigStore(RuntimeEnvironment.getApplication()).isBackgroundWatchdogEnabled());
    first.setBackgroundStartOnBoot(false);
    assertFalse(new ConfigStore(RuntimeEnvironment.getApplication()).isBackgroundStartOnBoot());
    assertTrue(new ConfigStore(RuntimeEnvironment.getApplication()).isBackgroundWatchdogEnabled());
  }

  @Test
  public void corruptedValuesFallBackToOff() {
    preferences.edit().putString(Constants.KEY_BACKGROUND_START_ON_BOOT, "lixo").commit();
    preferences.edit().putString(Constants.KEY_BACKGROUND_WATCHDOG, "lixo").commit();
    ConfigStore config = new ConfigStore(RuntimeEnvironment.getApplication());
    // Corrompido: fail-closed (OFF), nunca default-ON.
    assertFalse(config.isBackgroundStartOnBoot());
    assertFalse(config.isBackgroundWatchdogEnabled());
  }

  @Test
  public void corruptedBootFallsBackToOffNeverToDefaultOn() {
    // Presente mas ilegível (tipo errado): fail-closed, ignorando o default-ON de ausente.
    preferences.edit().putInt(Constants.KEY_BACKGROUND_START_ON_BOOT, 7).commit();
    assertTrue(preferences.contains(Constants.KEY_BACKGROUND_START_ON_BOOT));
    ConfigStore config = new ConfigStore(RuntimeEnvironment.getApplication());
    assertFalse(config.isBackgroundStartOnBoot());
  }

  @Test
  public void localPreferencesAreExcludedFromHostSettingsState() {
    ConfigStore config = new ConfigStore(RuntimeEnvironment.getApplication());
    config.setBackgroundStartOnBoot(true);
    config.setBackgroundWatchdogEnabled(true);
    config.setBackgroundBootArmed(true);
    config.recordBackgroundWatchdogRestart(12345L, 7);
    assertFalse(config.hostSettingsState().containsKey(Constants.KEY_BACKGROUND_START_ON_BOOT));
    assertFalse(config.hostSettingsState().containsKey(Constants.KEY_BACKGROUND_WATCHDOG));
    assertFalse(config.hostSettingsState().containsKey(Constants.KEY_BACKGROUND_BOOT_ARMED));
    assertFalse(config.hostSettingsState().containsKey(Constants.KEY_BACKGROUND_WATCHDOG_ATTEMPTS));
    assertFalse(
        config.hostSettingsState().containsKey(Constants.KEY_BACKGROUND_WATCHDOG_LAST_RESTART));
    assertFalse(
        config.hostSettingsState().containsKey(Constants.KEY_BACKGROUND_WATCHDOG_GENERATION));
  }

  @Test
  public void watchdogAttemptsRoundTripAndClear() {
    ConfigStore config = new ConfigStore(RuntimeEnvironment.getApplication());
    config.recordBackgroundWatchdogRestart(10_000L, 7);
    assertEquals(
        1, new ConfigStore(RuntimeEnvironment.getApplication()).getBackgroundWatchdogAttempts());
    assertEquals(
        10_000L,
        new ConfigStore(RuntimeEnvironment.getApplication()).getBackgroundWatchdogLastRestart());
    assertEquals(
        7L, new ConfigStore(RuntimeEnvironment.getApplication()).getBackgroundWatchdogGeneration());
    config.recordBackgroundWatchdogRestart(70_000L, 7);
    assertEquals(
        2, new ConfigStore(RuntimeEnvironment.getApplication()).getBackgroundWatchdogAttempts());
    config.clearBackgroundWatchdog();
    assertEquals(
        0, new ConfigStore(RuntimeEnvironment.getApplication()).getBackgroundWatchdogAttempts());
    assertEquals(
        0L,
        new ConfigStore(RuntimeEnvironment.getApplication()).getBackgroundWatchdogLastRestart());
  }

  @Test
  public void watchdogAttemptsResetOnNewGeneration() {
    ConfigStore config = new ConfigStore(RuntimeEnvironment.getApplication());
    config.recordBackgroundWatchdogRestart(10_000L, 7);
    config.recordBackgroundWatchdogRestart(70_000L, 8);
    assertEquals(
        1, new ConfigStore(RuntimeEnvironment.getApplication()).getBackgroundWatchdogAttempts());
    assertEquals(
        8L, new ConfigStore(RuntimeEnvironment.getApplication()).getBackgroundWatchdogGeneration());
  }

  @Test
  public void bootArmedRoundTrip() {
    ConfigStore config = new ConfigStore(RuntimeEnvironment.getApplication());
    config.setBackgroundBootArmed(true);
    assertTrue(new ConfigStore(RuntimeEnvironment.getApplication()).isBackgroundBootArmed());
    config.setBackgroundBootArmed(false);
    assertFalse(new ConfigStore(RuntimeEnvironment.getApplication()).isBackgroundBootArmed());
  }
}
