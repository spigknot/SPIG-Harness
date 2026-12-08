# Perfil oficial DSH por padrão no fork, DSHA móvel por opção — design (perfil, 2026-12-08)

> Escopo: `sig/perfil`. Não criar plugin novo. Não tocar recovery/trial.
> Não rodar Gradle (líder faz build); testes desta rodada são host (python/node).
> Temporários: `E:/SIG-DSHA/integracao-01/perfil`.

## 1. Objetivo

O fork DSHA hoje registra os 11 builtins assinados no `profiles/web` em toda
instalação nova e em todo boot (`register-builtin-plugins.py` via
`StartupPipeline`), com `dsh-web-mobile` default-enabled desde build336.
Objetivo: **o fork passa a subir com o perfil oficial DSH por padrão**
(`@deepseek-ai/dsh-base` + `@deepseek-ai/dsh-web-app`), e as
adaptações/plugins móveis DSHA viram **opt-in reversível**, sem destruir
configurações ou plugins do usuário e sem danificar recovery/trial.

## 2. Estado atual (file:line)

- Perfil oficial mínimo já existe e é o que recovery e trial usam:
  `NativeSafeProfile.create` escreve só os 2 bundles oficiais
  (`app/src/main/java/com/deepseekharness/app/backup/NativeSafeProfile.java:20-35`);
  `RuntimeTrial` isola outro perfil `dsha-recovery-<nonce>` com
  `dsh-base + dsh-web-app + dsha-runtime-check`
  (`app/src/main/java/com/deepseekharness/app/runtime/RuntimeTrial.java:97-144`).
  Prova de que o Web sobe só com o oficial: safe boot e trial passam nesse modo.
- Registro do `web`: `PROFILE = profiles/web` fixo no script
  (`app/src/main/assets/register-builtin-plugins.py:56-62`); `new_manifest`
  cria com `OFFICIAL + registrados` e `merge_manifest` só adiciona, nunca remove
  escolha do usuário (`register-builtin-plugins.py:850-897`).
  `enable/disable` usam markers `node_modules/<nome>.disabled` + mesma trava de
  escrita do Web (`register-builtin-plugins.py:1001-1122`, `419-486`).
- Conjuntos: `OFFICIAL` (2), `DEFAULT` (10 visíveis), `SIGNED` (11 com
  `dsh-app-integration` interno) em
  `app/src/main/assets/builtin-plugins.json` + gerado
  `app/src/main/java/com/deepseekharness/app/util/BuiltinPluginRegistry.java`.
- Boot normal sempre usa `web` (`StartupPipeline.java:347-360`; `safeProfile`
  só no safe boot). Lançamento: `WebLaunchCommand` passa `--profile web`
  (`app/src/main/java/com/deepseekharness/app/util/WebLaunchCommand.java:41`).
- Backup cobre `.dsh/profiles` inteiro, logo markers `.disabled` viajam no backup
  (`app/src/main/java/com/deepseekharness/app/util/BackupScope.java:161-181`;
  ver também `tools/test-backup-engine.py:357-366`).

## 3. O que pode ser garantido (e o que NÃO)

Garantível nesta rodada, com mecanismo existente:

1. **Recovery/trial intocados**: ambos usam diretórios próprios
   (`profiles/dsha-recovery-*` isolado; payload de trial em
   `runtime-trials/<id>/payload` com `home/profiles/<nonce>`). O script só abre
   `profiles/web` (`local(PROFILE)`); bulk e default novo **nunca** varrem
   `profiles/*`. Garantia = não listar outro perfil + teste com perfil vizinho.
2. **Plugins/dependências do usuário preservados**: `merge`/`disable`/`enable`
   só tocam nomes de `builtin_names()`; deps desconhecidas, ordem dos demais
   bundles, `cordis.patch.yml` e entidades pnpm do usuário não são reescritas
   (mesmos helpers `read_manifest`/`write_manifest` sob `operation_lock`).
3. **Reversibilidade**: oficial bulk = `disable` por plugin (markers vazios
   nativos, bundles limpos, links removidos, entidades quarentenadas nunca
   apagadas — `quarantine_builtin_entity`); DSHA bulk = `enable` por plugin.
   Markers viajam no backup, logo a escolha sobrevive a backup/restore.
4. **Boot oficial funciona**: safe-profile e trial já provam 2 bundles.

NÃO garantível nesta rodada (limites explícitos):

- **Upgrade existente não muda sozinho**: quem já tem DSHA habilitado mantém
  (preservação > pureza). Virar oficial exige ação explícita
  (`--use-official` / página de plugins). Motivo: `defaultDisabled`收敛
  destruiria escolha atual no upgrade (precedente build327 fez isso de propósito
  porque o mobile estava quebrado; agora não está).
- **Alias auto-review**: `dsh-auto-review` (wrapper) e
  `@deepseek-ai/dsh-experimental-auto-review` (oficial experimental) são uma
  seleção lógica só. Bulk **nunca** troca um pelo outro: se o experimental
  oficial está selecionado, o wrapper é pulado nas duas direções.
- **UI nativa de escolha**: fora desta rodada de propósito (colisão com
  `servico`, que mexe em `SettingsFragment` nesta mesma janela). Opt-in aqui é
  via página de plugins existente + flags do script. `ConfigStore` NÃO é tocado
  nesta rodada; preferência nativa fica para o passo seguinte do líder.
