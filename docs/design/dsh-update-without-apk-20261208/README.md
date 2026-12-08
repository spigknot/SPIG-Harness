# Atualizar o DSH oficial sem novo APK — investigação circunscrita

> Branch `sig/atualizacoes` · 2026-12-08 · Sem mudar `app/build.gradle`, sem tocar dados do aparelho, sem Gradle simultâneo, sem push.
> Contrato de regressão: `tools/test-sig-dsha-update-isolation.py` (4/4 PASS em `py -3`, sem Gradle/dispositivo).

## 1. Perímetro desta rodada

- **Preservar**: trial real isolado, rollback com antecessor, host único (barreira `MaintenanceCoordinator` + `RuntimeTasks`).
- **Não fazer**: `npm @latest` no perfil vivo; nem alegar suporte a DSH-sem-APK sem caminho real.
- **Distinguir**: *atualizar o DSH* (conteúdo gerenciado dentro do Ubuntu) ≠ *atualizar o APK* (pacote Android via instalador do sistema). São duas cadeias independentes (`docs/update.md:5`).

## 2. O que o upstream já suporta (com evidência)

**Cadeia APK** — feed HTTPS fixo `https://dsha.cc/api/updates.json`, `schemaVersion=1`, teto 1 MiB, `UpdateEngine.check()` (máx. 1 auto-check por processo, `checkOnStartup`):
- Candidato exige identidade do feed = pacote instalado + **conjunto completo** de assinantes (`UpdateManifest.parse:31-35` → `UpdatePolicy.feedIdentityMatches:67-75`); feed de outro app vira resultado vazio normal, não update.
- Instalação revalida: mesmo `packageName` (`UpdateEngine.validatePackage:667`), não-debug, `versionCode` confere e é maior, `versionName` da variante, **conjunto de assinaturas idêntico** (`installedSignersMatch`, sem subconjunto).
- Fontes permitidas só dsha.cc + APKs de Release `DSH-APP/DSHA` no GitHub, com checagem de redirect por salto (`UpdateLocations:8-10,43-86`).
- Trava de versão do DSH embutido no build: `tools/dsh-runtime/package.json` + `package-lock.json` + `runtime-patches.json` + `Constants.DSH_VERSION` precisam concordar (`app/build.gradle:11-39`, gate `BUNDLED_DSH_VERSION_MISMATCH`); identidade atual `0.2.2-rc.1`, `versionCode` 357, identidade default `upstream` (`dsh.android.client`).

**Cadeia gerenciada (DSH dentro do Ubuntu, mesma base)** — `EnvironmentMaintenance.update:102-186`:
- Só entra com mesma base Ubuntu (`ManagedRuntimeLayout.sameBase`); senão vai para rebuild com preservação de dados.
- Candidato preparado via `ManagedRuntimeAssets.stage` → `ManagedRuntimeTransaction.prepare/commit` → `RuntimeTrial.verify` (profile isolado; módulos nativos; porta/autenticação reais; escrita e reabertura de storage/sessão; handshake Web; saída do guest confirmada) → `confirmRuntimeHealth` + `isEnvironmentReady`; falha preserva originais e faz `recover()`; `trimOlder` só roda pós-commit saudável; rollback de compatibilidade re-testa o antecessor com o launcher atual, sem reverter snapshots de conversa.
- Recibos fora do rootfs e amarrados a digests; `RuntimeTrialRecords` só rotaciona registros fechados (3 sucessos/5 falhas), nunca apaga cena aberta/anômala.

## 3. O que o upstream NÃO suporta — bloqueio explícito

**Não existe caminho DSH-sem-APK.** Evidência RED desta rodada (sonda removida após falhar como previsto, conclusão travada aqui):

- `ManagedRuntimeAssets.stage:125-139` abre **somente** `new ZipFile(context.getPackageCodePath())` e extrai `assets/dsh-runtime.bin` (ou legado). Nenhuma fonte de rede, nenhum feed de runtime, nenhum `HttpURLConnection` nesse arquivo — o novo DSH só entra dentro de um APK novo.
- `runtime-descriptor.json` é gerado no build a partir dos inputs fixos (`tools/prepare-runtime-descriptor.py` + `managed-runtime-inputs.json`); mudar o DSH muda o `runtimeId` e exige rebuild + re-assinatura do APK.
- Sonda `test_standalone_dsh_update_path_exists` falhou com `STANDALONE_DSH_FEED_MISSING` (`UpdateLocations` não tem nenhum feed de `dsh-runtime`): o teste detecta a lacuna, o design registra o bloqueio.
- **`npm @latest` no perfil vivo continua proibido**: instalaria DSH sem pin/checksum, sem `RuntimeTrial`, sem transação/rollback e fora do host único — varredura desta rodada confirma `@latest`/`npm install` ausentes em toda a cadeia (`ManagedRuntimeAssets`, `RuntimeInstallationState`, `RuntimeTrial`, `ManagedRuntimeTransaction`, `HostDataTransaction`, `EnvironmentMaintenance`; trava em `test_no_npm_latest_in_dsh_update_chain`).

