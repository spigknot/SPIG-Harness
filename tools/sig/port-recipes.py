#!/usr/bin/env python3
"""Rebind managed patch recipes to the locked DSH after a reviewed port.

Only metadata is written: dshVersion, sourceSha256, packageIntegrity and packageVersion.
A module is rebound only when its complete ordered chain applies to the pristine npm
bytes, so a lost anchor is reported and never papered over. A matching anchor is not a
semantic review: the inserted code still has to be read against the new upstream.
"""
import argparse
import hashlib
import importlib.util
import json
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / 'app/src/main/assets'
sys.path.insert(0, str(ROOT / 'tools'))
from runtime_stable_patches import apply, load_chains  # noqa: E402


def read(path):
    return json.loads(path.read_text(encoding='utf-8'))


def write(path, value):
    path.write_bytes((json.dumps(value, ensure_ascii=False, indent=2) + '\n').encode('utf-8'))


def rebind(recipe, version, data, integrity):
    recipe['dshVersion'] = version
    digest = hashlib.sha256(data).hexdigest()
    for key in ('sourceSha256', 'canonicalSourceSha256'):
        if key in recipe:
            recipe[key] = digest
    if 'packageIntegrity' in recipe:
        recipe['packageIntegrity'] = integrity
    if 'packageVersion' in recipe:
        recipe['packageVersion'] = version
    return recipe


def bind_builder_recipes(modules, version, packages):
    """The builder checks these versions itself, so they move before the chains are applied."""
    for name in ('workspace-directory-policy-patch.json', 'rc1-settings-migration-patch.json',
                 'conversation-materialized-patch.json', 'deepseek-messages-compat-patch.json',
                 'lexical-claim-patch.json', 'client-combo-patch.json', 'pdf-compat-patch.json'):
        recipe = read(ASSETS / name)
        module = recipe.get('module')
        if module is None:
            recipe['dshVersion'] = version
        else:
            rebind(recipe, version, (modules / module).read_bytes(),
                   packages['node_modules/' + module.split('/lib/')[0]]['integrity'])
        write(ASSETS / name, recipe)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('modules', type=Path, help='pristine node_modules installed from the lock')
    parser.add_argument('--write', action='store_true')
    args = parser.parse_args()
    version = read(ROOT / 'tools/dsh-runtime/package.json')['dependencies']['@deepseek-ai/dsh']
    if read(args.modules / '@deepseek-ai/dsh/package.json')['version'] != version:
        raise SystemExit('PORT_MODULES_VERSION')
    packages = read(ROOT / 'tools/dsh-runtime/package-lock.json')['packages']
    registry_path = ASSETS / 'runtime-patches.json'
    registry = read(registry_path)
    chains, _ = load_chains(ASSETS, registry['dshVersion'])
    if args.write:
        bind_builder_recipes(args.modules, version, packages)
    spec = importlib.util.spec_from_file_location('builder', ROOT / 'tools/build-dsh-runtime.py')
    builder = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(builder)
    failed, bound = [], 0
    for module, chain in sorted(chains.items()):
        source = args.modules / module
        if not source.is_file():
            failed.append((module, 'module missing'))
            continue
        raw = source.read_bytes()
        try:
            data = builder.patched_content(Path(module), raw)
        except ValueError as error:
            failed.append((module, 'builder: ' + str(error)))
            data = raw
        for step in chain:
            try:
                data = apply(data, [step])
            except ValueError as error:
                text = data.decode('utf-8')
                lost = [i for i, (before, _) in enumerate(step[1], 1) if text.count(before) != 1]
                failed.append((module, '%s lost=%s' % (error, lost)))
        integrity = packages['node_modules/' + module.split('/lib/')[0]]['integrity']
        if any(target == module for target, _ in failed):
            continue
        if apply(data, chain) != data:
            failed.append((module, 'unstable on second application'))
            continue
        for name, _, _ in chain:
            metadata = rebind(read(ASSETS / name), version, raw, integrity)
            if name == 'deepseek-web-search-headers-patch.json':
                metadata['patchedSha256'] = hashlib.sha256(data).hexdigest()
            if args.write:
                write(ASSETS / name, metadata)
            elif metadata != read(ASSETS / name):
                failed.append((module, name + ': stale metadata'))
            bound += 1
    print('recipes', bound, 'failures', len(failed))
    for module, reason in failed:
        print('FAIL', module, reason)
    if args.write:
        if failed:
            raise SystemExit('PORT_INCOMPLETE: metadata written for review; do not build')
        registry['dshVersion'] = version
        write(registry_path, registry)
    raise SystemExit(1 if failed else 0)


if __name__ == '__main__':
    main()
