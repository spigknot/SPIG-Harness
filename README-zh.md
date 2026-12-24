# SPIG Harness · Android

[Português](README.md) · [English](README.md#english) · **简体中文**

SPIG Harness 在 Android 上通过内置 Linux 环境运行 [DeepSeek Harness](https://github.com/deepseek-ai/deepseek-harness)（DSH），也可以连接其他电脑上的 DSH 服务器。

> **本项目是 [DSHA](https://github.com/DSH-APP/DSHA) 的独立实验性分支**，原项目由 [@qiannianhuanxiang](https://github.com/qiannianhuanxiang) 及贡献者开发。本应用不是官方 DSHA；遇到问题请在本仓库反馈，不要提交到原项目。

## 下载

**[SPIG Harness Releases](https://github.com/spigknot/SPIG-Harness/releases)** —— Android 11 及以上，arm64。

- 均为实验构建，以预发布形式提供，使用调试签名。
- 应用不会自动更新。更新时下载新版 APK 直接覆盖安装，不要先卸载。
- 包名为 `dsh.android.client.sig.debug`，可与官方 DSHA 共存，不会替换它，数据也不共享。
- 每个 Release 都附有 APK 的 SHA-256，安装前请核对。

各 Release 的源码以对应标签为准；`main` 分支可能较旧。

## 与 DSHA 的区别

- 独立的界面与标识，可用命名标签页保存多个服务器。
- 唯一预装的可选包是 [`spig-dsh-toolkit`](https://github.com/spigknot/spig-dsh-toolkit)，移动端界面由它提供。
- 智能体会被告知使用 `adb-shell`，即应用经 Root、Shizuku 或 ADB 执行 Android 命令的通道。

其余部分来自 DSHA。`docs/` 中继承的技术文档可能仍提到原项目的版本、包名与证书。

## 安全

**隐私（build 359 之后）：** 应用启动本地 DSH（Web、CLI 和应急环境）时设置 `DSH_TELEMETRY_DISABLED=1`，即使提交反馈也不通过会话遥测上传历史。这不阻止对模型提供商的请求，也不控制第三方插件或远程服务器。

Linux 环境**不是安全沙箱**，它以应用自身的权限运行。Root、Shizuku 与 ADB 通道默认关闭。在完全访问且策略为 Relaxed 时，root 命令可能不经应用确认直接执行。开启这些通道前请先阅读[安全模型](docs/security-model.md)。

## 构建

需要 JDK 17、Node 24、Python 3.9+、Android SDK 37 与 NDK 26。仅支持 debug 变体。

```bash
./gradlew :app:assembleStandardDebug                             # dsh.android.client.sig
./gradlew :app:assembleStandardDebug -Pdsha.debugPackage=true    # dsh.android.client.sig.debug（Release 使用）
```

构建前需要还原固定输入，完整步骤见 [`sig-lab.yml`](.github/workflows/sig-lab.yml) 与 [BUILD.md](BUILD.md)。

## 文档

| 文档 | 内容 |
|---|---|
| [docs/sig-harness.md](docs/sig-harness.md) | 本分支的设计决定与验证步骤（葡萄牙语） |
| [docs/security-model.md](docs/security-model.md) | 各项权限的边界与已知弱点 |
| [docs/documentation-index.md](docs/documentation-index.md) | 技术文档索引，大部分继承自原项目 |
| [AGENTS.md](AGENTS.md) · [CONTRIBUTING.md](CONTRIBUTING.md) | 项目结构与贡献方式 |

## 反馈

请在[本仓库的 Issues](https://github.com/spigknot/SPIG-Harness/issues) 提交，并附机型、Android 版本、应用版本与复现步骤。请勿附上密钥、令牌或对话内容。

## 致谢

- [DSHA](https://github.com/DSH-APP/DSHA) —— 本应用的基础，由 [@qiannianhuanxiang](https://github.com/qiannianhuanxiang) 及贡献者开发
- [deepseek-ai/deepseek-harness](https://github.com/deepseek-ai/deepseek-harness) —— 核心引擎
- [proroot](https://github.com/coderredlab/proroot) / [proot](https://github.com/termux/proot) —— 免 root 的 Linux 环境
- [Termux](https://github.com/termux/termux-app)（Apache-2.0）—— 终端
- [dsh-web-mobile](https://github.com/mexiaosqwq/dsh-web-mobile) —— 原移动端适配
- [Shizuku](https://shizuku.rikka.app/) —— 备用命令通道

## 许可

[MIT](LICENSE)。第三方组件许可见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。
