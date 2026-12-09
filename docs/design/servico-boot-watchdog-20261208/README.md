# Serviço em segundo plano: iniciar no boot + watchdog limitado com backoff (design)

- Data: 2026-12-08 (UTC-3) · REV.2 (revisão P0 do líder)
- Branch: `sig/servico` (worktree `.agents/worktrees/servico`), base `cf2a6a9`
- Escopo: opções persistentes independentes (boot ON por padrão em instalação nova,
  modelo opt-out; watchdog continua OFF); boot com FGS real sem
  abrir UI (fallback explícito só quando negado); watchdog limitado com backoff sem competir
  com upstream; OFF = sem recovery; stop manual respeitado inclusive em corridas; falha
  repetida visível; reset do orçamento só após 120s estáveis; restrições Android; central
  remota isolada (outro agente); não mexer em Controle/device.
- Logs/temp: `E:/SIG-DSHA/integracao-01/servico` (não rodar Gradle simultâneo; build pelo líder).

## 1. Requisitos (REV.2)

1. Duas opções persistentes, independentes (boot default ON em instalação nova,
   modelo opt-out; watchdog default OFF):
   - `background_start_on_boot_v1` — boot tenta subir o FGS e iniciar o DSH sem abrir UI.
   - `background_watchdog_v1` — watchdog limitado com backoff (inalterado, default OFF).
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
| `background_start_on_boot_v1` | **true se ausente** (instalação nova); valor gravado senão | NÃO |
| `background_watchdog_v1` | false | NÃO |
| `background_boot_armed_v1` | false | NÃO |
| `background_watchdog_attempts_v1` | 0 | NÃO |
| `background_watchdog_last_restart_v1` (elapsedRealtime) | 0 | NÃO |
| `background_watchdog_generation_v1` | -1 | NÃO |

Corrompido → fallback OFF/0 via `PreferenceValue` (leitura nunca reescreve).
Modelo opt-out do boot (decisão do líder, 2026-12-09): chave ausente = ON (instalação
nova e upgrade sem toque herdam o novo default); chave presente vale o gravado —
opt-out explícito (`false`) sobrevive a upgrades; presente-mas-ilegível = OFF
(fail-closed, nunca default-ON). `welcomed==false` continua vetando qualquer
tentativa (onboarding primeiro). Watchdog inalterado (default OFF).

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

## 7. Testes (javac/JUnit puro + Robolectric em slot Gradle próprio autorizado)

`util/ServiceBootPolicyTest` (14, inclui fresh-default exige onboarding), `util/BackgroundWatchdogPolicyTest` (18, inclui geração +
estabilidade + estagnação + boot-retry), `core/ConfigStoreBackgroundServiceTest` (Robolectric, 11 — fresh ON, opt-out/in no upgrade, fail-closed),
`HarnessServiceStalledDiagnosisTest` (Robolectric, 5 — serviço real + controller dublado),
`HarnessServiceBootResumeTest` (Robolectric, 18 — worker espera restore e inicia sem Activity;
opt-out/stop/budget/concorrência preservados; keepalive re-dirige com backoff e aposenta
quando nada pende; rastreio por gate + dedupe; interleaving f31005ed) e
`core/WebLifecycleToolsStageFailureTest` (Robolectric, 2 — start
admitido morre no estágio runtime-tools sem lançar node, com gate de recovery fechando
retries; vale p/ admissão automática do BOOT e p/ manual). Total: 68/68 (Gradle) + 32
puros (javac/JUnit), BUILD SUCCESSFUL, slot Gradle próprio autorizado; sem validação em
aparelho (PJA110 intocado).
Compilação pura: `javac` das 2 policies + 2 testes com `junit-4.13.2` + `hamcrest-core-1.3`
do cache Gradle; execução via `JUnitCore` (31 tests). Saída em
`E:/SIG-DSHA/integracao-01/servico/`.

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

## 9. Incidente PJA110 pós-reboot (análise por código, sem tocar o telefone)

Sintoma (líder): FGS `BOOT_START` permitido; `BACKGROUND_BOOT_START gen=1`; último estágio
`Check bundled runtime tools` (= `检查随包运行工具`, `StartupPipeline` pré-`runtime.ready()`);
5 min porta recusada sem node e sem serviço; início posterior com Activity funcionou.

