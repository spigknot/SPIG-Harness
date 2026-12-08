# SIG Projetos compartilhado — default `/storage/emulated/0/Projetos`, guest correto, bind preservador, permissão mediada

Estado: **design-first, implementação TDD neste worktree (`sig/projetos`)**. Escopo só workspace Projetos; **não altera Controle nem aparelho** (sem ADB, sem boot/watchdog, sem varredura de `/sdcard`).

## 1. Evidência SIG-Harness (somente leitura)

- `Prefs.DEFAULT_CWD = "/storage/emulated/0/Projetos"`; `migrate()` só migra quando ausente ou igual ao home antigo do Termux (`/data/data/com.termux/files/home`); escolha existente é preservada.
- `bootstrap.sh`: `[ -d "$cwd" ] && [ -x "$cwd" ] || cwd="$HOME"` — fallback para `$HOME` com motivo (não diretório / não executável).
- `sig-bridge.mjs`: `webCwd = existsSync(conf.cwd) ? conf.cwd : HOME`; se diferente, loga `[web] cwd ausente, usando HOME`. Sem deleção.
- `MainActivity`: permissão `RUN_COMMAND` mediada com `requestPermissions`; se negada, `failStart("Permissão do Termux necessária", ...)` + diálogo “Configurar o Termux” com copiar-e-abrir. Nada silencioso.

## 2. Decisões (trade-offs)

- **Default canônico = `/storage/emulated/0/Projetos` (host e guest).** Motivo: mesma string do SIG; binds já mapeiam host `/storage/emulated/0` para guest `/sdcard` **e** `/storage/emulated/0` (`ContainerRuntime.binds`), então o guest correto é a mesma string — sem alias improvisado, sem usar outro lugar por acidente.
  - Alias reconhecido como mesma escolha: `/sdcard/Projetos` → canonicaliza para o canônico. Não cria pasta alternativa.
- **Preservar escolhas/dados, sem migração silenciosa.**
  - `ConfigStore.getWorkdir()` continua “armazenado-ou-default”: só quem nunca teve chave ganha o novo default. Valor existente (`/root/...`, custom, ou já compartilhado) é mantido byte a byte. Sem `migrate()` que reescreva.
  - Backup/import só toca `workdir` quando o JSON tem o campo; fora isso mantém.
  - Manutenção externa só desvincula referência privada; nunca percorre, sobrescreve ou apaga conteúdo compartilhado.
- **Permissão mediada, nunca fallback silencioso para privado.**
  - `StorageAccess.granted()` é o único判据 (já usado por `binds()` e pelo `WebPreviewActivity` picker).
  - Novo puro `SigSharedWorkdir.needsPermission(stored, granted)`: compartilhado sem grant → `NEED_PERMISSION`. Chamador deve exibir mediação explícita (página “Device grants” / `PermissionCards` storage, mesmo texto “não obteve acesso…”). Proibido cair para `/root/...` em silêncio ou usar outro lugar.
- **Segredos ficam no privado (sem vazar para compartilhado).**
  - `NativeConfigurationReset.normalizeWorkspace` continua rejeitando `/sdcard` e `/storage/...` (vacina `invalidWorkspaceAndTamperedMappingCannotMoveFiles` intacta). Compartilhado nunca vira destino de `.env`.
  - `HostConfigService.reset()`: se `workdir` é compartilhado, o reset de ambiente usa o workspace privado explícito `/root/deepseek-harness` e a mensagem de retorno declara isso (“workdir compartilhado preservado; ambiente resetado no privado; nenhum arquivo compartilhado tocado”). Registro da operação guarda o workspace privado (formato inalterado); a mensagem é a mediação explícita — não é substituição silenciosa.
- **Binds inalterados, mas travados por teste.**
  - `ContainerRuntime.binds(true)` continua com `/dev /proc /sys /system /apex /fd` + `/storage/emulated/0→/sdcard` e `→/storage/emulated/0`; `binds(false)` sem `/sdcard`. `UserDataBindings` continua só com dado privado + `/run/dsha-rc1-state`. Nenhum bind novo; nenhum delete.

## 3. O que muda neste commit (mínimo)

1. `util/Constants.DEFAULT_WORKDIR`: `/root/deepseek-harness` → `/storage/emulated/0/Projetos`.
2. Novo puro `util/SigSharedWorkdir` (zero import Android) + `SigSharedWorkdirTest` (RED→GREEN).
3. `core/HostConfigService.reset()`: branch explícito para workdir compartilhado (privado para `.env` + mensagem explícita). Sem tocar boot/watchdog/Controle/aparelho.
4. `ui/WorkspaceFilesActivity`: sem fallback silencioso para `linux/ubuntu/root`; se `forGuestDirectory` falhar, mantém diretório anterior/restaurado ou `root` com aviso explícito; se compartilhado sem permissão, exibe `NEED_PERMISSION` em vez de carregar privado.

