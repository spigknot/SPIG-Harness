# SPIG Harness · Android

**Português** · [English](#english) · [简体中文](README-zh.md)

O SPIG Harness roda o [DeepSeek Harness](https://github.com/deepseek-ai/deepseek-harness) (DSH) no Android, dentro de um ambiente Linux embutido, e também acessa servidores DSH em outros computadores.

> **É um fork experimental e independente do [DSHA](https://github.com/DSH-APP/DSHA)**, projeto original de [@qiannianhuanxiang](https://github.com/qiannianhuanxiang) e colaboradores. Não é o DSHA oficial. Problemas deste app devem ser relatados aqui, não no projeto original.

## Baixar

**[Releases do SPIG Harness](https://github.com/spigknot/SPIG-Harness/releases)** — Android 11 ou superior, arm64.

- São builds de laboratório, publicados como pré-release e com assinatura de depuração.
- O app não se atualiza sozinho. Para atualizar, baixe a versão nova e instale por cima, sem desinstalar.
- O pacote é `dsh.android.client.sig.debug`. Ele convive com o DSHA oficial e não o substitui; os dados não são compartilhados.
- Cada release traz o SHA-256 do APK. Confira antes de instalar.

O código de cada release está na tag correspondente; a branch `main` pode estar atrás dela.

## O que muda em relação ao DSHA

- Interface e identidade próprias, com servidores salvos em abas nomeadas.
- [`spig-dsh-toolkit`](https://github.com/spigknot/spig-dsh-toolkit) como único pacote opcional pré-instalado; ele fornece a interface móvel.
- O agente é instruído a usar o `adb-shell`, caminho do app para comandos Android por Root, Shizuku ou ADB.

O restante vem do DSHA. A documentação técnica herdada em `docs/` pode citar versões, pacotes e certificados do projeto original.

## Segurança

**Privacidade (após o build 359):** o app inicia o DSH local (Web, CLI e recuperação) com `DSH_TELEMETRY_DISABLED=1` para impedir o envio do histórico de sessão por telemetria, inclusive ao avaliar uma resposta. Isso não bloqueia as chamadas ao provedor de IA nem controla plugins de terceiros ou servidores remotos.

O ambiente Linux **não é um isolamento de segurança**: ele roda com as permissões do app. Os canais Root, Shizuku e ADB vêm desligados. Com acesso total e política Relaxed, comandos root podem ser executados sem confirmação do app. Leia o [modelo de segurança](docs/security-model.md) antes de ligar esses canais.

## Compilar

Requer JDK 17, Node 24, Python 3.9+, Android SDK 37 e NDK 26. Só a variante debug é suportada.

```bash
./gradlew :app:assembleStandardDebug                             # dsh.android.client.sig
./gradlew :app:assembleStandardDebug -Pdsha.debugPackage=true    # dsh.android.client.sig.debug (o das releases)
```

Os insumos fixados precisam ser restaurados antes; a sequência completa está em [`sig-lab.yml`](.github/workflows/sig-lab.yml) e em [BUILD.md](BUILD.md). Se a verificação falhar com `CI_ASSET_SOURCE_MISMATCH`, prepare o runtime atual com os scripts do workflow; não desative as verificações.

## Documentação

| Documento | Conteúdo |
|---|---|
| [docs/sig-harness.md](docs/sig-harness.md) | Decisões e roteiro de validação do fork |
| [docs/security-model.md](docs/security-model.md) | Limites de cada permissão e fragilidades conhecidas |
| [docs/documentation-index.md](docs/documentation-index.md) | Índice da documentação técnica, em grande parte herdada |
| [AGENTS.md](AGENTS.md) · [CONTRIBUTING.md](CONTRIBUTING.md) | Estrutura do projeto e como contribuir |

## Ajuda e contribuições

Abra uma [issue neste repositório](https://github.com/spigknot/SPIG-Harness/issues) com o modelo do aparelho, a versão do Android, a versão do app e os passos para reproduzir. Não inclua chaves, tokens ou conversas.

## Créditos

- [DSHA](https://github.com/DSH-APP/DSHA) — base deste app, de [@qiannianhuanxiang](https://github.com/qiannianhuanxiang) e colaboradores
- [deepseek-ai/deepseek-harness](https://github.com/deepseek-ai/deepseek-harness) — o motor
- [proroot](https://github.com/coderredlab/proroot) e [proot](https://github.com/termux/proot) — ambiente Linux sem root
- [Termux](https://github.com/termux/termux-app) (Apache-2.0) — terminal
- [dsh-web-mobile](https://github.com/mexiaosqwq/dsh-web-mobile) — adaptação móvel original
- [Shizuku](https://shizuku.rikka.app/) — canal alternativo de comandos

## Licença

[MIT](LICENSE). Licenças de terceiros em [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

---

## English

SPIG Harness runs the [DeepSeek Harness](https://github.com/deepseek-ai/deepseek-harness) on Android inside a bundled Linux environment, and also connects to DSH servers on other computers.

**It is an independent, experimental fork of [DSHA](https://github.com/DSH-APP/DSHA)**, originally by [@qiannianhuanxiang](https://github.com/qiannianhuanxiang) and contributors. It is not the official DSHA; please report problems with this app here, not upstream.

- **Download:** [SPIG Harness releases](https://github.com/spigknot/SPIG-Harness/releases), for Android 11+ on arm64. These are debug-signed lab builds published as pre-releases. The app does not update itself: install a newer APK over the old one, without uninstalling.
- **Package:** `dsh.android.client.sig.debug`. It installs alongside the official DSHA and shares no data with it.
- **Security:** the Linux environment is not a sandbox. With full access and the Relaxed policy, root commands can run without confirmation from the app. See the [security model](docs/en/security-model.md).
- **Build:** only the debug variant is supported. See [BUILD.en.md](BUILD.en.md).
- **Help:** [open an issue here](https://github.com/spigknot/SPIG-Harness/issues).

Technical documents inherited from DSHA may mention upstream versions, packages and certificates.