- **`dsh-app-integration` (interno)**: sai do bundles no modo oficial puro
  (volta no modo DSHA). O painel "launch-target" some do Web, mas o mesmo
  interruptor existe em nativo (ver `docs/plugins.md` §40-42). Sem perda de dado.
- **Sem validação em aparelho**: host tests provam arquivos/locks; boot real,
  Web e matriz de dispositivo ficam com o líder (build).

## 4. Design

### 4.1 Novo util puro (sem Android import)

`app/src/main/java/com/deepseekharness/app/util/DshaProfileMode.java`:

- `MODE_OFFICIAL="official"`, `MODE_DSHA="dsha"`.
- `bulkNames(bundles)`: `builtin_names()` menos `dsh-auto-review` quando o
  experimental oficial está em `bundles` (regra do alias); espelha o Python.
- `kindOf(bundles)`: `BROKEN` (falta oficial), `OFFICIAL` (oficiais ok + nenhum
  SIGNED), `DSHA` (oficiais ok + todos os `bulkNames` presentes), `CUSTOM`.
- `normalizeMode(String)`: desconhecido/nulo → `official` (fail-closed).
- `isOfficialBundle/isDshaSigned`: predicados para futura UI.

### 4.2 Script (mesmo arquivo, sem plugin novo)

`app/src/main/assets/register-builtin-plugins.py`:

- `dsha_bulk_names(selected)`: mesma regra do alias que o Java.
- `use_official_profile()`: para cada bulk, `disable_plugin`; agrega falhas,
  preserva terceiros/experimental/patch; saída `PROFILE_MODE_OFFICIAL_OK/FAIL`.
- `use_dsha_profile()`: para cada bulk, `enable_plugin`; idem `PROFILE_MODE_DSHA_*`.
- Flags: `--use-official`, `--use-dsha` (dentro de `operation_lock`).
- Default em instalação nova: em `register()`, se `package.json` do `web` não
  existe, pré-escreve markers vazios (via `persist_default_disabled`) para os
  11 nomes antes de computar `present` → manifesto nasce oficial-puro.
  Manifesto existente: **nenhuma** remoção automática.

### ### 4.3b P1 — escolha pela UI Android (sem shell)

Nova `ui/ProfileModeActivity` (não SettingsFragment), entrada por chip
`btnProfileMode` no header instalado do gerenciador de plugins
(`plugin_list_header.xml` + `PluginFragment`, texto via `UiText`, sem novas
strings):

- Estado real: `ProotBootstrap.profileModeState()` → guest `--profile-state`
  (linhas `PROFILE_STATE_BUNDLES/DISABLED/OK`, nomes sem espaço por `valid_name`;
  `read-only`, mesma fila serial `GuestScriptQueue`, sem escrita) →
  `ProfileModeState.parse` (puro; `FAIL`/`ERROR` maiúsculos envenenam para
  desconhecido) → `DshaProfileMode.kindOf` (OFFICIAL/DSHA/CUSTOM/BROKEN).
  `DshaProfileMode` passa a ser usado em produção (não só teste).
- Troca: `ProotBootstrap.setProfileMode(dsha)` → guest `--use-dsha` /
  `--use-official` (flags fixas validadas no Java; `GuestPluginScripts` serializa
  na mesma fila, com timeout, stale-lock cleanup e recibo). Botões desabilitados
  durante a operação; re-query após troca.
- Quando reiniciar: sucesso mostra aviso persistente ("已提交切换，重启 Web 后
 生效") + `PluginRepository.refresh()` para a lista atrás refletir; restart
  segue o fluxo normal do Launch (mesmo contrato dos toggles por plugin).
- Sem shell: usuário nunca digita comando; tudo por botão.
- Trial/recovery: `RuntimeTrial` nunca invoca o script de registro (perfil
  isolado próprio); bulk só abre `profiles/web` (teste com sibling
  `dsha-recovery-*` byte-idêntico).

### 4.4 Contratos preservados

- Mesmas travas (`operation_lock` → `profile_writer_lock`), escrita atômica,
  `patchReload=startup`, respeito a markers (nativo vazio, Web exato, safe-mode).
- `BUILTIN_REGISTER_OK` continua gate de boot; bulk imprime linhas próprias e
  retorna 1 em falha parcial (não finge sucesso).

## 5. TDD

- RED primeiro: `tools/test-profile-official-default.py` (host, fake root,
  `unittest`, skip em `nt` como o default-off) — instalação nova nasce oficial;
  existente preservado; `--use-official/--use-dsha` idempotentes e preservam
  terceiros/experimental/patch/outros perfis.
- `app/src/test/.../util/DshaProfileModeTest.java` (JUnit; roda no build do
  líder, sem Gradle nesta sessão).
- Entrada no `tools/host-tests.manifest.json` (`fast`, `python39`).
- Evidência: stdout dos testes em `E:/SIG-DSHA/integracao-01/perfil/`.

## 6. Riscos

1. Usuário existente que esperava mobile default após reinstalação limpa vai cair
   no oficial — mitigado por ser reversível em 1 comando + doc.
2. `dsh-app-integration` fora no oficial esconde painel web de launch-target —
   chave nativa continua; documentado, sem perda.
3. Bulk em `web` com Web rodando exige restart (contrato existente:开关须重启).
4. Conflito de merge só em `ConfigStore.java` foi **evitado** (não tocado);
   com `servico` o único arquivo comum potencial era esse — resolvido por
   coordenação (ver troca de mensagens 2026-12-08).
