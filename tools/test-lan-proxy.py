#!/usr/bin/env python3
"""Exercise the production Java LAN proxy on host loopback sockets; no Android/device claims."""
import argparse
import os
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jdk', required=True)
    parser.add_argument('--gradle-home', required=True)
    parser.add_argument('--output', required=True)
    parser.add_argument('--baseline-proxy', help='optional pre-change LanProxyService source for regression evidence')
    args = parser.parse_args()
    output = Path(args.output).resolve()
    output.mkdir(parents=True, exist_ok=True)
    stubs = output / 'stubs'
    sources = {
        'android/content/Context.java': '''package android.content;
public class Context {
 public static final int MODE_PRIVATE = 0;
 private final java.util.Map<String,String> values = new java.util.concurrent.ConcurrentHashMap<>();
 public long firstInstallTime = System.currentTimeMillis();
 public long lastUpdateTime = firstInstallTime;
 public Context() {}
 public Context(String verifier) { values.put("lan_password_verifier_v1", verifier); }
 public Context getApplicationContext() { return this; }
 public String getPackageName() { return "io.github.sunsetrne.dsha.host"; }
 public <T> T getSystemService(Class<T> serviceClass) { return null; }
 public android.content.pm.PackageManager getPackageManager() { return new android.content.pm.PackageManager(firstInstallTime, lastUpdateTime); }
 public SharedPreferences getSharedPreferences(String name, int mode) { return new SharedPreferences() {
  public java.util.Map<String,?> getAll() { return new java.util.LinkedHashMap<>(values); }
  public boolean contains(String key) { return values.containsKey(key); }
  public String getString(String key, String fallback) { return values.getOrDefault(key, fallback); }
  public boolean getBoolean(String key, boolean fallback) {
   String value = values.get(key);
   return value == null ? fallback : Boolean.parseBoolean(value);
  }
  public int getInt(String key, int fallback) {
   try { String value = values.get(key); return value == null ? fallback : Integer.parseInt(value); }
   catch (RuntimeException bad) { return fallback; }
  }
  public Editor edit() { return new Editor() {
   public Editor putString(String key, String value) { values.put(key, value); return this; }
   public Editor putBoolean(String key, boolean value) { values.put(key, Boolean.toString(value)); return this; }
   public Editor putInt(String key, int value) { values.put(key, Integer.toString(value)); return this; }
    public Editor putLong(String key, long value) { values.put(key, Long.toString(value)); return this; }
    public Editor putFloat(String key, float value) { values.put(key, Float.toString(value)); return this; }
    public Editor putStringSet(String key, java.util.Set<String> value) { values.put(key, String.join(",", value)); return this; }
   public Editor remove(String key) { values.remove(key); return this; }
   public void apply() {}
   public boolean commit() { return true; }
  }; }
 }; }
}''',
        'android/content/SharedPreferences.java': '''package android.content;
public interface SharedPreferences {
 java.util.Map<String,?> getAll();
 boolean contains(String key);
 String getString(String key, String fallback);
 boolean getBoolean(String key, boolean fallback);
 int getInt(String key, int fallback);
 Editor edit();
 interface Editor { Editor putString(String key, String value); Editor putBoolean(String key, boolean value); Editor putInt(String key, int value); Editor putLong(String key, long value); Editor putFloat(String key, float value); Editor putStringSet(String key, java.util.Set<String> value); Editor remove(String key); void apply(); boolean commit(); }
}''',
        'android/content/pm/PackageManager.java': '''package android.content.pm;
public class PackageManager {
 public final long firstInstallTime;
 public final long lastUpdateTime;
 public PackageManager(long firstInstallTime, long lastUpdateTime) {
  this.firstInstallTime = firstInstallTime;
  this.lastUpdateTime = lastUpdateTime;
 }
 public PackageInfo getPackageInfo(String packageName, int flags) {
  PackageInfo info = new PackageInfo();
  info.firstInstallTime = firstInstallTime;
  info.lastUpdateTime = lastUpdateTime;
  return info;
 }
}''',
        'android/content/pm/PackageInfo.java': '''package android.content.pm;
public class PackageInfo {
 public long firstInstallTime;
 public long lastUpdateTime;
}''',
        'android/util/Log.java': '''package android.util;
public final class Log {
 public static final java.util.List<String> LINES = new java.util.concurrent.CopyOnWriteArrayList<>();
 private static int record(String tag, String message) { LINES.add(tag + " " + message); return 0; }
 public static int i(String tag, String message) { return record(tag, message); }
 public static int d(String tag, String message) { return record(tag, message); }
 public static int w(String tag, String message) { return record(tag, message); }
 public static int w(String tag, String message, Throwable error) { return record(tag, message); }
 public static int e(String tag, String message) { return record(tag, message); }
 public static int e(String tag, String message, Throwable error) { return record(tag, message); }
 public static int v(String tag, String message) { return record(tag, message); }
}''',
        'android/util/Base64.java': '''package android.util;
public final class Base64 {
 public static final int NO_WRAP = 2;
 public static String encodeToString(byte[] value, int flags) { return java.util.Base64.getEncoder().encodeToString(value); }
 public static byte[] decode(String value, int flags) { return java.util.Base64.getDecoder().decode(value); }
}''',
        'android/security/keystore/KeyProperties.java': '''package android.security.keystore;
public abstract class KeyProperties {
 public static final String KEY_ALGORITHM_AES = "AES";
 public static final int PURPOSE_ENCRYPT = 1;
 public static final int PURPOSE_DECRYPT = 2;
 public static final String BLOCK_MODE_GCM = "GCM";
 public static final String ENCRYPTION_PADDING_NONE = "NoPadding";
}''',
        'android/security/keystore/KeyGenParameterSpec.java': '''package android.security.keystore;
public final class KeyGenParameterSpec implements java.security.spec.AlgorithmParameterSpec {
 private KeyGenParameterSpec() {}
 public static final class Builder {
  public Builder(String alias, int purposes) {}
  public Builder setBlockModes(String... modes) { return this; }
  public Builder setEncryptionPaddings(String... paddings) { return this; }
  public Builder setRandomizedEncryptionRequired(boolean value) { return this; }
  public KeyGenParameterSpec build() { return new KeyGenParameterSpec(); }
 }
}''',
        'org/json/JSONException.java': '''package org.json;
public class JSONException extends Exception {
 public JSONException(String message) { super(message); }
 public JSONException(String message, Throwable cause) { super(message, cause); }
}''',
        'android/os/Build.java': '''package android.os;
public final class Build {
 public static final class VERSION { public static final int SDK_INT = 0; }
}''',
        'android/os/UserManager.java': '''package android.os;
public class UserManager {
 public boolean isUserUnlocked() { return true; }
}''',
        'android/net/Network.java': '''package android.net;
public class Network {
}''',
        'android/net/NetworkCapabilities.java': '''package android.net;
public class NetworkCapabilities {
 public static final int TRANSPORT_VPN = 4;
 public boolean hasTransport(int transport) { return false; }
}''',
        'android/net/LinkProperties.java': '''package android.net;
public class LinkProperties {
 public String getInterfaceName() { return null; }
 public java.util.List<java.net.InetAddress> getDnsServers() { return java.util.Collections.emptyList(); }
 public String getDomains() { return ""; }
}''',
        'android/net/ConnectivityManager.java': '''package android.net;
public class ConnectivityManager {
 public Network[] getAllNetworks() { return new Network[0]; }
 public NetworkCapabilities getNetworkCapabilities(Network network) { return null; }
 public LinkProperties getLinkProperties(Network network) { return null; }
}''',
        'android/security/KeyStoreException.java': '''package android.security;
public class KeyStoreException extends Exception {
 public KeyStoreException(String message) { super(message); }
 public boolean isTransientFailure() { return false; }
}''',
        'android/security/keystore/KeyPermanentlyInvalidatedException.java': '''package android.security.keystore;
public class KeyPermanentlyInvalidatedException extends java.security.GeneralSecurityException {
 public KeyPermanentlyInvalidatedException(String message) { super(message); }
}''',
        'android/security/keystore/UserNotAuthenticatedException.java': '''package android.security.keystore;
public class UserNotAuthenticatedException extends java.security.GeneralSecurityException {
 public UserNotAuthenticatedException(String message) { super(message); }
}''',
        'androidx/annotation/RequiresApi.java': '''package androidx.annotation;
public @interface RequiresApi {
 int value() default 1;
}''',
        'com/deepseekharness/app/runtime/RuntimeHostPorts.java': '''package com.deepseekharness.app.runtime;
public final class RuntimeHostPorts {
 private RuntimeHostPorts() {}
 public static final class Settings {
  public Settings(String mode, boolean proroot, boolean staticLoader, boolean noSeccomp) {}
 }
}''',
        'com/deepseekharness/app/util/ColdInstallPlan.java': '''package com.deepseekharness.app.util;
public final class ColdInstallPlan {
 private ColdInstallPlan() {}
 public enum Mode {
  PROROOT_DYNAMIC("proroot", false);
  public final String runtime;
  public final boolean noSeccomp;
  Mode(String runtime, boolean noSeccomp) { this.runtime = runtime; this.noSeccomp = noSeccomp; }
 }
}''',
        'org/json/JSONObject.java': '''package org.json;
public class JSONObject {
 public static final Object NULL = new Object();
 private final java.util.Map<String,Object> values = new java.util.LinkedHashMap<>();
 public JSONObject() {}
 public JSONObject(String raw) throws JSONException { if (raw == null) throw new JSONException("null"); }
 public boolean has(String key) { return values.containsKey(key); }
 public Object opt(String key) { return values.get(key); }
 public String optString(String key) { Object value = values.get(key); return value == null || value == NULL ? "" : String.valueOf(value); }
 public String optString(String key, String fallback) { Object value = values.get(key); return value == null || value == NULL ? fallback : String.valueOf(value); }
 public boolean optBoolean(String key) { return optBoolean(key, false); }
 public boolean optBoolean(String key, boolean fallback) {
  Object value = values.get(key);
  if (value instanceof Boolean) return (Boolean) value;
  if (value instanceof String) { String text = ((String) value).trim(); if ("true".equalsIgnoreCase(text)) return true; if ("false".equalsIgnoreCase(text)) return false; }
  return fallback;
 }
 public JSONObject put(String key, Object value) { values.put(key, value == null ? NULL : value); return this; }
 public JSONObject put(String key, boolean value) { values.put(key, value); return this; }
 public JSONObject put(String key, int value) { values.put(key, value); return this; }
 public JSONObject put(String key, long value) { values.put(key, value); return this; }
}''',
        'com/deepseekharness/app/bridge/LocalNetworkAccess.java': '''package com.deepseekharness.app.bridge;
public final class LocalNetworkAccess {
 public static boolean granted(android.content.Context context) { return true; }
}''',
        'com/deepseekharness/app/BuildConfig.java': '''package com.deepseekharness.app;
public final class BuildConfig {
 public static final String APPLICATION_ID = "io.github.sunsetrne.dsha.host";
 public static final boolean DEBUG = true;
}''',
        'com/deepseekharness/app/util/UiMessages.java': '''package com.deepseekharness.app.util;
public final class UiMessages {
 public static final java.util.Map<String,String> EN = java.util.Map.of();
 public static java.util.Map<String,String> forLanguage(String language) { return EN; }
 public static String[] formatsForLanguage(String language) { return new String[0]; }
}''',
    }
    for name, value in sources.items():
        target = stubs / name
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(value, encoding='utf-8')
    cache = Path(args.gradle_home) / 'caches/modules-2/files-2.1'
    dependencies = []
    for group, name, version in [('junit', 'junit', '4.13.2'), ('org.hamcrest', 'hamcrest-core', '1.3')]:
        matches = list((cache / group / name / version).glob('**/*.jar'))
        if len(matches) != 1:
            raise RuntimeError('EXACT_JVM_DEPENDENCY_REQUIRED:' + name)
        dependencies.extend(matches)
    cp = os.pathsep.join(map(str, dependencies))
    classes = output / 'classes'
    classes.mkdir(exist_ok=True)
    overrides = output / 'overrides'
    if args.baseline_proxy:
        target = overrides / 'com/deepseekharness/app/LanProxyService.java'
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(Path(args.baseline_proxy).read_bytes())
    suffix = '.exe' if os.name == 'nt' else ''
    jdk = Path(args.jdk) / 'bin'
    tests = ['LanAuthTest', 'util.SocketDispatchTest', 'util.HttpProtocolTest', 'util.LanNetworkStateTest', 'util.LanAddressPolicyTest', 'util.LanAccessPresentationTest',
             'util.BridgePortPolicyTest', 'util.LanPortPolicyTest', 'util.LanCookieHeaderTest', 'util.LanDevicePairingTest', 'util.LanRememberContractTest', 'util.LanModeTest', 'util.LanInterfacePolicyTest', 'util.LanConsentTest', 'util.LanHealthSnapshotTest', 'util.LanLogDedupeTest', 'util.WebPortPolicyTest', 'util.WebPortSettingsTest', 'util.ConfigInputTest']
    test_sources = [ROOT / 'app/src/test/java/com/deepseekharness/app' / (name.replace('.', '/') + '.java') for name in tests]
    command = [str(jdk / ('javac' + suffix)), '-encoding', 'UTF-8', '--release', '17', '-cp', cp,
               '-d', str(classes), '-sourcepath', os.pathsep.join(map(str, [stubs, overrides, ROOT / 'app/src/main/java', ROOT / 'app/src/test/java'])),
               str(ROOT / 'tools/fixtures/lan-proxy-host/LanProxyHostTest.java'), *map(str, test_sources)]
    subprocess.run(command, check=True, timeout=90)
    subprocess.run([str(jdk / ('java' + suffix)), '-Dfile.encoding=UTF-8', '-cp', str(classes) + os.pathsep + cp,
                    'org.junit.runner.JUnitCore', 'com.deepseekharness.app.LanProxyHostTest',
                    *['com.deepseekharness.app.' + name for name in tests]], check=True, timeout=90)
    print('PASS production LAN proxy sockets and HTTP/auth/dispatch regressions. Android context/log/local-network permission are stubs; no phone/network-switch or APK claim.')


if __name__ == '__main__':
    main()
