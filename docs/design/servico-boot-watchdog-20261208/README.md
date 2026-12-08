# Serviço em segundo plano: iniciar no boot + watchdog limitado com backoff (design)

- Data: 2026-12-08 (UTC-3) · REV.2 (revisão P0 do líder)
- Branch: `sig/servico` (worktree `.agents/worktrees/servico`), base `cf2a6a9`
- Escopo: opções persistentes independentes, desligadas por padrão; boot com FGS real sem
  abrir UI (fallback explícito só quando negado); watchdog limitado com backoff sem competir
  com upstream; OFF = sem recovery; stop manual respeitado inclusive em corridas; falha
  repetida visível; reset do orçamento só após 120s estáveis; restrições Android; central
  remota isolada (outro agente); não mexer em Controle/device.
- Logs/temp: `E:/SIG-DSHA/integracao-01/servico` (não rodar Gradle simultâneo; build pelo líder).

## 1. Requisitos (REV.2)

1. Duas opções persistentes, independentes, default OFF:
   - `background_start_on_boot_v1` — boot tenta subir o FGS e iniciar o DSH sem abrir UI.
   - `background_watchdog_v1` — watchdog limitado com backoff.
2. Boot explícito funciona mesmo com aba remota selecionada; **não** condicionar a
   `isLanMode`/`entryTarget`. Central remota = Activity launcher separada que nunca solicita
   start local (cliente confirma).
3. **OFF = nenhuma recuperação automática.** Com watchdog OFF (default), o keepalive só
   monitora + notifica; nunca chama `restartWebAutomatically`. Com watchdog ON, restart passa
   pela única via upstream (`canAutoRestart()`/`restartWebAutomatically()`), com orçamento
   estreito + backoff. Boot-ON faz UM start inicial (conta no orçamento da geração) mesmo com
   watchdog OFF — independência entre as opções.
4. Stop manual respeitado inclusive em corridas: checar `isUserStopped`/`isStopping`/
   `isRestartBlocked`/geração antes **e** depois do probe; `START` enfileirado após stop não
   ressuscita; stop sentinel (arquivo, persiste reboot) bloqueia via `canAutoRestart()`.
5. Falha repetida visível: orçamento esgotado (local 5/gen ou upstream blocked) → notificação
   "falha repetida, auto restart pausado; toque para ver opções", sem retry silencioso.
6. Orçamento só zera após **saúde estável de 120s** (`STABLE_MS`, mesma do RestartBudget); um
   único ping `HTTP_READY` em loop crash não limpa nada. Start manual (nova geração) zera por
   definição via etiqueta de geração — sem hook no serviço/Controle.
7. Boot × watchdog serializados pela barreira de geração: `beginStart` single-flight; o
   perdedor vê geração divergente e desiste. `isStarting` mantém a gate (`canAutoRestart`
   false) durante o start, então o watchdog não atira no próprio boot.