Evidências verificadas no checkout (causa com prova, sem adivinhação):
- V1. O log `BACKGROUND_BOOT_START gen=1` só existe no ramo `restartWebAutomatically()==true`
  (`HarnessService.runBootAttempt`): admissão automática OK, fence de geração passou.
- V2. O `recordWebFailure` interno da admissão é no-op em estado fresh (`RestartBudget.fail`
  retorna false com geração não rastreada) — sem poluição de orçamento.
- V3. Último estágio `tools` = `timing.run("runtime-tools", boot.ensureRuntimeFiles())`
  (`nativeFiles.prepare` + `ensurePatches`/`RuntimeTools.prepare`: IO limitado, `deviceDns`
  é snapshot em cache, `GuestScriptBudget.checkpoint` é no-op sem budget ativo).
- V4. QUALQUER throw de `tools()` até saída pré-auth do node (`startWeb` catch,
  `exited()` sem auth): `finishStart` + `recordWebFailure`, `currentRun` NUNCA é limpo
  (sem `currentRun = null` no código), probe vira UNCONFIGURED para sempre, nenhum watchdog
  restarta (só UNAVAILABLE é candidato), `requestStartupRecovery(true)` provável
  (`!safe`) → serviço fica ativo com notificação enganosa. Defeito determinístico.
- V5. Com `currentRun` setado, `requiresRuntimeProtection()` é true e NENHUM caminho em
  código aposenta o serviço (só morte do processo + auto-retire do STICKY, `stopSelf` por
  falha de foreground — excluída pelo log — ou stop do usuário). Logo "sem serviço"
  ⟹ processo morreu após o `BOOT_START` (LMK/OOM/crash; STICKY reiniciou e auto-aposentou).
  A causa da morte não é determinável pelo checkout.
- Hipótese descartada com evidência: corrida com restore (`restoreChecking` → admissão
  automática REJEITADA, sem `BOOT_START`). O log prova admissão; sem wait adicionado.
- V6 (novas evidências, sem tocar o telefone). (a) ApplicationExitInfo não registra saída
  do processo principal na janela BOOT→abertura manual (só eventos anteriores de install):
  não prova que nunca morreu, mas enfraquece morte como explicação única. (b) Falha
  terminal SEM morte existe em código: guest emite issue estruturada pré-auth (drainer →
  `hasExplicitStartupFailure` → `failedWebPage` → `stopWeb` → stop completo → retire):
  sem node E sem serviço, com início manual posterior funcionando — o único caminho em
  código que aposenta o serviço sem ação do usuário nem morte. Não foi observado issue
  guest no tail disponível; permanece hipótese a confirmar, não fato.
- V7. Comparação manual × BOOT em cold process (mecanismos, não sintomas): locks
  (`PREPARE_LOCK`, `RuntimeTools.LOCK`, `RuntimeHostPorts.Scope` = ThreadLocal
  reentrante, sem bloqueio cross-thread), executor (`io` single-thread FIFO; restore
  sem registro conclui em ms; sem espera ilimitada), Looper/init
  (`DshaApp.onCreate` idêntico nos dois caminhos; sem Activity nada no start depende de
  `ForegroundActivity`), sem dependência de activity no caminho BOOT (sem
  `prepareVisibleStart`/`ensureRuntimeForeground`/ticket). Conclusão: passado o gate, o
  pipeline é o MESMO; a divergência boot×manual está no ambiente/processo (guest,
  storage, DNS no cold boot), não no código de admissão.
- V8. Teste de integração reproduzindo a parada no stage (host, sem aparelho):
  `WebLifecycleToolsStageFailureTest` (2 testes): start admitido (automático do BOOT e
  manual) morre no estágio runtime-tools sem lançar node (fake proíbe `execRootfs` e
  conta chamadas), falha registrada com o stage exato, gate de recovery fecha retries
  (`canAutoRestart()==false`, `isStartupRecoveryRequested()==true`), geração estável.
  Trial: RED inicial por gates do harness (Os.lstat real no host → shadow
  `HostMetadata` copiado do padrão do repo; maintenance/repair exigem descritores
  coincidentes + `RuntimeHostPorts` provider instalado como o app real faz), GREEN após.
  O teste trava que QUALQUER throw pré-launch (incl. tools) vira remanescente
  diagnosticável — exatamente o estado que o PJA110 exibiu antes de o serviço sumir.