Consequência honesta: **não alegar suporte a “atualizar DSH sem APK”** nesta rodada. Implementar o canal novo seria ampliação significativa (feed, assinatura, checksum, integração ao trial/rollback) exigindo confiança extra (device real + gates) — fora do perímetro.

## 4. Desenho circunscrito proposto (futuro, critérios de aceite)

Quando houver folga para a ampliação, o caminho seguro reaproveita a cadeia existente, sem inventar outra:

1. Novo artefato versionado `dsh-runtime-<versão>.bin` + manifesto (`versionCode` do runtime, SHA-256, tamanho ≤ teto, `runtimeId` esperado) publicado no mesmo feed, assinado pela mesma identidade do APK.
2. Download com `ResumableDownload` + SHA-256 (mesmo padrão da cadeia APK), **nunca** `npm @latest`.
3. `stage` ganha origem “arquivo verificado” além do APK, mantendo `getPackageCodePath` como default; `prepare/commit` continuam em `ManagedRuntimeTransaction` com antecessor preservado.
4. `RuntimeTrial.verify` inalterado como porteiro (porta/auth reais, storage/sessão, Web, saída do guest); sem trial verde, sem commit; `recover()` + `archiveCompleted` como hoje; host único via `MaintenanceCoordinator`/`RuntimeTasks`.
5. Critérios de aceite: trial real em device arm64 passa; rollback ao antecessor re-testado passa; `runtimeId` novo = manifesto; dados pessoais byte-idênticos; antecessor saudável direto retido; falha de rede/checksum deixa originais intactos e barreira recuperável.

## 5. Revisão: APK do SIG não vira update do DSHA upstream

Proteção em duas camadas, ambas travadas por testes existentes + novo contrato (`test_sig_apk_isolation`):

| Camada | Regra | Prova |
|---|---|---|
| Feed | `packageName` do feed == pacote instalado **e** `certificateSha256` == conjunto instalado (case-insensitive); senão lista vazia | `UpdatePolicyTest.feedIdentityRequiresTheInstalledPackageAndCompleteSigner`, `UpdateManifestTest.legacyPackageIsANormalEmptyResultEvenWithAHigherCode` / `wrongOrMissingCertificateNeverOffersAnUpdate` |
| Instalação | pacote igual, não-debug, `versionCode` maior e conferindo, conjunto de assinaturas **exato** (subconjunto rejeitado) | `UpdatePolicyTest.exactInstalledSignersCannotBecomeASubsetOrAnUnknownEmptySigner`, `UpdateEngine.validatePackage` |

O pacote do SIG (`br.gov.sp.pcsp.launcher`) não aparece em `UpdateLocations`, `UpdatePolicy`, `UpdateManifest` nem `UpdateEngine` (assert negativo no contrato novo). Mesmo com `versionCode` maior, um feed do SIG retorna vazio para o DSHA instalado e vice-versa — atualização cruzada é impossível sem trocar pacote **e** certificado juntos, o que o instalador barra.

## 6. Lab sem canal: sem checks automáticos, link aponta para o fork

- `MainActivity:630` só auto-checa via `checkOnStartup(config.isCheckUpdate())`, e `ConfigStore.isCheckUpdate:303-305` é flag de usuário (default `true` no upstream com canal). **Lab sem canal: desligar `check_update`** — nenhum `UpdateEngine.check()` automático parte; a página manual continua existindo, mas sem feed alcançável ela só relata “sem confirmação”, sem instalar nada (candidato de origem desconhecida nunca instala, `UpdateEngine.restore` + `currentCandidate`).
- Link do repositório converge num ponto só: `Constants.REPOSITORY_URL = "https://github.com/DSH-APP/DSHA"` (`Constants:15-18`); saídas de rede do updater convergem em `UpdateLocations.FEED/PAGE` + `Constants.SITE_HOST`. **Fork de Lab troca esses pontos para o fork** (documentado aqui, não aplicado neste branch upstream); `app/build.gradle` não precisa mudar para isso. Trava `test_lab_without_channel_has_no_auto_network` registra os valores upstream para qualquer divergência de fork ser explícita.

## 7. Limites e não-escopo desta rodada

- Sem execução Gradle (proibido simultâneo nesta janela) — gates JVM/Android **não** revalidados aqui; invariantes travadas só no nível de contrato-fonte Python.
- Sem dispositivo, sem instalação, sem push; commit local no branch; `app/build.gradle` e dados do aparelho intocados (verificado em `git status`).
- `docs/update.md`/`docs/en/update.md` seguem válidos; este design não muda comportamento, só registra achado + travas.

## 8. Entregas

- `tools/test-sig-dsha-update-isolation.py` — 4 travas (stage só-APK; sem `@latest` na cadeia; isolamento SIG; Lab sem auto-check + repo num ponto só).
- Este README — achado, bloqueio `STANDALONE_DSH_FEED_MISSING`, critérios do canal futuro, revisão SIG↔DSHA, política Lab/fork.
