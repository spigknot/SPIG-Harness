#!/usr/bin/env python3
"""SPIG-Harness sem canal (spigknot/SPIG-Harness)：atualizador APK não consulta a rede；usuário é informado。

Trava de regressão de FONTE — não é prova de comportamento. O comportamento real é
coberto pela suíte JVM (UpdateEngineNoChannelTest, ConfigStoreCheckUpdateTest e a
suíte upstream UpdateEngineCheckTest/UpdatePolicyTest/UpdateManifestTest via DI),
não executada nesta rodada (sem Gradle simultâneo)；ver docs/design/dsh-update-without-apk-20261208/.

Travas aqui:
1. 受管 DSH 只能随 APK 来（stage 只读 getPackageCodePath）；DSH 更新链无 @latest/网络安装。
2. SPIG-Harness por padrão não consulta: ConfigStore default false；UpdateEngine.get() fixa NO_FEED；
   check() com feed vazio retorna mensagem com link do fork e abre zero conexões。
3. REPOSITORY_URL aponta para o fork。
Ausência registrada corretamente: não existe canal independente de DSH
(dsh-runtime novo só chega dentro de APK novo；nenhum feed de runtime no UpdateLocations)。
"""
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
FORK_URL = 'https://github.com/spigknot/SPIG-Harness'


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


def test_lab_off_by_default():
    config = read('app/src/main/java/com/deepseekharness/app/core/ConfigStore.java')
    assert 'KEY_CHECK_UPDATE, false' in config, 'CHECK_UPDATE_DEFAULT_MUST_BE_OFF'
    assert 'KEY_CHECK_UPDATE, true' not in config, 'CHECK_UPDATE_DEFAULT_LEAK'
    main = read('app/src/main/java/com/deepseekharness/app/ui/MainActivity.java')
    assert 'checkOnStartup(config.isCheckUpdate())' in main, 'STARTUP_CHECK_GATE_MISSING'


def test_lab_no_channel_never_touches_network():
    engine = read('app/src/main/java/com/deepseekharness/app/core/UpdateEngine.java')
    assert 'NO_FEED = ""' in engine, 'NO_FEED_MISSING'
    assert 'setFeedOverride' in engine, 'FEED_OVERRIDE_SEAM_MISSING'
    assert 'activeFeed' in engine, 'ACTIVE_FEED_MISSING'
    assert 'noChannelMessage' in engine, 'NO_CHANNEL_MESSAGE_MISSING'
    assert 'transport.open(feed' in engine, 'FEED_MUST_FLOW_THROUGH_OVERRIDE'
    assert 'instance.disableChannel()' in engine, 'LAB_DEFAULT_WIRING_MISSING'
    assert 'feedOverride = NO_FEED;' in engine, 'LAB_DEFAULT_WIRING_MISSING'
    assert 'return noChannelMessage()' in engine, 'NO_CHANNEL_EARLY_RETURN_MISSING'


def test_repository_points_to_fork():
    constants = read('app/src/main/java/com/deepseekharness/app/util/Constants.java')
    assert FORK_URL in constants, 'REPOSITORY_URL_MUST_POINT_TO_FORK'
    assert 'https://github.com/DSH-APP/DSHA' not in constants, 'UPSTREAM_REPOSITORY_LEAK'


def test_registered_in_host_tests_manifest():
    manifest = json.loads((ROOT / 'tools/host-tests.manifest.json').read_text(encoding='utf-8'))
    paths = [entry['path'] for entry in manifest['tests']]
    assert 'tools/test-lab-update-no-channel.py' in paths, 'MANIFEST_REGISTRATION_MISSING'


def main():
    test_managed_stage_source_is_apk_only()
    print('managed_stage_apk_only: PASS')
    test_no_npm_latest_in_dsh_update_chain()
    print('no_npm_latest_in_chain: PASS')
    test_lab_off_by_default()
    print('lab_off_by_default: PASS')
    test_lab_no_channel_never_touches_network()
    print('lab_no_channel_no_network: PASS')
    test_repository_points_to_fork()
    print('repository_points_to_fork: PASS')
    test_registered_in_host_tests_manifest()
    print('manifest_registered: PASS')


if __name__ == '__main__':
    main()
