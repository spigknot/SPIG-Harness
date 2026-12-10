# Parecer — revisão externa, seção H6 (proxy OPEN × aguardando backend)

- Data: 2026-12-09 (UTC-3) · Branch: `sig/servico` (worktree `.agents/worktrees/servico`)
- Escopo: só análise + teste segregado (`HarnessServiceLanWaitingTest`, 5 testes),
  sem aparelho, sem instalação, sem publicação e **sem alteração de produção**.
- Método: fluxo REAL `HarnessService`/keepalive (`ensureLanListening` via reflexão —
  mesmo método do tick, todas as guardas executadas; sem `LanProxyService.start()`
  direto no teste), serviço real + controller dublado, listener real em loopback
  (shadow de bind, sem expor LAN), HTTP real de ponta a ponta.

## Veredito H6 (confirmado por teste)

1. **Entre o start gen1 e o auth, o proxy NÃO abre listener — por desenho, não por
   falha.** `ensureLanListening` exige `hasDshAuth(generation)`; sem cookie da gen
   não há bind (`isBound()==false`, `port(gen)==0`). Teste trava: ausência de
   listener ≠ backend falho.
2. **O sinal "aguardando backend" existe e funciona nessa janela, na camada de
   apresentação:** `LanAccessPresentation.capture(gen>0, authenticated=false, ...)`
   ⇒ `WAITING_AUTH` ("LAN access is enabled. Waiting for this DSH run to be ready
   and authenticated."). Teste trava via valores REAIS (gen do lifecycle,
   `hasDshAuth` real, porta real 0).
3. **Backend falho é distinguível, no fio, de espera:** com listener aberto (pós-auth
   pelo mesmo fluxo real) e backend morto, request com sessão válida recebe
   `HTTP/1.1 502` + `X-Dsha-Lan-Reason: backend-unreachable`. Nunca 503-waiting
   nesse caminho; nunca confundido com link expirado (a mensagem manda checar o
   DSH + log de startup).
4. **503 `backend-auth-not-ready` ("aguardando", sem alegar link expirado) só ocorre
   em handover de credencial no meio do request** (`snapshotDshAuth` nulo com run
   ativo: cookie trocado/invalidado entre snapshot e forward). É fail-open
   intencional para "espera", mas inerentemente de corrida — sem teste
   determinístico possível sem injetar condição; coberto por análise de código
   (linhas 585-587 e 645-648 de `LanProxyService`), não por execução.
5. **Pares política protegida / Stop:** proteção ativa (run em voo) NÃO bloqueia o
   bind (LAN independe do preparo do Web); user-stop bloqueia (`isUserStopped` no
   `ensureLanListening`, sem listener mesmo com cookie válido). Após o stop com
   cookie limpo (como o `stopWeb` faz), a apresentação volta a `WAITING_AUTH` —
   sem listener, sem alegar falha (comportamento atual travado em teste; se o
   revisor esperava outro estado pós-stop, isso é follow-up de produto, não bug).
6. **Handover (listener obsoleto durante start da gen nova):** run gen0 aberta +
   gen1 admitida sem cookie ⇒ o fluxo real não rebinda nem derruba (early return
   por `hasDshAuth(1)==false`); request com sessão gen0 válida vai ao backend
   antigo (morto ⇒ 502 `backend-unreachable`); apresentação da gen1 = WAITING_AUTH.
   Ou seja: no fio, "falha do backend antigo"; na UI, "aguardando backend novo".
   Divergência documentada como comportamento atual (não alegada como falha).

## Evidência (host, sem aparelho)

- `HarnessServiceLanWaitingTest` (5 testes, todos GREEN):
  `openProxySignalsWaitingBetweenStartAndAuth`, `realFlowBindsListenerOnceAuthenticated`,
  `deadBackendReportsUnreachableNotWaiting`, `protectionDoesNotBlockLanButStopDoes`,
  `staleListenerDuringNewStartReportsOldBackendFailure`.
- Suite completa: 11+2+18+5+5+14+18 = 73/73 GREEN (+32 puros javac/JUnit).
- Portas: i18n newFindings=0, hygiene PASS, diff-check PASS, formato 1723/1723
  (batches exigem JDK17; líder valida). Nenhum arquivo de produção tocado
  (só teste + manifesto de formato).

## Notas de método (para o revisor)

- `ensureLanListening` é privado e só roda no tick de 15s; o teste o invoca por
  reflexão (precedente no repo: `refreshLocks` via reflection), executando o
  método REAL com todas as guardas — sem bypass e sem `start()` direto.
- `LanPortPolicy.bind` com shadow para loopback efêmero (padrão do
  `LanListenerFailureTest`): sem expor LAN, sem porta fixa.
- Round-trip HTTP real com sessão real (303 + cookie `dsh_lan`, depois request
  com cookie): 502 + reason header verificados bytes a bytes.
- Achado lateral de teste (sem impacto em produção): o nome do cookie de sessão
  é `dsha_lan` (`LanAuth.COOKIE_NAME`), não `dsh_lan` — o primeiro rascunho do
  teste parseou o nome errado e falhou; corrigido no teste final.
