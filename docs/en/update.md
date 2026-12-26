# Application updates and managed runtime updates

> SPIG Harness build 362 / DSH `0.3.0-rc.5` / parallel debug package `dsh.android.client.sig.debug`. Back up before upgrading: older versions may not read sessions written by 0.3. See the [validation record and limitations](../validacao-local-dsh030-build362.md).

The APK-update material that previously appeared here (`https://dsha.cc/api/updates.json`, DSH-APP/DSHA Releases, stable/preview channels, manual download, signature checks and system installation) describes upstream DSHA, not this fork, and has been removed; see the upstream repository for that history.

## APK updates

This fork has no in-app APK update channel: `UpdateEngine.get()` is pinned to `NO_FEED`, so neither startup nor a manual check touches the network, requests `https://dsha.cc/api/updates.json`, saves a candidate, downloads or installs an APK. New versions are downloaded manually from [GitHub Releases](https://github.com/spigknot/SPIG-Harness/releases) (currently the prerelease `v0.3.0-spig.362`, package `dsh.android.client.sig.debug`). This fork builds debug only (`dsh.android.client.sig`; parallel `.sig.debug`) and has no release-variant APK; do not install this fork's package via upstream stable/preview channels, DSH-APP/DSHA Releases or E7E3/Mod certificates. See [download verification](download-verification.md) for manual checks.

## Managed updates inside Ubuntu

“Review update plan” opens environment maintenance, compares installed and bundled components, then runs [EnvironmentMaintenance](../../app/src/main/java/com/deepseekharness/app/core/EnvironmentMaintenance.java) after confirmation. Within the same Ubuntu base, only managed components update; personal data stays in place, and UI-only APK changes should not rebuild the environment directly. An unsuitable base requires a data-preserving rebuild plan.

Managed commit first uses [MaintenanceCoordinator](../../app/src/main/java/com/deepseekharness/app/core/MaintenanceCoordinator.java) to stop Web/terminals normally and enforce the exit barrier. It prepares a candidate, records digests/predecessor, and runs [RuntimeTrial](../../app/src/main/java/com/deepseekharness/app/runtime/RuntimeTrial.java), checking actual port/authentication, sessions/storage, browser handshake, and exit before commit. Failure retains originals. Unknown exit cannot switch, clean, or replay. A compatibility rollback tries the predecessor with the current launcher and does not roll back conversation snapshots. See [installation and maintenance](install-and-maintenance.md).

Whether a patch-level update enters the maintenance page after an over-the-top install, how to keep a user entry when auto-start is blocked by an old Web session, and the pre-release checklist and device overwrite acceptance steps are in [over-the-top upgrades, runtime maintenance, and plugin dependency contracts](overwrite-upgrade-and-maintenance.md).

## Change and validation entry points

Selection/source/signature regressions start with [UpdatePolicyTest](../../app/src/test/java/com/deepseekharness/app/util/UpdatePolicyTest.java) and [UpdateRedirectsTest](../../app/src/test/java/com/deepseekharness/app/util/UpdateRedirectsTest.java); stop/transaction boundaries start with [MaintenanceGateTest](../../app/src/test/java/com/deepseekharness/app/util/MaintenanceGateTest.java). This page did not rerun these tests or claim revalidation of complete in-app install confirmation/cancellation, the remote feed, external replacement, or every Android version.