Mudanças desta rodada (sem Controle/device; QA vetou aposentar sem falha terminal
atestada — auth vazia nunca é prova, guarda nunca é contornada):
- `BackgroundWatchdogPolicy.shouldReportStalledStart(...)` (puro + 4 testes): mesma
  condição do remanescente, mas alimenta SÓ diagnóstico deduplicado
  (`BACKGROUND_START_STALLED`, uma linha por geração) — sem retire, sem alegar terminal.
- `HarnessService.noteStalledStartIfRemnant()` (seam p/ teste host): avalia a condição no
  controller real e marca uma vez por geração. Fluxos saudável/iniciando/stop/preparing/
  restore/não-resolvido nunca marcados (testes travam).
- `HarnessServiceStalledDiagnosisTest` (Robolectric, 5 — serviço real + controller
  dublado): remanescente marca exatamente 1× em N ticks sem parar o serviço e sem
  restart; preparação, nova geração, auth viva, sessão viva, restore ambíguo e stop
  confirmado não geram marca. RED comprovado contra semântica 1292caeb (mutação
  temporária sem dedupe: `expected:<1> but was:<5>`); GREEN 5/5 no código final.
  Suite completa: 14+18+11+5+18+2 = 68/68 (Gradle) + 32 puros, BUILD SUCCESSFUL.
- Marcador `SERVICE_RETIRE_IDLE` em `retireIdlePreparation` (só registra aposentadoria
  real, já deduplicado): morte do processo não passa pelo `onDestroy` e não deixa
  marcador — próximo incidente decide-se pelo tail do diagnóstico.

Diagnóstico específico proposto (sem credenciais, sem loop, uma leitura):
1. No aparelho, página de diagnóstico/log do app, trecho do reboot: procurar nesta ordem
   `BACKGROUND_BOOT_START gen=N` → `WEB_FAILURE`/`启动失败`/`CRASH` →
   `BACKGROUND_START_STALLED` / `SERVICE_RETIRE_IDLE`.
   - `WEB_FAILURE` + `BACKGROUND_START_STALLED` + serviço presente = remanescente
     (pós-fix: visível, sem loop, aguardando ação do usuário).
   - `CRASH` (+`OutOfMemoryError` ou thread) = morte por exceção não tratada/OOM.
   - Só `BOOT_START` e gap, sem `CRASH`, sem `SERVICE_RETIRE_IDLE`, serviço ausente =
     morte externa (LMK). Próximo passo então: `dumpsys activity services` + `logcat -b
     events` (`am_kill`/`am_proc_died`, `lowmemorykiller`) no próximo boot com a opção
     ligada — UMA captura, sem loops.
2. Confirmar `web_consecutive_failures`/`requestStartupRecovery` no estado pós-falha
   (explica por que o watchdog não retentou: UNCONFIGURED + recovery).
## 10. Incidente d4b2ee6d: ARM KEEP sem wake (worker single-shot + retire)

Sintoma (líder): FGS permitido pós-BOOT_COMPLETED (CE desbloqueado);
SERVICE_RETIRE_IDLE generation=0, nenhum BACKGROUND_BOOT_START, porta fechada 6min,
sem saída de processo. Causa: worker correu 1x durante gate transitória (restore)
→ KEEP → keepalive aposentou o serviço (sem proteção, gen 0); ARM ficou, mas ninguém
reavalia sem Activity — estacionado para sempre, sem wake quando a gate abre.

Fix (sem Controle/device; TDD; sem retry irrestrito, sem diagnóstico conclusivo):
- Worker espera a gate transitória (só restore se resolve sozinho; 60s, poll 1s, fora
  da main) e reavalia; env-não-pronto continua exigindo usuário (sem espera inútil).
