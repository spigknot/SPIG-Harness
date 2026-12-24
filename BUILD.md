# SPIG-Harness 现行构建说明（fork）

> 当前状态（SPIG-Harness fork）：build 358 / 默认包 `dsh.android.client.sig`（debug；`-Pdsha.debugPackage=true` 为并行 `.sig.debug`）/ 单一 Standard debug；主运行时 DSH 0.2.2-rc.5，独立应急运行时 0.2.2-rc.1。release 变体禁用，应用内无自动更新；新版本见 [GitHub Releases](https://github.com/spigknot/SPIG-Harness/releases)。
> Android 11+（API 30）/ arm64-v8a、系统 WebView；签名使用 debug/测试证书，不是分发证书；E7E3/A4B0 属于上游/历史身份。
> 固定构建输入：公开仓库预发布 Release 资产，SHA-256 锁定；流程见 [docs/fixed-build-inputs.md](docs/fixed-build-inputs.md)。
> 历史构建回执与旧身份数字保留在 [CHANGELOG.md](CHANGELOG.md) 与 [docs/releases/](docs/releases/)，不作为当前构建或签名输入。


先读 [README](README-zh.md)、[AGENTS](AGENTS.md)、[贡献流程](CONTRIBUTING.md) 与[接手指南](docs/接手指南.md)。应用版本以 `app/build.gradle` 为准，DSH 依赖以 `tools/dsh-runtime/package.json`/锁文件为准，完整交付和未验证范围以本轮报告为准。

> 更早的 F13/1500/1640 等回执只描述各自当时的源码、APK 与设备状态，属于历史记录；其中的历史包名、E7E3/A4B0 证书或旧版本号不定义当前身份，也不能用来构建本 fork。

本机源码位置以实际 clone 为准；当前版本以 `app/build.gradle` 为准，固定输入以 `ci/sunset-inputs.lock.json` 为准；`ci/release-identity.upstream.json` 是默认基础身份（debug 加 `.sig`），`ci/release-identity.json` 是工具仍读取的 Mod 兼容入口，不是当前身份。

## 环境与 flavor

| 输入 | 现行要求 |
|---|---|
| JDK / 原生语言 | Java 17，无 Kotlin |
| Gradle / AGP | 仓库 Wrapper 9.3.1 / AGP 9.1.1 |
| Android SDK | `platforms;android-37.0`、build-tools 36.0.0；compile/target API 37 |
| NDK | 26.3.11579264（仅在有原生构建时使用；仓库已带 arm64 预编译 JNI） |
| Python / Node | 生成器 Python 3.9+，CI 锁定版本见 `ci/toolchain.lock.json`；Node 24 |
| Standard | minSdk 30，系统 WebView，arm64-v8a（唯一变体） |

本 fork 只支持 Standard debug：`:app:assembleStandardDebug` 生成 `dsh.android.client.sig`，`-Pdsha.debugPackage=true` 生成并行 `dsh.android.client.sig.debug`；release 变体禁用；`.test`/`.dev` 测试变体与 E7E3/A4B0 证书只属上游/历史身份，不再作为本 fork 的构建入口。

配置本机 `local.properties` 的 `sdk.dir`，并将 JAVA_HOME、ANDROID_SDK_ROOT/ANDROID_HOME、DSHA_PYTHON 指向已有工具。不要复制开发者的绝对工具链目录。版本与固定 APK 文件名由 `app/build.gradle` 的 `versionCode`、`versionName` 和 `dshaApkNameVersion` 定义，不在本页再维护另一组当前数字。

## 输入准备与证明

Git保留完整应用、资源、锁定生成/校验脚本，以及构建必需且有notice/锁的小型JNI/vendor/解释器预编译依赖；大型rootfs、DSH和recovery生成归档不入Git。来源未知或闭源的vendor限制按实际材料保留，不能宣称所有vendor native均可从源码复现。精确边界与9个显式审计JSON白名单见[CONTRIBUTING](CONTRIBUTING.md)：原6项构建输入元数据加3项历史文档/来源元数据，不开放整个audit目录。

当前固定输入（build209 起）以公开仓库的**预发布 Release 资产**分发，`ci/sunset-inputs.lock.json` 记录 URL、SHA-256、字节数、格式与 Release/asset 名；还原命令见 [docs/fixed-build-inputs.md](docs/fixed-build-inputs.md)。更新固定输入时先上传新资产，再更新 lock 并在干净 clone 上重新还原核对，不能只改 lock 不核对字节。

Release完整源码ZIP额外包含固定输入包`locked-current-build-inputs.zip`中的原始文件，按项目路径直接展开，不嵌套该ZIP。F13固定输入包为738,101,893 bytes，SHA-256 `da3a87e9782469136f08d37143582fec845af1a69406b9a534f8cb7f68249ed8`，由`tools/ci-assets.py --pack`逐SHA核对；该大小不是完整源码ZIP大小。旧738,099,607/738,099,619-byte输入包及12字节行尾差异属于F10及更早历史，不能代替本轮输入身份。配置工具链后按当前recipe构建，无需独立bundle；Git clone可做source-only检查，完整打包仍需固定原始输入。APK中的变换层不能逆还原全部原始rootfs，不提供从APK恢复所有输入的保证。

可分发源码写LF原字节；`.gitattributes`中的12项managed/canonical bytepin及历史原件保留精确原字节，不能全库规范化已签名输入。小型二进制输入19项按清单保留，不以文本行尾规则改写。共享UUID校验由Ids提供，补齐四处调用依赖并保持历史格式。

F13冻结源码2215成员/200篇Markdown，Java adoption 1029项。分发/格式证明与JUnit执行计数分开。固定输入包738,101,893 bytes，SHA-256 `da3a87e9782469136f08d37143582fec845af1a69406b9a534f8cb7f68249ed8`，原始输入直接展开到项目路径；不是完整源码ZIP的大小或摘要。精确继承SHA证明与变更叶fresh检查的实际范围见本批冻结格式回执。

历史F8的999项Java证明、此前分批读取/style等价证明及F7宿主Core重绑定失败/修复正负控仍保留原记录；它们不是F13现行adoption范围或测试数。旧软件、APK与设备结论各属原源码/摘要，最终F13软件与精确APK结果由统一回执绑定。

Ubuntu基础环境身份独立于DSH与UI版本。`offline-rootfs.bin` / `dsh-runtime.bin`为split-runtime-v1，独立应急pinned输入由`tools/recovery-runtime/lock.json`约束，不能用正式环境作为救援依赖。没有大归档的源码检出不能直接当成完整APK，也不能跳过完整性门禁。

受管输入发生变化时，按实际生成入口更新资产，再显式生成证明：

```bash
python3 tools/prepare-backup-assets.py --write
python3 tools/prepare-runtime-descriptor.py --write
python3 tools/prepare-test-runtime.py
```

生成的证明需与真实字节核对；普通 Gradle 构建使用 check，不能靠旧缓存跳过新输入。当前夹具由 `app/build/test-runtimes/current.json` 及源/内容指纹约束，不能把任一旧目录称为当前运行时。

## 软件验证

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

Windows 使用 `gradlew.bat`，并以真实 Python 可执行文件代替不可用的系统别名。无法运行 AGP/aapt2 时，`tools/run-unit-tests.py` 是纯逻辑后备，不替代 Android 全编译、APK 或完整资源门禁。平台跳过、未运行项与 Lint 警告如实分类，不写成通过。

`tools/verify-plugin-upgrade-gate.py` 检查当前自动提交/启用、用户禁用与安全模式、实际依赖、插件事务及受管资产。正式插件允许未锁定解析、生命周期脚本和 pnpmfile；不能把历史“原生审阅/依赖冻结”的测试口径复活为当前要求。

## 实验室构建与签名

本 fork 不走发布工作流：release 变体已在 `app/build.gradle` 中禁用，应用内无自动更新，新版本见 [GitHub Releases](https://github.com/spigknot/SPIG-Harness/releases)。不要运行 `assembleStandardRelease`/`lintStandardRelease`，也不要使用 E7E3/A4B0 证书签名。`DSHA_KEYSTORE*`、发布身份参数 `-Pdsha.identity`、`verifyPublishCertificate`、历史 Mod/上游证书与发布工作流都属于上游/历史发布流程，不是本 fork 的当前构建入口。

debug 构建使用 debug/测试签名，不是分发证书。可选 `-Pdsha.debugPackage=true` 生成并行的 `dsh.android.client.sig.debug` 测试包；不要将它与正式包或覆盖安装流程混用。私钥、用户数据、设备截图与日志不进入仓库；实际产物需由文件计算摘要并核对，不以中间包或未签名包冒充交付。

## CI 构建

当前仓库的 Actions 处于关闭状态；开启时 [`.github/workflows/sig-lab.yml`](.github/workflows/sig-lab.yml) 是构建流程：还原固定输入、准备当前受管运行时、运行 `tools/sig` 校验、执行 `:app:assembleStandardDebug`、核验 APK 并上传 `spig-harness-debug` artifact；不创建 tag 或 Release。

上游的 `release-production.yml` 与 `release-official.yml` 只在上游仓库运行，不属于本 fork。CI 结果不替代真机安装、覆盖升级与长时间运行验收。

## 手机与历史范围

本轮构建改造不包含手机覆盖安装、启停、输入或模型对话验收；保留用户数据、会话、配置、插件与未知运行状态，不通过“正常Stop”文案猜测已退出。旧设备回执绑定各自 APK 和时点，不能移用为新包实测。

旧 build130、build142 及早期调试/独立审计包的步骤与设备结果属于原日期/产物。修改前本页精确原字节保存在 `tools/history/documents/BUILD-build155.md`，摘要见 [本轮保留清单](docs/audits/build156/source-docs-retained.json)；该原件不参与部署或测试发现。历史备份、配置、旧数据与未知原件保护继续维护，退休工具不重新激活。

Linux tmpfs 发布回归不证明持久磁盘/掉电/Android FUSE；Android 10 及以下已不在支持范围，Android 6/7、厂商 Root/Shizuku、16 KiB 等旧矩阵只作为历史记录，本版不声明支持。更多职责与控制见[模块图](docs/module-map.md)和[安全模型](docs/security-model.md)。

维护源码前先看[项目总手册](docs/project-architecture-handbook.md)和[文档总索引](docs/documentation-index.md)；引擎、端口、DNS的当前默认值与历史迁移分别有专页。
