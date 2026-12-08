# Serviço em segundo plano: iniciar no boot + watchdog limitado com backoff (design)

- Data: 2026-12-08 (UTC-3)
- Branch: `sig/servico` (worktree `.agents/worktrees/servico`), base `cf2a6a9`
- Escopo: opções persistentes independentes, desligadas por padrão; boot sem Activity nem bypass de gate; watchdog limitado com backoff sem competir com upstream; stop manual (inclusive corridas) e falha repetida visível; restrições Android; sem auto-start local via central remota (outro agente trata launcher); não mexer em Controle (`HarnessController`/`WebLifecycleController`) ou device (`DeviceBridgeService`/ADB).
- Logs/temp: `E:/SIG-DSHA/integracao-01/servico` (não rodar Gradle simultâneo; build pelo líder).

## 1. Requisitos

1. Duas opções persistentes, independentes, default OFF:
   - `background_start_on_boot_v1` (iniciar no boot)
   - `background_watchdog_v1` (watchdog limitado com backoff)
2. Boot explícito funciona mesmo com aba remota selecionada; **não** condicionar a `isLanMode`/`entryTarget` (decisão líder 08/12). Central remota = Activity launcher separada que nunca solicita start local (cliente confirma: sem `prepareVisibleStart`/`requestStart`, sem start/stop/extract, sem BootReceiver/Service novo; cookie `dsh-auth-*` escopado a `http://127.0.0.1/`).
3. Não competir com upstream: com toggles OFF, comportamento idêntico ao atual; com watchdog ON, continuar chamando `canAutoRestart()`/`restartWebAutomatically()` (única via de restart), apenas com orçamento mais estreito + backoff.
4. Respeitar stop manual inclusive corridas: checar `isUserStopped`/`isStopping`/`isRestartBlocked`/geração antes **e** depois do probe; `START` enfileirado após stop não ressuscita runtime (regra já existente em `HarnessService.onStartCommand`).
5. Falha repetida visível: quando orçamento esgota ou `isRestartBlocked()`, notificação mostra "falha repetida, auto restart pausado; toque para ver opções", sem retry silencioso infinito.
6. Restrições Android: boot não inicia Activity; não contorna `WebStartProtection` (ticket visível); `startForegroundService` a partir de background pode lançar `ForegroundServiceStartNotAllowedException`/`IllegalStateException` — capturar e deixar ARM pendente para próximo `MainActivity` visível.
7. Boot sem gate bypass: boot apenas ARMA (`background_boot_armed_v1`); Node só inicia no caminho visível normal (`prepareVisibleStart` → `requestStart`), com `welcomed`, ambiente pronto, sem stop sentinel, sem `restoreChecking`.
8. Não tocar Controle/device: só ler `HarnessController` via getters existentes; `ConfigStore` só adiciona getters/setters com prefixo `background_*`; `DeviceBridgeService`/ADB intocado.
9. UI nativa: seção "Serviço em segundo plano" em `SettingsFragment` com 2 toggles + estado/lacuna real do watchdog.

## 2. Decisões

### 2.1 Chaves (todas locais, fora de backup)

| Chave | Default | Backup? |
|---|---|---|
| `background_start_on_boot_v1` (bool) | false | NÃO (`BACKUP_SETTING_KEYS` intocado) |
| `background_watchdog_v1` (bool) | false | NÃO |
| `background_boot_armed_v1` (bool) | false | NÃO |
| `background_watchdog_attempts_v1` (int) | 0 | NÃO |
| `background_watchdog_last_restart_v1` (long, elapsedRealtime) | 0 | NÃO |

Corrompido (não-bool/int/long) → fallback OFF/0 via `PreferenceValue` (leitura nunca reescreve).

### 2.2 `util/ServiceBootPolicy` (puro, sem Android)

```java
enum BootDecision { IGNORE, ARM, DEFER_LOCKED }
BootDecision decide(String action, boolean startOnBootEnabled, boolean welcomed)
boolean shouldConsumeArm(enabled, welcomed, armed, userStopped, stopping, restartBlocked,
                         restoreChecking, hasUnresolvedSession, environmentReady)
```

- `!enabled || !welcomed` → `IGNORE` (onboarding/`welcomed==false` nunca arma).
- `LOCKED_BOOT_COMPLETED` → `DEFER_LOCKED` (prefs credential-protected indisponíveis; não ler/escrever).
- `MY_PACKAGE_REPLACED` → `IGNORE` (upgrade vai para manutenção; mesmo princípio do gate de overwrite).
- `BOOT_COMPLETED` + enabled + welcomed → `ARM` (apenas persiste `armed=true`; não inicia Service/Node).
- `shouldConsumeArm`: todos verdadeiros → consumir no próximo `MainActivity` visível via caminho normal; qualquer stop/blocked/restore/unresolved/sem ambiente → não consumir (mantém ARM? Não: se `userStopped||stopping||restartBlocked`, limpar ARM para não ressuscitar; se só `!environmentReady`, manter ARM para tentar após manutenção).
- Ação nula/vazia → `IGNORE`.

### 2.3 `util/BackgroundWatchdogPolicy` (puro, sem Android)

