#!/usr/bin/env python3
"""Pinned historical V1 marker guard and current V3 idempotence for welcome notices.

The F10 V1 recipe stays byte-pinned, but its 0.2.1-rc.2 canonical build is not
retained in this checkout. The 0.3.0-rc.5 raw module is a different module; the
historical recipe anchors are asserted absent from it, so the real F10 V1 ->
V3 upgrade is not replayed here. The obsolete predecessor is only a synthetic
old-marker document. Python archive preparation and the production Java patch
chain are exercised on the canonical 0.3 module, the synthetic stale marker and
the current V3 result. No Android/device/profile/socket/network access, and no
APK or runtime archive is generated.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

import runtime_stable_patches

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / 'app/src/main/assets'
OLD_RECIPE = ROOT / 'tools/fixtures/welcome-notice-v1-patch.json'
OLD_SHA256 = 'de03bfcd64a00718c5576c25505b14e05af5a38b56ecee2d800dfe6e3c66bde0'
OLD_DSH_VERSION = '0.2.1-rc.2'
OLD_SOURCE_SHA256 = '190498e15358bcd3fe6810fe6368023a20b0403e3ea493bc979eca9bdb593b28'
OLD_MARKERS = ['DSHA_WELCOME_NOTICE_RC2_V1', 'DSHA_WELCOME_STORE_RC2_V1']
CURRENT_DSH_VERSION = '0.3.0-rc.5'
CURRENT_SOURCE_SHA256 = '2ce084454c66530ad564bade4c693019b9d42c0e9d54fe8f0941a22189518644'
CURRENT_MARKERS = ['DSHA_WELCOME_NOTICE_RC2_V1', 'DSHA_WELCOME_STORE_RC2_V3']

JAVA = r'''
import com.deepseekharness.app.util.ManagedPatchChain;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

public final class WelcomePatchUpgradeFixture {
  private static void require(boolean okay, String why) {
    if (!okay) throw new AssertionError(why);
  }

  public static void main(String[] args) throws Exception {
    Path root = Path.of(args[0]);
    var parts = new ArrayList<ManagedPatchChain.Patch>();
    int count = Integer.parseInt(Files.readString(root.resolve("count.txt")));
    for (int index = 0; index < count; index++) {
      parts.add(new ManagedPatchChain.Patch(
          Files.readString(root.resolve("before-" + index + ".txt")),
          Files.readString(root.resolve("after-" + index + ".txt"))));
    }
    String canonical = Files.readString(root.resolve("canonical.js"));
    String stale = Files.readString(root.resolve("synthetic-stale.txt"));
    String expected = Files.readString(root.resolve("current-v3.js"));
    var current = new ManagedPatchChain.Recipe("welcome", parts,
        Files.readAllLines(root.resolve("current-markers.txt")));
    var legacy = new ManagedPatchChain.Recipe("welcome", parts,
        Files.readAllLines(root.resolve("old-markers.txt")));
    String skipped = ManagedPatchChain.apply(stale, List.of(legacy), () -> {
      throw new AssertionError("legacy markers negative must reproduce the old skip");
    });
    require(skipped.equals(stale) && !skipped.equals(expected),
        "negative control: legacy markers must skip the synthetic stale marker module");
    String fresh = ManagedPatchChain.apply(canonical, List.of(current), () -> {
      throw new AssertionError("fresh 0.3 canonical must not need restoring");
    });
    require(fresh.equals(expected), "fresh 0.3 canonical must become the complete current V3");
    boolean rejected = false;
    try {
      ManagedPatchChain.apply(stale, List.of(current), () -> null);
    } catch (IOException failure) {
      rejected = "PATCH_CANONICAL_MISSING".equals(failure.getMessage());
    }
    require(rejected, "synthetic stale marker module must fail when canonical is unavailable");
    AtomicInteger restores = new AtomicInteger();
    String upgraded = ManagedPatchChain.apply(stale, List.of(current), () -> {
      restores.incrementAndGet();
      return canonical;
    });
    require(upgraded.equals(expected), "synthetic stale marker module must be rebuilt from current canonical V3");
    require(restores.get() == 1, "one complete canonical repair is required for the synthetic stale predecessor");
    String again = ManagedPatchChain.apply(upgraded, List.of(current), () -> {
      throw new AssertionError("current V3 must be idempotent without a canonical read");
    });
    require(again.equals(expected), "current V3 changed on a second application");
    System.out.println("PASS Java: legacy-marker negative, fresh canonical, stale rejection, canonical repair, V3 idempotence");
  }
}
'''


def sha(data):
    return hashlib.sha256(data).hexdigest()


def apply_recipe(data, recipe):
    text = data.decode('utf-8')
    for patch in recipe['patches']:
        if text.count(patch['before']) != 1:
            raise AssertionError('historical/canonical anchor is not unique')
        text = text.replace(patch['before'], patch['after'])
    return text.encode('utf-8')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--module', type=Path, help='locked original 0.3.0-rc.5 raw lib/client.js')
    parser.add_argument('--jdk', type=Path, help='JDK 17 home (otherwise JAVA_HOME/PATH)')
    parser.add_argument('--out-dir', type=Path, help='generated fixture directory (default app/build)')
    args = parser.parse_args()
    if sys.flags.optimize:
        raise RuntimeError('TEST_ASSERTIONS_REQUIRE_UNOPTIMIZED_PYTHON')
    historical_bytes = OLD_RECIPE.read_bytes()
    assert sha(historical_bytes) == OLD_SHA256, 'historical F10 fixture identity'
    assert all(marker.encode('utf-8') in historical_bytes for marker in OLD_MARKERS), 'historical F10 markers missing from the pinned fixture'
    historical = json.loads(historical_bytes)
    current_bytes = (ASSETS / 'welcome-notice-patch.json').read_bytes()
    current = json.loads(current_bytes)
    module = args.module
    if module is None:
        selected = os.environ.get('DSHA_TEST_RUNTIME')
        if selected is None:
            selected = json.loads((ROOT / 'app/build/test-runtimes/current.json').read_text(encoding='utf-8'))['raw']
        module = Path(selected) / 'node_modules' / current['module']
    canonical = module.read_bytes()
    canonical_text = canonical.decode('utf-8')
    assert historical['module'] == current['module']
    assert historical['dshVersion'] == OLD_DSH_VERSION
    assert current['dshVersion'] == CURRENT_DSH_VERSION
    assert current['dshVersion'] == json.loads((ROOT / 'tools/dsh-runtime/package.json').read_text(encoding='utf-8'))['dependencies']['@deepseek-ai/dsh']
    assert historical['sourceSha256'] == OLD_SOURCE_SHA256
    assert current['sourceSha256'] == CURRENT_SOURCE_SHA256 == sha(canonical)
    assert historical['sourceSha256'] != current['sourceSha256'], '0.3.0-rc.5 must not be reported as the pinned historical module'
    assert all(patch['before'] not in canonical_text for patch in historical['patches']), 'historical recipe unexpectedly applies to the 0.3.0-rc.5 canonical'
    expected = apply_recipe(canonical, current)
    assert expected != canonical
    assert all(marker.encode('utf-8') in expected for marker in CURRENT_MARKERS)
    assert OLD_MARKERS[1].encode('utf-8') not in expected
    chains, _ = runtime_stable_patches.load_chains(ASSETS, current['dshVersion'])
    chain = chains[current['module']]
    assert len(chain) == 1 and chain[0][0] == 'welcome-notice-patch.json'
    # The notice marker is shared with V1; only the store V3 marker makes a skip safe.
    assert chain[0][2] == CURRENT_MARKERS, 'current registry must require the current notice and store V3 markers'
    assert runtime_stable_patches.apply(canonical, chain) == expected
    assert runtime_stable_patches.apply(expected, chain) == expected
    stale = ('\n'.join('// ' + marker for marker in OLD_MARKERS) + '\n').encode('utf-8')
    assert all(marker.encode('utf-8') in stale for marker in OLD_MARKERS)
    assert CURRENT_MARKERS[1].encode('utf-8') not in stale
    legacy_chain = [('welcome-legacy-markers', chain[0][1], OLD_MARKERS)]
    assert runtime_stable_patches.apply(stale, legacy_chain) == stale, 'legacy markers must reproduce the unsafe skip'
    try:
        runtime_stable_patches.apply(stale, chain)
    except ValueError as failure:
        assert 'STABLE_PATCH_ANCHOR' in str(failure)
    else:
        raise AssertionError('archive preparer silently accepted the synthetic stale predecessor')

    build = (args.out_dir or (ROOT / 'app/build')).resolve()
    build.mkdir(parents=True, exist_ok=True)
    output = Path(tempfile.mkdtemp(prefix='welcome-patch-upgrade-', dir=build))
    for name, data in [('canonical.js', canonical), ('synthetic-stale.txt', stale), ('current-v3.js', expected)]:
        (output / name).write_bytes(data)
    (output / 'count.txt').write_text(str(len(current['patches'])), encoding='utf-8')
    for index, patch in enumerate(current['patches']):
        for side in ['before', 'after']:
            (output / (side + '-' + str(index) + '.txt')).write_bytes(patch[side].encode('utf-8'))
    for name, markers in [('current', CURRENT_MARKERS), ('old', OLD_MARKERS)]:
        (output / (name + '-markers.txt')).write_bytes(('\n'.join(markers) + '\n').encode('utf-8'))
    fixture = output / 'WelcomePatchUpgradeFixture.java'
    fixture.write_bytes(JAVA.encode('utf-8'))
    classes = output / 'classes'
    classes.mkdir()
    jdk = args.jdk or (Path(os.environ['JAVA_HOME']) if os.environ.get('JAVA_HOME') else None)
    suffix = '.exe' if os.name == 'nt' else ''
    javac = str(jdk / 'bin' / ('javac' + suffix)) if jdk else shutil.which('javac')
    java = str(jdk / 'bin' / ('java' + suffix)) if jdk else shutil.which('java')
    if not javac or not java:
        raise RuntimeError('JDK17_REQUIRED')
    source = ROOT / 'app/src/main/java/com/deepseekharness/app/util'
    # Only the Android translation label is stubbed; both patch algorithms are
    # the current production Java source, not a reimplementation in the test.
    ui_text = ROOT / 'tools/fixtures/documents-parent/com/deepseekharness/app/util/UiText.java'
    compiled = subprocess.run([javac, '-encoding', 'UTF-8', '--release', '17', '-d', str(classes),
                               str(source / 'ManagedPatchChain.java'), str(source / 'ExactTextPatch.java'),
                               str(ui_text), str(fixture)],
                              capture_output=True, timeout=60)
    (output / 'compile.log').write_bytes(compiled.stdout + compiled.stderr)
    assert compiled.returncode == 0, 'compile failed: ' + str(output / 'compile.log')
    ran = subprocess.run([java, '-cp', str(classes), 'WelcomePatchUpgradeFixture', str(output)],
                         capture_output=True, timeout=30)
    (output / 'java.log').write_bytes(ran.stdout + ran.stderr)
    assert ran.returncode == 0, 'Java regression failed: ' + str(output / 'java.log')
    result = dict(status='PASS', historicalRecipeSha256=OLD_SHA256,
                  historicalSourceSha256=OLD_SOURCE_SHA256,
                  currentRecipeSha256=sha(current_bytes), canonicalSha256=sha(canonical),
                  syntheticStaleSha256=sha(stale), currentV3ModuleSha256=sha(expected),
                  registrySha256=sha((ASSETS / 'runtime-patches.json').read_bytes()),
                  javaCases=5, archiveCases=4, historicalV1UpgradeReplayed=False,
                  deviceValidation=False, output=str(output))
    (output / 'result.json').write_text(json.dumps(result, indent=2), encoding='utf-8')
    print(json.dumps(result))


if __name__ == '__main__':
    main()