- BackgroundWatchdogPolicy.bootRetry (puro + 5 testes): orçamento COMPARTILHADO
  (teto 5/ep + backoff 30s→8min); primeira tentativa do episódio é imediata
  (uptime pós-reboot é pequeno); nova geração zera.
- Keepalive idle: ARM + gate verde + budget → UMA tentativa inline
  (attemptBootStartOnce: registra admitida E rejeitada no ledger p/ espaçar/capar);
  sem ARM → aposenta; ARM morto (CLEAR/budget esgotado) → limpa + aposenta; ARM vivo
  mas gate fechada → aposenta sem limpar (manual retoma). Stop explícito/opt-out
  nunca ressuscita (CLEAR em todos os ramos); manual ignora o budget (intenção do
  usuário sempre vale).
- `HarnessServiceBootResumeTest` (18, TDD RED→GREEN): transitória→pronto sem Activity;
  opt-out/stop; budget esgotado; concorrência; re-drive com backoff; retire idle;
  env-não-pronto mantém ARM; rastreio por gate + dedupe; interleaving f31005ed.
  RED inicial: API inexistente (compile fail) + gate fechada até episódio-imediato
  virar teste puro + parked-sem-wake.

## 11. Rastreio boot-arm (só diagnóstico, sem mudar lógica — critério reprovou na 53d55aed)

Levantamento prévio: nenhum log/recibo existente distingue qual gate decidiu
CLEAR/KEEP/RETRY (BOOT_START, STALLED, RETIRE_IDLE, WEB_HEALTH e prefs avulsas
registram estados, não a decisão; `canAutoRestart()==false` não diz qual condição).
Lacuna confirmada → rastreio mínimo, sem tocar tentativas:
- `BootArmVerdict(action, gate)` em `HarnessService`: mesma ordem de
  `ServiceBootPolicy.consumeDecision` (fonte da DECISÃO continua sendo ele),
  só nomeia a gate: `idle opt_out not_welcomed user_stopped stopping blocked
  no_auto active restore unresolved env ready wait exhausted prefs`.
- Linha `BOOT_ARM <AÇÃO> <gate> generation=<n> t=<elapsedMs>` (sem URLs, tokens,
  portas ou prefs; timestamp do próprio log + `t=` monotônico).
- Worker registra 1 linha por execução (inclui `restore` ao ENTRAR na espera);
  keepalive registra só TRANSIÇÃO de (ação,gate,geração) — tick repetido não repete.
- `HarnessServiceBootResumeTest` +6: cada gate travada (opt_out, exhausted, wait,
  ready, restore→ready, env) + dedupe (3× igual = 1 linha; mudança = 2ª linha).
- Proposta (sem implementar): com o tail do próximo incidente, se `wait` repetir
  sem `ready`, o backoff está longo demais; se `exhausted` aparecer sem falha
  visível, o ledger mistura boot+watchdog e merece orçamento separado; se `restore`
  nunca virar `ready`, a espera de 60s é curta. Sem esse tail, nenhum ajuste.
## 12. f31005ed: retire na conclusão do restore estaciona ARM sem wake (diagnóstico)

Evidência (read-only, sem aparelho): FGS permitido pós-BOOT_COMPLETED; no mesmo segundo
`SERVICE_RETIRE_IDLE gen=0` + `BOOT_ARM KEEP restore gen=0`; boot_armed true ao fim de
6min; sem node, sem saída de processo, sem watchdog.

Inventário completo (código; sem inferir ordem de timestamps):
- Chamadores de retireIdlePreparation: finishVisibleStart (ticket cancelado; N/A no boot),
  callback de conclusão do restore no onCreate (DIRETO; o único alcançável no mesmo segundo
  do BOOT), onStartCommand tail (BOOT retorna antes; N/A), runBootAttempt CLEAR
  (f31005ed registrou KEEP; N/A), keepaliveIdle (1º tick em 15s; N/A), finishPreparationAttempt
  (PREPARE/STOP; N/A). stopSelf diretos: falha de foreground (excluída), retireStoppedRuntime
  (requer stop manual concluído; N/A).
- Escritas do ARM: set true SÓ em BootReceiver (TRY_FOREGROUND); limpa em runBootAttempt
  (sucesso), keepaliveIdle (CLEAR) e MainActivity.consume. Retire nunca limpa ARM.
