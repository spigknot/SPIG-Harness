#!/usr/bin/env python3
"""SIG-DSHA 更新隔离回归契约（circunscrito, sem Gradle/dispositivo）。

Travas desta rodada (atualizar DSH oficial sem novo APK):
1. 受管 DSH 只能随 APK 来（ManagedRuntimeAssets.stage 只读 getPackageCodePath）；
   DSH 更新链无 npm @latest、无网络安装（trial/rollback/host único preservados）。
2. SIG APK（br.gov.sp.pcsp.launcher）不能成为 DSHA 上游候选：
   feed 身份（包名 + 完整签名集）与安装时双重核对，来源 allowlist 不含 SIG。
3. Lab sem canal：自动联网检查受用户开关 check_update 门控（默认开，上游有通道；
   无通道 Lab 必须关闭），仓库链接收敛在 Constants 单点，fork 覆盖单点即可。

约定的 SIG 上游包名仅作“绝不在 allowlist/候选链出现”的否定断言，不新增信任。

RED 证据：本文件曾含 test_standalone_dsh_update_path_exists 探针，
运行失败 STANDALONE_DSH_FEED_MISSING（独立 DSH 通道尚不存在），
结论移入 docs/design/dsh-update-without-apk-20261208/ 作为明确阻塞项；
此处仅锁定当前安全行为，保持全绿。
"""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SIG_PKG = 'br.gov.sp.pcsp.launcher'


def read(rel):
    return (ROOT / rel).read_text(encoding='utf-8')


def test_managed_stage_source_is_apk_only():
    src = read('app/src/main/java/com/deepseekharness/app/runtime/ManagedRuntimeAssets.java')
    assert 'getPackageCodePath' in src, 'STAGE_APK_SOURCE_MISSING'
    assert 'assets/dsh-runtime.bin' in src, 'STAGE_RUNTIME_BIN_MISSING'
    for forbidden in ('HttpURLConnection', 'openConnection', '@latest', 'registry.npmjs.org'):
        assert forbidden not in src, 'STAGE_NETWORK_SOURCE_FORBIDDEN:' + forbidden


def test_no_npm_latest_in_dsh_update_chain():
    chain = [
        'app/src/main/java/com/deepseekharness/app/runtime/ManagedRuntimeAssets.java',
        'app/src/main/java/com/deepseekharness/app/runtime/RuntimeInstallationState.java',
        'app/src/main/java/com/deepseekharness/app/runtime/RuntimeTrial.java',
        'app/src/main/java/com/deepseekharness/app/backup/ManagedRuntimeTransaction.java',
        'app/src/main/java/com/deepseekharness/app/backup/HostDataTransaction.java',
        'app/src/main/java/com/deepseekharness/app/core/EnvironmentMaintenance.java',
    ]
    for rel in chain:
        src = read(rel)
        assert '@latest' not in src, 'NPM_LATEST_FORBIDDEN:' + rel
        assert 'npm install' not in src.lower(), 'NPM_INSTALL_FORBIDDEN:' + rel


def test_sig_apk_cannot_become_upstream_candidate():
    manifest = read('app/src/main/java/com/deepseekharness/app/util/UpdateManifest.java')
    policy = read('app/src/main/java/com/deepseekharness/app/util/UpdatePolicy.java')
    engine = read('app/src/main/java/com/deepseekharness/app/core/UpdateEngine.java')
    locations = read('app/src/main/java/com/deepseekharness/app/util/UpdateLocations.java')
    # Feed:包名 + 完整签名集必须同时匹配已安装身份，否则返回空候选。
    assert 'feedIdentityMatches' in manifest, 'FEED_IDENTITY_GATE_MISSING'
    assert 'installedPackage.equals(packageName)' in policy, 'FEED_PACKAGE_GATE_MISSING'
    assert 'installedSignersMatch' in policy, 'FEED_SIGNER_GATE_MISSING'
    # 安装前：包名相等 + 版本更大 + 完整签名集相等，子集不受信。
    assert 'installed.packageName.equals(next.packageName)' in engine, 'INSTALL_PACKAGE_GATE_MISSING'
    assert 'installedSignersMatch(oldHashes, newHashes)' in engine, 'INSTALL_SIGNER_GATE_MISSING'
    assert 'code != release.versionCode || code <= BuildConfig.VERSION_CODE' in engine, \
        'INSTALL_VERSION_GATE_MISSING'
    # 来源 allowlist：仅 dsha.cc 下载路径与 DSH-APP/DSHA GitHub Release APK 路径。
    assert 'dsh-app/dsha' in locations, 'ARTIFACT_ALLOWLIST_MISSING'
    for src, name in ((manifest, 'UpdateManifest'), (policy, 'UpdatePolicy'),
                      (engine, 'UpdateEngine'), (locations, 'UpdateLocations')):
        assert SIG_PKG not in src, 'SIG_PKG_ALLOWLISTED:' + name


def test_lab_without_channel_has_no_auto_network():
    config = read('app/src/main/java/com/deepseekharness/app/core/ConfigStore.java')
    main = read('app/src/main/java/com/deepseekharness/app/ui/MainActivity.java')
    engine = read('app/src/main/java/com/deepseekharness/app/core/UpdateEngine.java')
    constants = read('app/src/main/java/com/deepseekharness/app/util/Constants.java')
    # 自动检查受用户开关门控，Lab 无通道关闭该开关即无自动联网；每进程至多一次。
    assert 'isCheckUpdate' in config, 'CHECK_UPDATE_FLAG_MISSING'
    assert 'checkOnStartup(config.isCheckUpdate())' in main, 'STARTUP_CHECK_GATE_MISSING'
    assert 'startupChecked' in engine, 'STARTUP_ONCE_GUARD_MISSING'
    # 仓库链接单点收敛，fork 覆盖 Constants 即可（上游值在此锁定以显式暴露分叉）。
    assert 'REPOSITORY_URL' in constants, 'REPOSITORY_URL_MISSING'
    assert 'https://github.com/DSH-APP/DSHA' in constants, 'UPSTREAM_REPOSITORY_CHANGED'
    assert 'SITE_HOST = "dsha.cc"' in constants, 'UPSTREAM_SITE_HOST_CHANGED'


def main():
    test_managed_stage_source_is_apk_only()
    print('managed_stage_apk_only: PASS')
    test_no_npm_latest_in_dsh_update_chain()
    print('no_npm_latest_in_chain: PASS')
    test_sig_apk_cannot_become_upstream_candidate()
    print('sig_apk_isolation: PASS')
    test_lab_without_channel_has_no_auto_network()
    print('lab_no_auto_network: PASS')


if __name__ == '__main__':
    main()