8. Restrições Android: boot não inicia Activity; não fabrica Ticket nem contorna o
   `WebStartProtection` (start de boot usa a admissão automática, que honra sentinel/stop).
   `ACTION_BOOT_COMPLETED` está entre as isenções situacionais de background-start do
   Android 12+ (lista oficial:
   [restrictions-bg-start](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start)),
   sujeita a tipos/versões: no target 35+ (Android 15) a isenção deixa de valer para alguns
   tipos de FGS ([behavior-changes-15#fgs-boot-completed](https://developer.android.com/about/versions/15/behavior-changes-15#fgs-boot-completed)).
   Não se afirma que `specialUse`/`connectedDevice` (tipos do `HarnessService`; targetSdk 37)
   estejam vedados ou liberados — OEM/estado do aparelho ainda podem negar
   (`ForegroundServiceStartNotAllowedException`). Por isso tentativa real + fallback
   explícito, nunca presunção.
9. Não tocar Controle (`HarnessController`/`WebLifecycleController`) nem device
   (`DeviceBridgeService`/ADB): só leitura via getters e chamadas às APIs automáticas
   existentes.

## 2. Matriz FGS no BOOT_COMPLETED (verificada contra código + comportamento AOSP)

| Cenário | Resultado |
|---|---|
| Android 11 (API 30, minSdk) | `startForegroundService` de receiver permitido; `onStartCommand` mostra foreground em 5s (contrato já cumprido no topo do método); worker tenta start automático inicial |
| Android 12+ com isenção aplicável | `ACTION_BOOT_COMPLETED` consta nas isenções situacionais oficiais (sujeita a tipo/versão; target 35+ veta alguns tipos); `ACTION_BOOT` → foreground imediato → worker tenta start real sem UI |
| Negação pelo sistema/OEM/estado (qualquer versão) | `ForegroundServiceStartNotAllowedException`/`IllegalStateException` → catch explícito (`IllegalStateException \| SecurityException`, sem classe de API 31), `DiagnosticLog` `BACKGROUND_BOOT_FGS_DENIED`, ARM persiste; próxima abertura visível consome via gate |
| Serviço aceito (isenção aplicável) | `ACTION_BOOT` → foreground imediato → worker em thread própria (preflight de FS fora da main) → gate (`consumeDecision` + `bootAlreadyActive`) → `restartWebAutomatically(gen)` (admissão automática: honra sentinel, stop, blocked, geração) → sucesso limpa ARM e registra attempt na geração instalada; rejeição transitória mantém ARM |
| `MY_PACKAGE_REPLACED` / `LOCKED_BOOT` / welcomed=false / toggle OFF | Nada (manutenção primeiro; direct-boot sem prefs; onboarding; opt-in) |
| Corrida boot × start visível | `hasPreparing`/`requiresRuntimeProtection`/`isStarting` → `alreadyActive` → CLEAR sem duplicar; barreira de geração decide o vencedor |

Tipos atuais (`AndroidManifest`): `HarnessService` = `specialUse|connectedDevice` com
`PROPERTY_SPECIAL_USE_FGS_SUBTYPE` (servidor local + terminal). Não se afirma vedação nem
liberação desses tipos no boot: a isenção de `ACTION_BOOT_COMPLETED` é situacional e varia
por tipo/versão (ver links no §1 item 8); OEM/estado ainda podem negar — por isso tentativa
real + fallback explícito, nunca presunção. Sem validação em aparelho nesta rodada.

## 3. Chaves (todas locais, fora de backup)

| Chave | Default | Backup? |
|---|---|---|
| `background_start_on_boot_v1` | false | NÃO |
| `background_watchdog_v1` | false | NÃO |
| `background_boot_armed_v1` | false | NÃO |
| `background_watchdog_attempts_v1` | 0 | NÃO |
| `background_watchdog_last_restart_v1` (elapsedRealtime) | 0 | NÃO |
| `background_watchdog_generation_v1` | -1 | NÃO |

Corrompido → fallback OFF/0 via `PreferenceValue` (leitura nunca reescreve).

## 4. `util/ServiceBootPolicy` (puro)

- `decide`: `BOOT_COMPLETED`+opt-in+welcomed → `TRY_FOREGROUND`; `LOCKED_BOOT_COMPLETED` →
  `DEFER_LOCKED`; `MY_PACKAGE_REPLACED`/outras → `IGNORE`.
- `consumeDecision(..., alreadyActive, autoRestartAllowed)`: `!armed`→KEEP;
  `!enabled||!welcomed`→CLEAR; stop/stopping/blocked→CLEAR;
  **`!autoRestartAllowed` (=`canAutoRestart()`: sentinel em arquivo/recovery/unknown)→CLEAR
  — nunca ressuscita stop pré-reboot; próximo boot re-arma**; alreadyActive→CLEAR;
  restore/unresolved/sem ambiente→KEEP; senão CONSUME_AND_START.
- `shouldConsumeArm` delega (`== CONSUME_AND_START`), mantido p/ compat.
- `BootReceiver` captura só `IllegalStateException | SecurityException`
  (`ForegroundServiceStartNotAllowedException` é subclasse da primeira; sem referência a
  API 31 no minSdk 30 — multi-catch com subclasse não compila, provado via javac em E).
- Geração registrada é a efetivamente instalada (lida após admissão), não `gen+1` presumido.

## 5. `util/BackgroundWatchdogPolicy` (puro)

- `MAX_RESTARTS=5`, `BASE_DELAY_MS=30_000` (dobra, teto 480_000), `PROBE_FAILS_BEFORE_RESTART=3`,
  `STABLE_MS = RestartBudget.STABLE_MS` (120_000, fonte única).
- `effectiveAttempts(stored, attemptsGen, currentGen)`: geração diferente → 0 (manual zera).
- `shouldResetBudget(since, now)`: `since>0 && now>=since && now-since>=STABLE_MS`.
- `shouldRestart(...)`: `!enabled`→false (**OFF = zero recovery**); stop/stale/não-candidato/
  probe<3→false; `effectiveAttempts` bloqueado→false; backoff `now-effLast >= delay(eff+1)`
  (geração nova → `effLast=0`, sem dívida da geração morta).

## 6. Glue (sem Controle/device)

- `BootReceiver`: mantém ADB intacto; `TRY_FOREGROUND` → `setBackgroundBootArmed(true)` +
  `ContextCompat.startForegroundService(HarnessService.ACTION_BOOT)`; negação explícita →
  `DiagnosticLog BACKGROUND_BOOT_FGS_DENIED`, ARM fica p/ fallback. Nunca
  `startActivity`, nunca Ticket.
- `HarnessService.ACTION_BOOT`: foreground imediato (contrato 5s) → `handleBootStartCommand`:
  garante keepalive (monitor) + worker `dsha-boot-start` (FS fora da main) → gate →
  `restartWebAutomatically` → sucesso: `recordBackgroundWatchdogRestart(now, instalada)` +
  limpa ARM + `DiagnosticLog BACKGROUND_BOOT_START`; CLEAR: limpa ARM + aposenta o serviço
  de imediato (`retireIdlePreparation`; sem DSH não há motivo p/ ficar ativo); transitório:
  mantém ARM e o tick do keepalive aposenta o ocioso (~15s).
- Keepalive: probe idêntico; `healthy` arma `watchdogHealthySinceMs` e só limpa após
  `shouldResetBudget`; qualquer não-saudável zera a sequência; restart **só se watchdog ON**;
  bloqueado local → `DiagnosticLog BACKGROUND_WATCHDOG_BLOCKED` + notificação visível.
- `stopWebAndSelf`/`retireStoppedRuntime`: limpam orçamento + sequência (stop manual zera).
- `MainActivity.consumeBackgroundBootArm`: fallback do ARM negado; `alreadyActive` =
  `requiresRuntimeProtection()||isStarting()||hasPreparing()`; consome via `enqueueVisible`
  (caminho do botão, gate visível).
- `ConfigStore`: 2 toggles + ARM + attempts/last/generation + record/clear; nada em
  `BACKUP_SETTING_KEYS`/`export*`/`import*` (testes travam).
- `SettingsFragment` + `fragment_settings.xml`: seção "Serviço em segundo plano" (2 toggles +
  estado/lacuna real com `UiText.format(choose(...%d...))`, sem concatenação p/ porta i18n).

## 7. Testes (javac/JUnit puro em E; sem Gradle nesta sessão)

`util/ServiceBootPolicyTest` (13), `util/BackgroundWatchdogPolicyTest` (9, inclui geração +
estabilidade), `core/ConfigStoreBackgroundServiceTest` (Robolectric, 7 — líder executa).
Total javac/JUnit em E: OK (22 tests); sem validação em aparelho nesta rodada.
Compilação: `javac` das 2 policies + 2 testes com `junit-4.13.2` + `hamcrest-core-1.3` do cache
Gradle; execução via `JUnitCore`. Saída em `E:/SIG-DSHA/integracao-01/servico/`.

## 8. Riscos / lacunas declaradas

- `ACTION_BOOT_COMPLETED` é isenção situacional (não garantia): negação por tipo/versão
  (target 35+ veta alguns tipos), OEM ou estado do aparelho mantém o fallback ARM, honesto e
  visível no diagnóstico `BACKGROUND_BOOT_FGS_DENIED`; sem validação em aparelho nesta rodada.
- Boot consome 1/3 do RestartBudget in-memory (via `recordWebFailure` interno da admissão
  automática); orçamento local (5/gen, persistido) raramente vincula antes do upstream em
  loop rápido — alinha visibilidade, não amplia restarts.
- Docs oficiais Android não carregadas integralmente (rede truncada); matriz acima basa em
  comportamento AOSP conhecido + catches existentes no repo + `targetSdk 37`; sem root/isenção
  presumida.
- Sem validação em device nesta rodada; merge/integração pendentes de build+testes do líder.