Fora disso: sem travessia de `/sdcard`, sem criação/deleção de pasta compartilhada, sem probe no aparelho.

## 4. RED (testes que devem falhar antes)

- `defaultWorkdirIsSigSharedRoot`: `Constants.DEFAULT_WORKDIR == "/storage/emulated/0/Projetos"`.
- `aliasCanonicalizesWithoutNewLocation`: `/sdcard/Projetos` → canônico; blank/null → canônico; trailing `/` normalizado; custom preservado.
- `sharedRequiresPermissionFailClosed`: compartilhado + `granted=false` → `NEED_PERMISSION`, nunca `USE_PRIVATE`; com `granted=true` → `USE_SHARED`.
- `existingChoicesPreserved`: `/root/...` e custom nunca viram compartilhado; `needsPermission=false` para privado.
- `noSilentPrivateSubstitutionOrDelete`: resolver nunca retorna caminho privado quando a entrada era compartilhada; nenhuma chamada cria/apaga (puro, sem FS).

## 5. GREEN + aceitação

- Implementar `SigSharedWorkdir` mínimo para passar o RED; trocar o default; branches explícitos acima.
- Não rodar Gradle aqui (líder faz build). Evidência: commit SHA + lista de testes; build/lint/testes pelo líder.
- Riscos conhecidos: `resetConfig` com default compartilhado usa privado para `.env` (declarado); `WorkspaceFilesActivity` com compartilhado sem permissão mostra mediação em vez de conteúdo; DocumentsProvider continua só privado (compartilhado via gerenciador do sistema, sem skeleton).

## 6. Revisão do líder 985758 (P0/P1) — implementado neste worktree, sem integrar

- **P0 (inicialização REAL, não só UI):** `getWorkdir` no core só alimentava backups/reset. Agora propaga até o cwd do processo/sessão no shell que chama o DSH:
  - `WebLaunchCommand.build(..., workdir)` (novo overload; o 5-arg legado mantém `cd '/root'`): compartilhado canônico emite gate de env do host + verificação do pai + `mkdir -m 0700` SÓ de Projetos (sem `-p`) + `cd ... || exit 78` fatal; demais paths só `cd ... || exit 78` fatal, sem mkdir elsewhere. Marcadores pid/sentinel intactos (`WebProcSel.managedWebShell` preservado).
  - `WebLifecycleController.requestStart` (funil único do caminho normal E do boot/watchdog/START_STICKY): compartilhado sem grant → `REJECTED` com mediação explícita (página Device grants), sem fallback silencioso.
  - `launchEnvironment` marca `DSHA_SHARED_WORKDIR=1` só quando compartilhado foi admitido com grant (bind presente); sem isso o guest aborta (exit 78) em vez de usar skeleton ou outro lugar.
  - Evidência de adoção por novos chats (sem aparelho): SIG-Harness `sig-bridge.mjs` usa `cwd: webCwd` no spawn (= cwd do processo DSH define o workspace de novas sessões); DSHA espelha via `cd <workdir>` antes do `exec node` — mesmo mecanismo. Selftest trava `cmdCdFatal` + `procSelLooksLikeWeb` (cd precede o exec, sem fallback para /root).
- **P1 (resolve preserva destino, flag morta removida):** `resolve(stored, granted)` (2-arg) — `/sdcard/...` remapeia preservando sufixo; qualquer compartilhado explícito é preservado (nunca colapsado para Projetos); `hasExplicitChoice` removido.
- **Backup scope/publicData:** `OneClickBackup.selection` rejeita `^/(?:sdcard|storage|mnt)` (vazio, sem varrer) — teste estendido com os casos Projetos; `MaintenanceDataSnapshot` pula `EXTERNAL={sdcard,storage,...}`; `publicData=Documents/dshdata` é mapeamento separado e inalterado. Compartilhado NÃO entra em backup one-click (documentado); nenhum outro diretório é exportado no lugar.
- **Execução sem Gradle (sem paralelo com o build do líder):** `E:/SIG-DSHA/integracao-01/projetos/ProjetosSelfTest.java` compila só fontes puras via `javac` e executa 38 checks contra o código de produção (`SigSharedWorkdir`, `WebLaunchCommand`, `WebProcSel`): `ran=38 failed=0 SELFTEST_GREEN` (`selftest-output.log`). JUnit (`SigSharedWorkdirTest`, `WebLaunchCommandTest`, `OneClickBackupTest`) fica para o Gradle do líder — ainda NÃO integrar.

## 7. QA review-integracao (2 P1 + P2) — correções deste worktree, sem push

