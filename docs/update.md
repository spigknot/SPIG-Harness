# 应用更新与受管运行时更新

> SPIG Harness build 362 / DSH `0.3.0-rc.5` / 并行调试包 `dsh.android.client.sig.debug`。升级前请先备份；旧版可能无法读取新版写入的会话。请查看[本次验证与限制](validacao-local-dsh030-build362.md)。

本页原先关于 `https://dsha.cc/api/updates.json`、DSH-APP/DSHA Release、稳定/预览通道、手动下载、签名校验和系统安装的说明属于上游 DSHA，不是本 fork 的行为，已移除；需要了解上游机制请看上游仓库。

## APK 更新

本 fork 没有应用内 APK 更新通道：`UpdateEngine.get()` 固定 `NO_FEED`，启动或手动检查都不访问网络，不会请求 `https://dsha.cc/api/updates.json`，不会保存候选，也不会下载或安装 APK。新版本手动从 [GitHub Releases](https://github.com/spigknot/SPIG-Harness/releases) 获取（当前预发布 `v0.3.0-spig.362`，包 `dsh.android.client.sig.debug`）。本 fork 只构建 debug（`dsh.android.client.sig`；并行 `.sig.debug`），没有 release 变体 APK；不要按上游的稳定/预览通道、DSH-APP/DSHA Release 或 E7E3/Mod 证书安装本 fork 的包。手动核验见[下载校验](download-verification.md)。

## Ubuntu 内受管更新

更新页的“检查更新计划”进入环境维护页，比较当前环境和包内组件，确认后走[EnvironmentMaintenance](../app/src/main/java/com/deepseekharness/app/core/EnvironmentMaintenance.java)。同一 Ubuntu base 下只更新受管组件；个人数据保持原位，UI-only APK 变化不应直接重建环境。基础不适合局部更新时，进入保数据重建计划。

受管提交先经过[MaintenanceCoordinator](../app/src/main/java/com/deepseekharness/app/core/MaintenanceCoordinator.java)正常停止 Web/终端和退出屏障，再准备候选、记录摘要及前代、进行[RuntimeTrial](../app/src/main/java/com/deepseekharness/app/runtime/RuntimeTrial.java)，核验真实端口/鉴权、会话与存储、网页握手和进程退出后提交。失败保留原件，未知退出不能切换、清理或重放。兼容运行时回退用当前启动器重新试运行，不回退用户对话快照；详见[安装与维护](install-and-maintenance.md)。

覆盖安装后补丁级更新是否进维护页、自动开始被旧 Web 会话拦住时如何保留用户入口、以及发布前必跑清单与真机覆盖验收步骤，见[覆盖升级、运行时维护与插件依赖契约](overwrite-upgrade-and-maintenance.md)。

## 修改与验证入口

选择/来源/签名规则的回归入口为[UpdatePolicyTest](../app/src/test/java/com/deepseekharness/app/util/UpdatePolicyTest.java)与[UpdateRedirectsTest](../app/src/test/java/com/deepseekharness/app/util/UpdateRedirectsTest.java)，停止和事务边界见[MaintenanceGateTest](../app/src/test/java/com/deepseekharness/app/util/MaintenanceGateTest.java)。本文未重新运行这些测试，也不宣称完整应用内安装确认/取消、远端清单、外部覆盖或各 Android 版本已经复验。
