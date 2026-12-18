package com.deepseekharness.app.backup;

import org.junit.*;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import static org.junit.Assert.*;

public class SystemPluginStateTest {
  @Rule public TemporaryFolder temp = new TemporaryFolder();
  private final BackupFileSystem fs = new JvmBackupFileSystem();

  private void put(File root, String path, String text) throws Exception {
    File file = new File(root, path);
    Files.createDirectories(file.getParentFile().toPath());
    Files.writeString(file.toPath(), text);
  }

  @Test
  public void historicalFlagsCannotReinstallRetiredBundles() throws Exception {
    File profiles = temp.newFolder("retired");
    Map<String, Object> flags = new LinkedHashMap<>();
    for (String name : com.deepseekharness.app.util.BuiltinPluginRegistry.RETIRED)
      flags.put(name, Map.of("enabled", true, "disabled", false));
    assertEquals(
        0,
        SystemPluginState.apply(fs, profiles, Map.of("web", flags), new BackupControl(null), true));
    assertFalse(
        Files.readString(new File(profiles, "web/package.json").toPath())
            .contains("dsh-web-mobile"));
    flags.clear();
    flags.put("foreign", Map.of("enabled", true, "disabled", false));
    assertThrows(
        IOException.class,
        () ->
            SystemPluginState.apply(
                fs, profiles, Map.of("web", flags), new BackupControl(null), true));
  }

  @Test
  public void appliesOnlyIntentToActiveCandidateAndDropsOldBuiltinBytes() throws Exception {
    File profiles = temp.newFolder("profiles");
    put(
        profiles,
        "web/package.json",
        "{\"dependencies\":{\"user-plugin\":\"1\"},\"dsh\":{\"profile\":{\"bundles\":[\"user-plugin\",\"spig-dsh-toolkit\"]}}}");
    put(
        profiles,
        "web/node_modules/spig-dsh-toolkit/package.json",
        "{\"name\":\"spig-dsh-toolkit\",\"version\":\"old\"}");
    put(profiles, "web/node_modules/spig-dsh-toolkit/old.js", "old signed plugin bytes");
    Map<String, Object> state =
        Map.of("web", Map.of("spig-dsh-toolkit", Map.of("enabled", false, "disabled", true)));
    assertEquals(1, SystemPluginState.apply(fs, profiles, state, new BackupControl(null), false));
    assertFalse(new File(profiles, "web/node_modules/spig-dsh-toolkit").exists());
    assertTrue(new File(profiles, "web/node_modules/spig-dsh-toolkit.disabled").isFile());
    Map<String, Object> profile =
        BackupJson.read(
            Files.readAllBytes(new File(profiles, "web/package.json").toPath()),
            BackupLimits.MANIFEST);
    assertEquals(
        "link:/root/dsha-spig-dsh-toolkit",
        ((Map<?, ?>) profile.get("dependencies")).get("spig-dsh-toolkit"));
    assertFalse(
        ((List<?>) ((Map<?, ?>) ((Map<?, ?>) profile.get("dsh")).get("profile")).get("bundles"))
            .contains("spig-dsh-toolkit"));
    assertEquals("1", ((Map<?, ?>) profile.get("dependencies")).get("user-plugin"));
  }

  @Test
  public void missingWebProfileCanBeCreatedFromCurrentRuntimeContract() throws Exception {
    File profiles = new File(temp.newFolder(), "profiles");
    Map<String, Object> state =
        Map.of("web", Map.of("spig-dsh-toolkit", Map.of("enabled", true, "disabled", false)));
    assertEquals(1, SystemPluginState.apply(fs, profiles, state, new BackupControl(null), true));
    Map<String, Object> profile =
        BackupJson.read(
            Files.readAllBytes(new File(profiles, "web/package.json").toPath()),
            BackupLimits.MANIFEST);
    assertTrue(
        ((List<?>) ((Map<?, ?>) ((Map<?, ?>) profile.get("dsh")).get("profile")).get("bundles"))
            .contains("spig-dsh-toolkit"));
  }

  @Test
  public void legacyGraphWithoutStateRemainsCompatible() throws Exception {
    assertTrue(SystemPluginState.fromGraph(Map.of("version", 1L, "nodes", Map.of())).isEmpty());
  }

  @Test
  public void missingWebPackageCanBeCreatedInExistingDirectory() throws Exception {
    File profiles = temp.newFolder("existing-profiles");
    put(profiles, "web/user-data.txt", "keep");
    Map<String, Object> state =
        Map.of("web", Map.of("spig-dsh-toolkit", Map.of("enabled", true, "disabled", false)));
    assertEquals(1, SystemPluginState.apply(fs, profiles, state, new BackupControl(null), true));
    assertEquals("keep", Files.readString(new File(profiles, "web/user-data.txt").toPath()));
    assertTrue(new File(profiles, "web/package.json").isFile());
  }

  @Test
  public void existingNonFilePackageIsNeverReplaced() throws Exception {
    File profiles = temp.newFolder("conflicting-profiles");
    Files.createDirectories(new File(profiles, "web/package.json").toPath());
    Map<String, Object> state =
        Map.of("web", Map.of("spig-dsh-toolkit", Map.of("enabled", true, "disabled", false)));
    IOException error =
        assertThrows(
            IOException.class,
            () -> SystemPluginState.apply(fs, profiles, state, new BackupControl(null), true));
    assertEquals("PLUGIN_SYSTEM_PROFILE_MISSING", error.getMessage());
    assertTrue(new File(profiles, "web/package.json").isDirectory());
  }
}