- Flag de restore: setada de forma SÍNCRONA em restoreRunningWebSession (antes do io),
  logo onCreate já sai com proteção; worker posterior sempre a vê ligada primeiro.

Cadeia (ordem parcial, sem timestamps): ARM=true → onCreate (restoring=true, promoted) →
onStartCommand BOOT (keepalive dorme 15s; worker spawnado lê restoring=true, traça
KEEP/restore, espera até 60s) → io conclui restore (nada vivo; restoring=false) →
callback do onCreate: current==this, promoted, sem proteção → retireIdlePreparation
DIRETO → keepalive morto + stopSelf (SERVICE_RETIRE_IDLE gen=0) → onDestroy limpa
current → worker acorda (<=1s), vê current!=this, sai sem tentar. ARM fica, nada mais
roda: estacionado, sem node, sem wake, sem saída de processo (stop gracioso).

Reproduzido no host: HarnessServiceBootResumeTest.restoreCompletionMustNotParkArmedBootWithoutWake
(serviço real + callback de restore capturado + worker real + retire real): assinatura
idêntica (KEEP/restore + RETIRE_IDLE gen0 + stopped + ARM + sem BOOT_START).
Invariante RED: nunca serviço-morto-com-ARM-pendente (falha no código atual).

Proposta (NÃO implementada aqui, por decisão do lead): ao aposentar com ARM pendente e
worker em espera, adiar o retire até o worker decidir (guarda de proteção estendida),
ou fazer o worker, ao sair por current!=this com ARM seu, postar reavaliação única.
NÃO apenas aumentar BOOT_RESTORE_WAIT_MS (não cobre a condição de corrida) e NÃO
mudar orçamento/CLEAR. Teste RED acima vira GREEN com o fix.

## 13. Fix f31005ed: callback de restore adia retire com ARM pendente (GREEN)

Implementado (mínimo; sem mexer em retry, gates, orçamento ou stop/opt-out):
- Callback de conclusão do restore no `onCreate`: antes de aposentar, se ARM
  pendente (`isBootArmed`), mantém o serviço vivo (garante keepalive + refresh)
  para o worker decidir; sem ARM, aposenta como antes. Sem vida indefinida: o
  worker resolve em tempo limitado e o keepalive reavalia/aposenta em seguida.
- `keepaliveIdle` reutiliza o mesmo `isBootArmed()` (refactor semântico idêntico).
- Ordem inversa coberta: restore concluído antes do worker nascer → deferral
  mantém o vivo → worker inicia normalmente.
- Opt-out/stop: callback com ARM morto aposenta normal; user-stop adiado no
  callback é limpo pelo keepalive (CLEAR) no tick seguinte — sem ressurreição.
- Env-não-pronto: callback adia; keepalive aposenta; ARM fica p/ abertura manual.
- `HarnessServiceBootResumeTest`: 13→18 (RED virou GREEN sem afrouxar assertions;
  +4 novos: ordem inversa, opt-out no callback, user-stop até keepalive, env no
  callback). Suite: 63/63 GREEN. Descriptor: fadaa009→829ba0e5.

## 14. Boot ON por padrão em instalação nova (exigência do líder, 2026-12-09)

`isBackgroundStartOnBoot()`: chave ausente → true (instalação nova e upgrade sem
toque herdam o novo default — modelo opt-out); chave presente vale o gravado
(opt-out explícito `false` sobrevive a upgrades); presente-mas-ilegível → false
(fail-closed, nunca default-ON). `welcomed==false` continua vetando qualquer
tentativa (onboarding primeiro). Watchdog inalterado (default OFF); LAN intocada;
seção background do ConfigStore apenas (sem edição fora dela).
UI: hint do toggle atualizado (default-ON, pode desligar); switch reflete o getter.
TDD: `ConfigStoreBackgroundServiceTest` +4 (fresh ON, opt-out/in no upgrade,
corrupt fail-closed) + `ServiceBootPolicyTest` +1 (fresh-default exige onboarding).
Suite: 14+18+11+5+18+2 = 68/68 + 32 puros. Descriptor: b235e974.
