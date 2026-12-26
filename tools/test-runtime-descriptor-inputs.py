#!/usr/bin/env python3
"""Validate the shared installer/identity manifest and Gradle consumer contract."""
import re
import json
from pathlib import Path
from runtime_input_contract import load, asset_paths, launcher_paths
import importlib.util

ROOT = Path(__file__).resolve().parents[1]
spec = load(ROOT)
# 地址、授权和监听生命周期共同决定代理行为，缺一项都不能接受旧身份。
lan_sources = {'LanProxyService.java', 'util/LanAddressPolicy.java', 'util/LanBindingBatch.java',
               'util/LanInterfacePolicy.java', 'util/LanNetworkState.java', 'util/LanPortPolicy.java'}
launchers = launcher_paths(ROOT, spec)
missing_lan = lan_sources.difference(launchers)
if missing_lan:
    raise SystemExit('MISSING_LAN_LAUNCHERS: ' + ', '.join(sorted(missing_lan)))
checker_spec = importlib.util.spec_from_file_location('descriptor_source_checker',
                                                     ROOT / 'tools/verify-runtime-descriptor-source.py')
checker = importlib.util.module_from_spec(checker_spec)
checker_spec.loader.exec_module(checker)
source_proof = checker.verify(ROOT)
installer = (ROOT / 'app/src/main/java/com/deepseekharness/app/runtime/RuntimeTools.java').read_text(encoding='utf8')
if '"managed-runtime-inputs.json"' not in installer or 'manifest.getJSONArray("installs")' not in installer:
    raise SystemExit('RuntimeTools 未消费受管输入契约')
descriptor = json.loads((ROOT / 'app/src/main/assets/runtime-descriptor.json').read_text(encoding='utf8'))
identified = set(descriptor['inputs'])
reads = set(re.findall(r'(?:assetText|patchClientModule)\(context,\s*(?:rootfs,\s*)?"([^"]+)"', installer))
reads.discard('runtime-descriptor.json')
if reads - identified:
    raise SystemExit('实际补丁资产未进入运行时身份: ' + ','.join(sorted(reads - identified)))
builtin_registry = json.loads((ROOT / 'app/src/main/assets/builtin-plugins.json').read_text(encoding='utf8'))
builtin_names = {row['name'] for row in builtin_registry['plugins'] if not row.get('internal')}
def split_builtin_asset(asset):
    parts = asset.split('/')
    if len(parts) >= 4 and parts[1].startswith('@'):
        return parts[1] + '/' + parts[2], '/'.join(parts[3:])
    return parts[1], '/'.join(parts[2:])

installed_names = {split_builtin_asset(row['asset'])[0] for row in spec['installs'] if row['asset'].startswith('builtin-plugins/')}
if builtin_names != installed_names:
    raise SystemExit('签名内置插件声明与安装表不同')
for row in spec['installs']:
    if row['asset'].startswith('builtin-plugins/'):
        name, suffix = split_builtin_asset(row['asset'])
        directory = next(item['guestDirectory'] for item in builtin_registry['plugins'] if item['name'] == name)
        if not directory.startswith('/root/dsha-') or row['target'] != directory[1:] + '/' + suffix:
            raise SystemExit('内置插件安装目标与既有实体契约不同')
gradle = (ROOT / 'app/build.gradle').read_text(encoding='utf8')
task = gradle.split('def prepareRuntimeDescriptor = tasks.register("prepareRuntimeDescriptor", Exec) {', 1)[1].split('def verifyRuntimeDescriptorInputs', 1)[0]
for required in ['inputs.file(runtimeInputContractFile)', 'runtimeInputContract.assetFiles', 'runtimeInputContract.installs', 'runtimeInputContract.assetTrees', 'runtimeInputContract.launcherTrees', 'runtimeInputContract.launcherSources', 'tools/runtime_input_contract.py', 'tools/dsh-runtime/package.json']:
    if required not in task:
        raise SystemExit('Gradle 未消费完整输入契约: ' + required)
print(f'单源运行时输入契约通过：{len(spec["installs"])} 安装项、{len(identified)} 资产、{len(launchers)} 启动输入；缺失离线归档待完整 package 核验：{source_proof["deferredArchives"]}')
