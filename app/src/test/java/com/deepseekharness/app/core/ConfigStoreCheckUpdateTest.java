package com.deepseekharness.app.core;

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

/** SPIG-Harness: sem canal de atualização APK — padrão é não consultar a rede. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, manifest = Config.NONE, application = android.app.Application.class)
public final class ConfigStoreCheckUpdateTest {
  private SharedPreferences preferences;

  @Before
  public void clearCheckUpdatePreference() {
    preferences =
        RuntimeEnvironment.getApplication()
            .getSharedPreferences(Constants.PREFS, Context.MODE_PRIVATE);
    preferences.edit().remove(Constants.KEY_CHECK_UPDATE).commit();
  }

  @After
  public void restoreCheckUpdatePreference() {
    preferences.edit().remove(Constants.KEY_CHECK_UPDATE).commit();
  }

  @Test
  public void missingPreferenceDefaultsToOff() {
    assertFalse(new ConfigStore(RuntimeEnvironment.getApplication()).isCheckUpdate());
  }

  @Test
  public void explicitChoiceSurvivesAConfigStoreReload() {
    ConfigStore first = new ConfigStore(RuntimeEnvironment.getApplication());
    first.setCheckUpdate(true);
    assertTrue(new ConfigStore(RuntimeEnvironment.getApplication()).isCheckUpdate());
    first.setCheckUpdate(false);
    assertFalse(new ConfigStore(RuntimeEnvironment.getApplication()).isCheckUpdate());
  }
}