- **Gate ANY-shared antes do cd:** `WebLaunchCommand` emite `[ DSHA_SHARED_WORKDIR=1 ] || exit 78` com mensagem para QUALQUER `isShared` (não só o canônico); `mkdir` continua SÓ no canônico; sem `mkdir -p`, sem fallback `/root`.
- **Snapshot único:** bloco de lançamento lê `config.getWorkdir()` uma vez (`launchWorkdir`), revalida `needsPermission` (falha com a mensagem de acesso) e usa o mesmo valor no `runCoreCommand(..., launchWorkdir)` e no `put("DSHA_SHARED_WORKDIR","1")`. Sem releitura no meio.
- **Importações estritas:** `SigSharedWorkdir.canonicalize` rejeita NUL/CR/LF; `checkImport` exige absoluto + canonicaliza alias; `ConfigStore.setWorkdir/importBackupSettings/prepareHostSettings` usam `checkImport` (falha `SETTINGS_PATH`, sem gravar verbatim); `WebLaunchCommand` rejeita `\r` além de `\0`/`\n`.
- **Sem seguir link:** snippet guest checa `[ ! -L dir ]` antes do `mkdir`/`cd` (canônico: antes e depois do mkdir); symlink aborta em vez de herdado.
- **Mensagem do exit 78:** guest ecoa códigos (`NEEDS_PERMISSION/PARENT_MISSING/LINK/CREATE_FAILED/CD_FAILED`) no stderr; `WebLifecycleController.exited()` mapeia `!hadAuth && exit==78 && isShared(workdir)` para a mesma mediação de acesso do funil (Device grants), em vez do genérico "waiting auth".
- **Execução:** `ProjetosSelfTest.java` via `javac`/`java` (sem Gradle): `ran=49 failed=0 SELFTEST_GREEN` (`selftest-output.log`). JUnit (`SigSharedWorkdirTest`, `WebLaunchCommandTest`, `OneClickBackupTest` c/ casos Projetos) fica para o Gradle do líder — ainda NÃO integrar, sem push.
- **Não tocado:** `WorkspaceFilesActivity` (mediação persistente do líder em `77a26f66`).

## 8. CI 44f08129 — 7 falhas em WebLifecycle* (diagnóstico + fix neste worktree, sem push)

- **Causa:** fixtures `WebLifecycleResponsivenessTest.create()` (reusado por `WebLifecycleStartProtectionTest`) nunca fixavam workdir → default real compartilhado + `granted=false` no Robolectric → `requestStart` REJECTED pelo gate. Testes que esperavam `ACCEPTED` + worker enfileirado quebraram (`remove(0)` em fila vazia / asserts de aceitação).
- **Fix sem enfraquecer o gate:** `create()` fixa workdir privado explícito `/root/unit-test-workdir` (só nesses testes não relacionados); teste real novo `sharedDefaultWorkdirWithoutGrantIsRejectedWithoutSubstitutingPrivate` trava `startWeb==false` + mensagem Device grants + fila vazia + `!isStarting` com o default compartilhado sem grant.
- **Execução:** JUnit fica com o Gradle do líder (sem paralelo aqui). Puro executado via `javac`/`java`: `ran=52 failed=0 SELFTEST_GREEN` (`selftest-output.log`).

## 9. Lead round 2 — AIOOBE dentro de `granted()` + curto-circuito + shadow (sem push)

- **Confirmado pelo repo:** `GrantsAccordionTest.NoStorageManager` documenta que o `isExternalStorageManager` nativo "vai越界 (AIOOBE)" no Robolectric sem volume; e Java sempre avalia o argumento `StorageAccess.granted(ctx)` antes de `needsPermission` — ou seja, TODO `startWeb` nos fixtures (mesmo privado) estourava no `Environment`, não só no `remove(0)`.
- **Fix sem enfraquecer o gate:** admissão e recheck do launch exigem `isShared(workdir) && needsPermission(workdir, granted)` — privado nunca toca `Environment`; compartilhado mantém `NEED_PERMISSION` fail-closed. `exited()` já só usava `isShared`.
- **Teste REJECTED determinístico:** `NoStorageManager` local (mesmo padrão `GrantsAccordionTest`, `return false`) + `@Config(shadows=...)` no teste — sem depender do comportamento nativo. Fixtures não relacionados seguem com `/root/unit-test-workdir`.

## 8. Lead round 3 — 75/76 effd6254: `@Config` de método perdeu o `HostMetadata`

- **Causa exata:** meu teste REJECTED declarava `shadows={NoStorageManager}` e perdeu o `HostMetadata` (lstat mockado) que todos os testes irmãos declaram; sem ele, `AndroidBackupFileSystem` falha no `Os.lstat` nativo → `ConfigurationSnapshots.blocked()` retorna `true` por qualquer `IOException` → `readyProfile` falha em `assertFalse(pending)`. Cada método precisa declarar o conjunto completo de shadows que usa; SDK/application seguem herdados da classe.
- **Fix sem enfraquecer:** `shadows={HostMetadata, NoStorageManager}` no teste — lstat mockado (pending false) + grant `false` determinístico (REJECTED com mensagem). Asserções intactas.

## 9. Fora de escopo (não fazer)

- Portas 3080/3090, Controle, aparelho (sem probe), varredura de `/sdcard`, deleção em `/storage/...`, migração automática de workdir existente, push.
