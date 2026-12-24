# SPIG-Harness build and signing instructions (fork)

> Current status (SPIG-Harness fork): build 358 / default package `dsh.android.client.sig` (debug; `-Pdsha.debugPackage=true` builds the parallel `.sig.debug`) / single Standard debug; main runtime DSH 0.2.2-rc.5, independent recovery runtime 0.2.2-rc.1. Release variant disabled; there is no automatic in-app update, and new versions are published in [GitHub Releases](https://github.com/spigknot/SPIG-Harness/releases).
> Android 11+ (API 30) / arm64-v8a, system WebView; debug/test signing, not a distribution certificate; E7E3/A4B0 belong to upstream/historical identities.
> Fixed build inputs: published as a public pre-release Release asset and pinned by SHA-256; see [docs/fixed-build-inputs.md](docs/fixed-build-inputs.md).
> Historical build receipts and old identity numbers remain in [CHANGELOG.md](CHANGELOG.md) and [docs/releases/](docs/releases/); they are not inputs for the current build or signing identity.

Read [README](README.md), [AGENTS](AGENTS.en.md) and [CONTRIBUTING](CONTRIBUTING.en.md) first. The current version comes from `app/build.gradle`, pinned inputs from `ci/sunset-inputs.lock.json`; `ci/release-identity.upstream.json` is the default base identity (debug adds `.sig`), and `ci/release-identity.json` is the Mod-compatible entry tools still read, not the current identity.

## Environment and variants

| Input | Requirement |
|---|---|
| JDK / native language | Java 17, no Kotlin |
| Gradle / AGP | Repository Wrapper 9.3.1 / AGP 9.1.1 |
| Android SDK | `platforms;android-37.0`, build-tools 36.0.0; compile/target API 37 |
| NDK | 26.3.11579264 (only for native builds; the repo ships prebuilt arm64 JNI) |
| Python / Node | Python 3.9+ for generators (`DSHA_PYTHON`); Node 24; CI pins in `ci/toolchain.lock.json` |
| Standard | minSdk 30, system WebView, arm64-v8a (the only variant) |

This fork supports Standard debug only: `:app:assembleStandardDebug` produces `dsh.android.client.sig`, and `-Pdsha.debugPackage=true` produces the parallel `dsh.android.client.sig.debug` test package. The release variant is disabled; `.test`/`.dev` test variants and E7E3/A4B0 certificates belong to upstream/historical identities and are no longer build entry points for this fork.

Set `sdk.dir` in local `local.properties`, and point `JAVA_HOME`, `ANDROID_SDK_ROOT` (or `ANDROID_HOME`) and `DSHA_PYTHON` at real tools. Do not copy another developer's absolute toolchain paths. `app/build.gradle` defines `versionCode`, `versionName` and `dshaApkNameVersion`; this page does not maintain a competing set of numbers.

## Fixed build inputs

The offline rootfs, DSH runtime, Ubuntu tools, pnpm, Python support, glibc Python, ADB wheels and recovery archives are not committed to Git. `tools/ci-assets.py` restores them according to `ci/sunset-inputs.lock.json`, which pins the public pre-release asset URL, SHA-256, byte count, format and Release/asset names.

```bash
python3 tools/ci-assets.py \
  --url "$(python3 -c 'import json;print(json.load(open("ci/sunset-inputs.lock.json"))["url"])')" \
  --sha256 "$(python3 -c 'import json;print(json.load(open("ci/sunset-inputs.lock.json"))["sha256"])')"
python3 tools/prepare-runtime-descriptor.py --check   # use --write after changing inputs and review the diff
```

See [docs/fixed-build-inputs.md](docs/fixed-build-inputs.md) for the contents, restore flow, upgrade/rollover procedure and integrity requirements. A source-only checkout without the fixed inputs can run source-only checks but cannot produce a complete APK.

## Software validation

```bash
python3 tools/run-host-tests.py --check-manifest
python3 tools/run-host-tests.py --stage fast
python3 tools/check-source-hygiene.py
python3 tools/check-ui-i18n.py
python3 tools/localize-android-ui.py --resources-only --check
python3 tools/generate-changelog.py --check
./gradlew :app:testStandardDebugUnitTest :app:assembleStandardDebug
python3 tools/run-host-tests.py --stage runtime
python3 tools/verify-stability.py --stage software
```

`preBuild` in `app/build.gradle` also runs managed-asset, built-in plugin, credential-rule, proroot, language and changelog gates; do not bypass a failing gate to produce a package. On Windows use `gradlew.bat`. When AGP/aapt2 is unavailable, `tools/run-unit-tests.py` is a pure-logic fallback, not a replacement for full Android compilation, APK checks or resource gates.

## Lab build and signing

This fork does not use a release workflow: the release variant is disabled in `app/build.gradle`; there is no automatic in-app update, and new versions are published in [GitHub Releases](https://github.com/spigknot/SPIG-Harness/releases). Do not run `assembleStandardRelease` / `lintStandardRelease`, and do not sign with E7E3/A4B0. `DSHA_KEYSTORE*`, the release-identity switch (`-Pdsha.identity`), `verifyPublishCertificate`, historical Mod/upstream certificates and release workflows belong to upstream/historical release flows and are not the current build entry points for this fork.

Debug builds use debug/test signing, not a distribution certificate. Optionally pass `-Pdsha.debugPackage=true` to build the parallel `dsh.android.client.sig.debug` test package; do not mix it with release or over-the-top install flows. Private keys, user data, device screenshots and logs never enter the repository; compute digests from actual files and verify them, and never present intermediate or unsigned packages as deliverables.

## CI build

Actions are currently disabled in this repository; when enabled, [`.github/workflows/sig-lab.yml`](.github/workflows/sig-lab.yml) is the build flow: it restores fixed inputs, prepares the current managed runtime, runs `tools/sig` checks, executes `:app:assembleStandardDebug`, verifies the APK and uploads the `spig-harness-debug` artifact; it creates no tag or Release. Upstream `release-production.yml` and `release-official.yml` run only in upstream repositories and are not part of this fork.

## Phones and historical scope

This build change does not include device installation, start/stop, input or model-conversation acceptance. User data, sessions, configuration, plugins and unknown runtime state are preserved; a “normal Stop” message alone does not prove exit. Historical device receipts bind their own APK and time and cannot become new-package acceptance.

Linux tmpfs publication tests do not prove persistent-disk, power-loss or Android FUSE behavior. Android 10 and below are outside the supported range; Android 6/7, vendor Root/Shizuku and 16 KiB matrices remain historical records only. See the [module map](docs/en/module-map.md) and [security model](docs/en/security-model.md) for responsibilities and controls, and the [project handbook](docs/en/project-architecture-handbook.md) and [documentation index](docs/en/index.md) before maintaining source.
