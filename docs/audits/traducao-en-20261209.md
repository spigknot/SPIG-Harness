# Tradução EN do app — cobertura, limites e resíduos (2026-12-09, worktree sig/traducao-en sobre d6c80986)

Objetivo do usuário: todo o texto visível do SIG Harness Lab em inglês, sem quebrar o chinês explícito nem o i18n existente.

## O que foi feito

- 211 textos distintos com CJK em `UiText.text/format` (main + standard) foram decodificados e confrontados com `messages.json` + `messages-extra.json` (5743 chaves).
- 142 já estavam no catálogo (inglês completo, nada a fazer).
- 69 estavam ausentes do catálogo e caíam para chinês no modo inglês. Todos os 69 receberam inglês natural via `UiText.choose(zh, en)` inline (sites `text`) e forma aninhada `UiText.format(UiText.choose(zh, en), args)` (sites `format`), padrão com precedente no repo (commit 8788d1f8). 74 ocorrências em 23 arquivos Java + 1 string em `app-integration/client.js` (`draftText`).
- Terminologia alinhada ao catálogo existente (Device permissions, Wireless debugging, Settings → …, tap, plugin, terminal, watchdog…).
- Placeholders preservados byte a byte (checagem automatizada `%s/%d` zh×en); tags e códigos preservados (`[POLICY_BLOCKED]`, `[EXIT=n]`, `[ROOT_UNAVAILABLE]`, `KEEPALIVE_WARN:`, `BRIDGE_PROTOCOL=%s`, `su:`, `uid 0`, `content query`, caminhos `/root/...`, `→`, `·`, `…`, `「」`→`“”`).
- `tools/i18n/ui-source-baseline.json`: apenas o SHA do arquivo EnvironmentMaintenance na declaração existente (o join declarado está intocado — verificado no diff; SHA recalculado após as edições).
- Nenhuma mudança em catálogos, chaves/contratos, logs estruturados, comandos, comentários internos ou dados do usuário.

## Validação nesta worktree (sem aparelho)

- `check-ui-i18n.py`: `newFindings 0`, `stale 0`, 2 nonfindings explícitos intactos.
- `test-ui-i18n.py`: 9/9 OK. `test-ui-language-catalog.py`: 11/11 OK. `test-source-text.py`: 7/7 OK.
- Balanceamento de parênteses/chaves em todos os arquivos tocados: OK (checagem léxica com strings/comentários).
- `test-terminal-home-i18n.py`: 1 falha PREEXISTENTE em d6c80986 puro (strings LAN do LaunchFragment com `%1$s`, frente de rede — não tocada aqui para não interferir).
- Nenhum teste existente referencia as strings alteradas com asserção exata em modo inglês (varredura por primeira-linha: 0 ocorrências; `WebStopTextTest` usa o ramo sem argumentos, coberto pelo catálogo).

## Resíduos classificados (não cobertos neste commit)

1. **Falha preexistente `terminal-home-i18n`** (LaunchFragment LAN `%1$s`, `免密码`…): dono é a frente de rede; entrar aqui criaria conflito. Rota: lead rotear.
2. **Scripts de container** (`app-integration/*.py`, `adb-*.py/sh`, `backup-*.py`, `device-shell-policy.py`, `destructive-policy/*.js` mensagens): chinês sem infra de i18n no runtime guest; traduzir cegamente quebraria o modo chinês. Requer passagem de locale ao guest (mudança arquitetural, fora do escopo).
3. **Upstream web** (`builtin-plugins/dsh-web-mobile`, bundles travados): governança do upstream; `web-messages.json` é gerado. Os 4 `en` vazios foram analisados: 3 são separadores neutros por desenho (`sentenceSeparator`, `cron.part.join`); `sharedPrefix` vazio em inglês é correto (partícula 已 sem prefixo em inglês; ko/ar/la traduzem).
4. **Patches web** (`composer-enter-patch.json` com `aria-description` em chinês): acessibilidade real, mas alterar patch exige lógica de locale no runtime — proposto como follow-up com a frente web.
5. **25 argumentos dinâmicos** `UiText(variável)`: rastreados pelo gate (`dynamicUiTextArgumentsForReview`); sem mudança.
6. **Idiomas além de zh/en**: para os 69, outros locales caem para o inglês (comportamento documentado do `choose`); catálogo existente intocado.
7. **Formatação**: linhas longas resultantes aguardam `format-java.py --write` (GJF 1.22/JDK 17) e suítes Gradle — coordenar com o lead (slot único de build).

## Limites do que se afirma

- Inglês completo no modo inglês para o chrome do app nativo; fallback de terminal/scripts e bundles upstream continuam em chinês onde indicado acima.
- Sem ensaio em aparelho; sem push/release; sem tocar na árvore integrada.
