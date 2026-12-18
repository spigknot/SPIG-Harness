# SPIG-Harness sem canal: atualizador APK não consulta o upstream + DSH sem APK novo

> Branch `sig/atualizacoes` · fork SPIG-Harness spigknot/SPIG-Harness · 2026-12-08 (v2: implementado em código).
> Sem mudar `app/build.gradle`, sem tocar dados do aparelho, sem Gradle simultâneo, sem push.
> Comportamento real: suíte JVM (`UpdateEngineNoChannelTest`, `ConfigStoreCheckUpdateTest`,
> upstream intacta via DI) — **não executada nesta rodada** (proibição de Gradle simultâneo vigente;
> validar na sessão merge/CI). Trava rápida de fonte: `tools/test-lab-update-no-channel.py`
> (6/6 PASS em `py -3`, registrada em `tools/host-tests.manifest.json`).
> Distinção mantida: *atualizar o DSH* (conteúdo gerenciado no Ubuntu) ≠ *atualizar o APK*
> (pacote Android via instalador; `docs/update.md:5`).

## 1. Implementado neste fork (código, não só análise)

| Exigência do SPIG-Harness | Implementação | Teste de comportamento |
|---|---|---|
| Por padrão, sem consulta ao upstream | `ConfigStore.isCheckUpdate()` default `true`→`false`; `MainActivity:630` já só auto-checa sob a flag; `showStartupUpdate:766` já exige flag + `startupNotice()` | `ConfigStoreCheckUpdateTest` (default off + escolha explícita sobrevive reload) |
| Manual sem canal: informar, sem rede | `UpdateEngine.NO_FEED=""` + `setFeedOverride/activeFeed` (DI); `get()` fixa `NO_FEED`; `check()` com feed vazio retorna `noChannelMessage()` **antes** de `transport.open` (zero conexões); `download()` sem candidato já era no-op | `UpdateEngineNoChannelTest` (4 casos: manual informa + 0 opens; startup silencioso + `startupNotice()==null`; override null preserva `FEED`; override custom é usado) |
| Suíte upstream preservada | Nenhuma assinatura existente mudou: `new UpdateEngine(app, transport)` sem override segue `FEED` (`UpdateEngineCheckTest:249` continua válido); `UpdateLocations/UpdatePolicy/UpdateManifest` intocados | `nullOverrideKeepsUpstreamFeedUntouched` trava o default via DI |
| Links para o fork | `Constants.REPOSITORY_URL` → `https://github.com/spigknot/SPIG-Harness` (cobre About, Config e fallback `/releases` do UpdateActivity) | trava de fonte `repository_points_to_fork` |

**Identidade do runtime regenerada**: `core/ConfigStore.java` é `launcherSources`
(`managed-runtime-inputs.json:658`); o default `false` muda seu hash, logo o `runtimeId`
(`app/src/main/assets/runtime-descriptor.json`) foi regenerado por procedimento fiel ao gerador
oficial (`tools/prepare-runtime-descriptor.py:75-90`; `.bin` ausentes no checkout reaproveitam
digests registrados, provado intocado via `git diff --name-only`): `4d55973d…` → `2f163dc2…`,
diff de exatamente 2 linhas, `test-runtime-descriptor-inputs.py` volta a PASS. Na primeira
inicialização o fork entra na página de manutenção (mesma base Ubuntu → só arquivos gerenciados
trocam, com trial/rollback); dados pessoais intactos.

## 2. O que o upstream suporta (base preservada, com evidência)

**Cadeia APK** — feed fixo `dsha.cc/api/updates.json`, `schemaVersion=1`, teto 1 MiB, máx. 1 auto-check
por processo (`checkOnStartup`): candidato exige pacote+conjunto completo de assinantes
(`UpdateManifest.parse:31-35` → `UpdatePolicy.feedIdentityMatches:67-75`); instalação revalida
pacote/versão/assinatura exata (`UpdateEngine.validatePackage:667`); fontes só dsha.cc + Releases
`DSH-APP/DSHA` (`UpdateLocations:8-10,43-86`). Trava de versão do DSH embutido no build
(`app/build.gradle:11-39`, `Constants.DSH_VERSION=0.2.2-rc.1`, `versionCode` 357).