- `MAX_RESTARTS = 5`, `BASE_DELAY_MS = 30_000`, `MAX_DELAY_MS = 480_000`, `PROBE_FAILS_BEFORE_RESTART = 3` (igual ao `KEEPALIVE_MAX_FAIL` atual para não competir).
- `delayForAttempt(n) = min(BASE * 2^(n-1), MAX)` (30s,60s,120s,240s,480s). `n<1` → BASE; overflow saturado em MAX.
- `shouldRestart(enabled, probeFails, restartAttempts, now, lastRestartAt, userStopped, stopping, restartBlocked, generationMatches, restartCandidate)`:
  - `!enabled` → false (chamador usa caminho legado).
  - stop/stale/generation mismatch/não-candidato → false.
  - `restartBlocked || restartAttempts >= MAX` → false (visível, sem retry).
  - `probeFails < 3` → false.
  - `now - lastRestartAt < delayForAttempt(attempts+1)` → false (backoff).
  - senão true.
- `isBlockedLocally(attempts) = attempts >= MAX`.
- `statusText(...)`: `"Watchdog desligado"` / `"Watchdog limitado: X/5, próxima em Ys"` / `"Falha repetida, auto restart pausado (5/5)"` — UI mostra lacuna real (`now-lastRestartAt` vs delay).
- Reset: qualquer `HTTP_READY` saudável zera `attempts`; stop manual bem-sucedido zera e limpa ARM.

### 2.4 Glue mínimo (sem Controle/device)

- `BootReceiver`: mantém ADB intacto; após bloco ADB, avalia `ServiceBootPolicy.decide(action, config.isBackgroundStartOnBoot(), config.isWelcomed())`:
  - `ARM` → `config.setBackgroundBootArmed(true)` + tenta promoção oportunista de `HarnessService` via `ensureRuntimeForeground` embrulhada em try/catch (`ForegroundServiceStartNotAllowedException`/`IllegalStateException` → mantém ARM, sem crash, sem Activity).
  - `DEFER_LOCKED`/`IGNORE` → nada (LOCKED não toca prefs).
  - Nunca `startActivity`; nunca cria `Ticket`; nunca chama `requestStart`/`startProtectedWeb`.
- `HarnessService` watchdog:
  - Toggle OFF (default): caminho atual byte-equivalente (`KEEPALIVE_INTERVAL_MS=15s`, `MAX_FAIL=3`, `COOLDOWN=120s`).
  - Toggle ON: mesmo probe (`WebHealthProbe`), mas restart passa por `BackgroundWatchdogPolicy.shouldRestart(...)` com `attempts/lastRestart` de `ConfigStore`; sucesso persiste `recordBackgroundWatchdogRestart(now)`; `healthy()` limpa; bloqueado localmente ou `isRestartBlocked()` → notificação visível + sem restart até ação manual (`retireStoppedRuntime`/`stopWebAndSelf` limpam).
  - Geração checada antes e depois do probe (corrida stop manual).
- `ConfigStore`: 6 getters/setters + 3 de estado; nenhum entra em `BACKUP_SETTING_KEYS`/`export*`/`import*` (testes travam exclusão).
- `SettingsFragment` + `fragment_settings.xml`: seção "Serviço em segundo plano" após "Experiência": toggle boot, toggle watchdog, status TextView (`settings_background_status`) atualizado em `onResume` com `isRestartBlocked()` + attempts + próxima janela.

## 3. O que NÃO faz

- Não cria Service/Receiver/Activity/Provider novo; não altera `AndroidManifest` (permissões/FGS types intactos).
- Não altera `HarnessController`/`WebLifecycleController`/`RestartBudget`/`WebStartProtection`/`DeviceBridgeService`/`AdbKeepAliveReceiver`.
- Não lê/escreve `/sdcard`/workspace (projetos confirma: sem varredura, sem fallback silencioso).
- Não condiciona boot a LAN/entryTarget/aba remota.
- Não exporta/importa as novas chaves; upgrade preserva valor local; restore nunca reabilita.

## 4. Testes (TDD, sem Gradle nesta sessão; líder executa)

- `util/ServiceBootPolicyTest` (puro JVM): default OFF→IGNORE, LOCKED→DEFER, PACKAGE_REPLACED→IGNORE, BOOT+enabled+welcomed→ARM, BOOT sem welcomed→IGNORE, ação nula→IGNORE, `shouldConsumeArm` com stop/stale/blocked/environment.
- `util/BackgroundWatchdogPolicyTest` (puro JVM): delays 30/60/120/240/480 + saturação, `!enabled`→false, probeFails<3→false, backoff ainda não decorrido→false, bloqueado→false, stop/stale→false, caminho feliz→true, `isBlockedLocally`.
- `core/ConfigStoreBackgroundServiceTest` (Robolectric): defaults OFF/0, persistência reload, exclusão de `hostSettingsState`, corrompido→fallback, attempts/lastRestart/armed round-trip.
- Portas de aceitação (líder): `dsha-gradle :app:testStandardDebugUnitTest --tests '*ServiceBootPolicyTest' --tests '*BackgroundWatchdogPolicyTest' --tests '*ConfigStoreBackgroundServiceTest'` + `format-java-tree.py --check` + `git diff --check`.

## 5. Riscos / lacunas declaradas

- FGS a partir de `BOOT_COMPLETED` pode ser negado (Android 12+); ARM cobre com retry no próximo foreground visível — não é "start instantâneo no boot", é "armar + concluir na primeira abertura". Documentado na UI ("conclui na próxima abertura").
- `MY_PACKAGE_REPLACED` nunca auto-inicia (manutenção primeiro).
- Watchdog limitado NÃO aumenta confiabilidade; apenas evita loop infinito e dá visibilidade. Jail Doze/OEM continua matando; texto não promete "sempre ativo".
- Sem validação em device nesta sessão (sem Gradle local por coordenação; sem instalar teste/debug).
