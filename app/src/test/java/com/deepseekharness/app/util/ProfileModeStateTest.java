package com.deepseekharness.app.util;

import static org.junit.Assert.*;
import java.util.List;
import org.junit.Test;

/** --profile-state 文本契约的纯解析：成功、缺行、坏 token 与切换回执。 */
public class ProfileModeStateTest {
  @Test
  public void parsesOfficialSnapshot() {
    String output =
        "PROFILE_STATE_BUNDLES: @deepseek-ai/dsh-base @deepseek-ai/dsh-web-app\n"
            + "PROFILE_STATE_DISABLED: dsh-app-integration dsh-web-mobile\n"
            + "PROFILE_STATE_OK\n";
    ProfileModeState.Snapshot snapshot = ProfileModeState.parse(output);
    assertNotNull(snapshot);
    assertEquals(
        List.of("@deepseek-ai/dsh-base", "@deepseek-ai/dsh-web-app"), snapshot.bundles);
    assertEquals(List.of("dsh-app-integration", "dsh-web-mobile"), snapshot.disabled);
    assertEquals(DshaProfileMode.Kind.OFFICIAL, snapshot.kind());
  }

  @Test
  public void parsesDshaSnapshot() {
    String bundles =
        "@deepseek-ai/dsh-base @deepseek-ai/dsh-web-app "
            + String.join(" ", DshaProfileMode.bulkNames(List.of()));
    ProfileModeState.Snapshot snapshot =
        ProfileModeState.parse(
            "PROFILE_STATE_BUNDLES: " + bundles + "\nPROFILE_STATE_DISABLED:\nPROFILE_STATE_OK\n");
    assertNotNull(snapshot);
    assertEquals(DshaProfileMode.Kind.DSHA, snapshot.kind());
  }

  @Test
  public void rejectsMissingLinesAndBadTokens() {
    assertNull(ProfileModeState.parse(null));
    assertNull(ProfileModeState.parse("PROFILE_STATE_BUNDLES: a\nPROFILE_STATE_OK\n"));
    assertNull(
        ProfileModeState.parse("PROFILE_STATE_BUNDLES: a\nPROFILE_STATE_DISABLED:\n"));
    assertNull(
        ProfileModeState.parse(
            "PROFILE_STATE_BUNDLES: @deepseek-ai/dsh-base bad!name\n"
                + "PROFILE_STATE_DISABLED:\nPROFILE_STATE_OK\n"));
    assertNull(
        ProfileModeState.parse(
            "PROFILE_STATE_BUNDLES: @deepseek-ai/dsh-base\n"
                + "PROFILE_STATE_DISABLED:\nPROFILE_STATE_OK\n"
                + "BUILTIN_REGISTER_FAIL: x"));
  }

  @Test
  public void switchReceipt() {
    assertTrue(ProfileModeState.switchCompleted("PROFILE_MODE_OFFICIAL_OK: x"));
    assertTrue(ProfileModeState.switchCompleted("... PROFILE_MODE_DSHA_OK ..."));
    assertFalse(ProfileModeState.switchCompleted("PROFILE_MODE_OFFICIAL_FAIL: x"));
    assertFalse(ProfileModeState.switchCompleted(null));
  }

  @Test
  public void validNamesMirrorGuest() {
    assertTrue(DshaProfileMode.isValidName("dsh-web-mobile"));
    assertTrue(DshaProfileMode.isValidName("@deepseek-ai/dsh-web-app"));
    assertFalse(DshaProfileMode.isValidName("bad name"));
    assertFalse(DshaProfileMode.isValidName("bad!name"));
    assertFalse(DshaProfileMode.isValidName(null));
  }
}