**Cadeia gerenciada (DSH, mesma base Ubuntu)** — `EnvironmentMaintenance.update:102-186`:
`ManagedRuntimeTransaction` + `RuntimeTrial.verify` (profile isolado; porta/auth reais; storage/sessão
com reabertura; Web; saída do guest) → `confirmRuntimeHealth` → rollback preserva originais e antecessor;
`RuntimeTrialRecords` só rotaciona cenas fechadas. **Mas** `ManagedRuntimeAssets.stage:125-139` abre
**somente** `getPackageCodePath()` (`assets/dsh-runtime.bin` do próprio APK): DSH novo exige APK novo.

## 3. Ausência registrada corretamente: canal independente de DSH não existe

- `UpdateLocations` não tem nenhum feed de `dsh-runtime`; `runtime-descriptor.json` é gerado no build
  (`tools/prepare-runtime-descriptor.py` + `managed-runtime-inputs.json`); mudar o DSH muda o `runtimeId`
  e exige rebuild + re-assinatura do APK. Sonda RED da rodada anterior (`STANDALONE_DSH_FEED_MISSING`)
  confirmou a ausência; o canal futuro continua sendo ampliação (feed + assinatura + checksum
  reaproveitando `ManagedRuntimeTransaction`/`RuntimeTrial`/rollback/host único, nunca `@latest`).
- **`npm @latest` no perfil vivo continua proibido** (bypassa checksum/trial/rollback):
  varredura confirma `@latest`/`npm install` ausentes em toda a cadeia
  (`ManagedRuntimeAssets`, `RuntimeInstallationState`, `RuntimeTrial`, `ManagedRuntimeTransaction`,
  `HostDataTransaction`, `EnvironmentMaintenance`).
- A trava python desta pasta é **regressão de fonte, não prova de comportamento**; a prova está na
  suíte JVM citada em §1 (parte pendente de execução nesta rodada — ver §5).

## 4. Revisão: APK do SIG não vira update do DSHA upstream (análise, sem pacote alheio em teste)

Proteção em duas camadas, coberta pela suíte upstream (não duplicada aqui com pacote não relacionado):

| Camada | Regra | Prova (suíte upstream) |
|---|---|---|
| Feed | pacote do feed == instalado **e** `certificateSha256` == conjunto instalado, senão lista vazia | `UpdatePolicyTest.feedIdentityRequiresTheInstalledPackageAndCompleteSigner`, `UpdateManifestTest.legacyPackageIsANormalEmptyResultEvenWithAHigherCode` |
| Instalação | pacote igual, não-debug, `versionCode` maior e conferindo, conjunto de assinaturas **exato** | `UpdatePolicyTest.exactInstalledSignersCannotBecomeASubsetOrAnUnknownEmptySigner`, `UpdateEngine.validatePackage`, `UpdateEngineCheckTest.legacyApplicationAndMissingAssetNeverBecomeInstallCandidates` |

## 5. Limites e não-escopo desta rodada

- Suíte JVM **escrita, não executada aqui** (Gradle proibido em simultâneo nesta janela): `UpdateEngineCheckTest`
  e demais testes upstream precisam rodar verdes na sessão merge/CI antes de qualquer alegação final;
  risco residual mapeado: erro de compilação nos 2 arquivos novos de teste/código só aparece no Gradle.
- Sem dispositivo, sem instalação, sem push; `app/build.gradle` e dados do aparelho intocados.
- `UpdateLocations.FEED/PAGE` upstream mantidos (nunca alcançados com `NO_FEED`; defesa em profundidade
  se um dia `setFeedOverride(forkFeed)` for ligado a um canal real do fork).
- `docs/update.md`/`docs/en/update.md` seguem válidos para o upstream; este README documenta o desvio SPIG-Harness.

## 6. Entregas

- `app/src/main/java/.../core/UpdateEngine.java` — `NO_FEED`, `setFeedOverride/activeFeed`,
  guarda sem-canal em `check()`, `get()` fixa `NO_FEED`.
- `app/src/main/java/.../core/ConfigStore.java` — default `check_update=false` (leitura e importação).
- `app/src/main/java/.../util/Constants.java` — `REPOSITORY_URL` → fork.
- `app/src/test/java/.../core/UpdateEngineNoChannelTest.java` + `ConfigStoreCheckUpdateTest.java`
  (comportamento real via DI; pendente execução Gradle).
- `tools/test-lab-update-no-channel.py` (trava de fonte 6/6 + registro no manifest).
- `tools/host-tests.manifest.json` — entrada `fast`/`python39`.
