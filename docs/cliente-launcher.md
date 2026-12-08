# Launcher central — cliente (remoto) — design

> Área: `sig/cliente`. Doc pequeno, design-first. Baseline: `cf2a6a9`.
> Contrato com `sig/servico`: launcher remoto **nunca** inicia DSH; boot consulta só
> flags locais + gate existente (`welcomed/environment/stop`), sem checar o launcher.

## Problema

Usar um DSH remoto (outro aparelho/rede via `web-proxy :3080`) hoje exige abrir o
fluxo local primeiro. Queremos uma porta de entrada central com:

- opção **Local** que encaminha ao gate upstream existente (sem duplicar lógica);
- abas remotas **nomeadas, persistidas e alternáveis** sem iniciar/descompactar o DSH local.

## Ideias importadas do SIG-Harness (somente leitura, sem copiar código)

| Ideia (`D:/Projetos/SIG-Harness/app/src/com/sig/harness/…`) | Adoção |
|---|---|
| `HarnessTabs`: aba Local fixa + remotas, criação preguiçosa, persistência JSON em SharedPreferences, `parseAddress` (http/https, sem userinfo, porta explícita) | Sim — mesma forma, reescrita em `util/` puro |
| `RemoteWebPage`: **sem bridges nativas**, `MixedContent NEVER_ALLOW`, guarda de navegação mesma-origem (esquema+host+porta), resto abre no navegador externo | Sim — regra dura |
| `WebScreen.load`: expira `dsh-auth-*` antigos **só em `http://127.0.0.1/`** antes de carregar o local (evita HTTP 431) | Não replicar no launcher: cookies do local pertencem ao fluxo local (`PreviewAuth`/`WebPreviewActivity`); launcher remoto **não toca em cookies** |
| `WebFilePicker`: seletor Android (`ACTION_OPEN_DOCUMENT`, fotos via picker em imagens) devolvendo `content://` direto à WebView | Sim — pass-through, sem cópia FileProvider (Harness prova que funciona) |
| `WebDownloader`: download com o **cookie da própria origem** copiado para o request | Sim — só cookie da mesma origem do download; **nunca** entre origens |
| `DownloadsSink`/`SigDownloadBridge` (MediaStore + bridge JS de blob) | Não — launcher usa SAF (`ACTION_CREATE_DOCUMENT`) via `WebDownloadModel`-like próprio; blob:/data: remotos vão ao navegador externo (limitação declarada) |

## Decisões

1. **Nova `ui/ClienteLauncherActivity` separada** (não troca o entry atual, não edita
   `MainActivity`). Manifest: só adiciona o bloco `<activity>`. Nada de receiver/service novo.
2. **Local = Intent explícito ao `MainActivity` no tap do usuário.** Todo start/stop/
   manutenção continua no gate upstream (`MainEntryGate`, `ExtractActivity`,
   `FirstRunWebStart`). Launcher não importa `HarnessService`, start de
   `HarnessController`, `InstallPipeline`. **P0 lead**: a central NUNCA abre o Main
   sozinha — sem gate de `welcomed` na entrada (`util/RemoteClientEntry` puro +
   teste: CREATE/REMOTE_SELECT → central, LOCAL_TAP → Main; instalação limpa abre
   remoto sem instalar nada; onboarding continua dono do toque no Local). Trocar de
   aba nunca encaminha; valor padrão (local) só mostra a página local.
   Precisão exigida pelo líder (`DshaApp.PluginLifecycle`, `DshaApp.java:273-319`):
   **toda** Activity resumed agenda `pluginManagementEngine().onForeground()` no idle
   — a launcher tem o mesmo efeito global que qualquer tela existente (Main, Settings…).
   A promessa é só: nenhum caminho de start/extract/stop no fluxo remoto.
   Auditoria: `grep` prova ausência (ver § Verificação).
3. **Remotas preguiçosas**: WebView criada só ao selecionar a aba; trocar de aba nunca
   chama start. Nenhum `HarnessController.get()` no caminho remoto.
   **P0 lead (RemotePage)**: `setAllowContentAccess(false)` em paridade com o SIG
   (item escolhido volta pelo picker com grant; sem content:// geral);
   picker/download/commit de resultado só na aba atual e com a origem ainda corrente
   (`isCurrentPage` + `sameOrigin` na abertura e no commit; troca de aba cancela
   picker/download pendente — background não conclui nada); override String do
   `shouldOverrideUrlLoading` com a mesma política; `externalContentUri` rejeita
   `file://`, autoridade vazia e o próprio provider do app.
4. **Sem bridges em URL remota**: nada de `addJavascriptInterface`, `WebMessageListener`
   (`DshaTheme`/`DshaLanguage`), scripts de compatibilidade, injeção de cookie de auth.
   `setAllowFileAccess(false)`; `setAllowContentAccess(false)` em paridade com o SIG
   (o item escolhido volta pelo picker com grant; sem content:// geral);
   third-party cookies **off**.
5. **Credenciais não cruzam hosts** (`util/RemoteOriginPolicy`, puro + testes):
   `normalizeAddress` (http/https, host, sem userinfo, porta explícita 1–65535);
   `sameOrigin` (esquema+host+porta efetiva); navegação fora da origem → navegador
   externo; download http(s) mesma-origem com cookie só do host daquele hop; qualquer
   manutenção de `dsh-auth-*` escopada a `http://127.0.0.1/` (fluxo local; launcher
   não executa). **Correção de escopo (P0 lead)**: cookies são por **host**, não por
   porta — a plataforma compartilha cookies entre portas do mesmo host; mesma origem
   do launcher é o critério estrito e este doc não promete isolamento por porta.
   `externalContentUri` rejeita `file://`, `userId@` e todos os providers do app
   (`.updates`/`.documents`/`.shizuku` + `PackageManager`); mesma barreira na URI
   de salvar.
6. **Persistência** (`util/RemoteClientTabs`, puro + testes): lista + seleção em texto
   simples com escape (sem `org.json` — stub Android quebra teste JVM puro);
   camada Android fina (SharedPreferences) fora do teste.
   **PT-BR em camada do fork** (`util/RemoteClientText`, puro + testes): o catálogo
   oficial é imutável (pin de bytes + `prepareUiLanguages` rejeita duplicata);
   `messages.json`/`pt.json` voltaram ao baseline. Telas remotas usam só o overlay
   (pt → mapa do fork; demais idiomas → `UiText.choose` oficial, que cai no en).
   Falha de blob vira template único formatado com a msg (sem concatenação —
   `check-ui-i18n` newFindings 0).
7. **Upload remoto**: `WebUploadChooser.intent()` existente (estático, sem edição) +
   `onShowFileChooser` devolvendo `content://` externo (`externalContentUri`: nunca
   `file://`, nunca autoridade com `userId@`, nunca provider deste app).
   Bloqueio total de providers próprios: `.updates`/`.documents`/`.shizuku` (com
   flavor) + `PackageManager.resolveContentProvider` para o pacote (fail-closed,
   cobre futuros providers); mesma barreira na URI de salvar (SAF normal inalterado).
   Só a aba atual abre o seletor; o commit do resultado exige aba atual + origem
   corrente, e a troca de aba cancela o pendente.
   Diferença consciente do local: sem cópia FileProvider.
   Independente do plugin móvel/JS da página: se o perfil oficial desabilitar o plugin,
   anexo continua na UI oficial Android.
8. **Download remoto** (`ui/RemoteClientDownloads`, novo): `HttpURLConnection`
   mesma-origem (redirects manuais, máx 3, revalidados por `sameOrigin` a cada hop,
   cookie relido por hop via `CookieManager.getCookie(url-do-hop)` — nunca de outra
   origem; `dsh-auth-*` de 127.0.0.1 jamais copiado), limite
   `WebTransferPolicy` (5 GB, nome/MIME sanitizados), staging em cache + SAF
   (`ACTION_CREATE_DOCUMENT`) escolhido pelo usuário. **Blob de artefatos** (comum no
   DSH; blob: é renderer-local e morreria no navegador externo): canal MessagePort
   one-shot por download, mesmo protocolo do `WebBlobDownload` local (asset
   `blob.js` só-leitura, target=origem da aba, checks mesma-origem/top-frame; sem
   `addJavascriptInterface`, sem listener persistente). Falha de blob = erro explícito
   com alternativa, nunca silêncio.
   **Suporte local conferido**:
   `WebDownloadModel.download()` rejeita origem não-loopback por
   `WebPreviewPolicy.sameService` (linha 127) — por desenho, não reutilizável para
   remoto; por isso o caminho próprio. Download local segue existindo via fluxo local.
   **Cleartext conferido**: `network_security_config.xml` já permite
   `cleartextTrafficPermitted=true` em base-config (global pré-existente) — http em
   LAN/Tailscale funciona sem mudança.
9. **Sem Gradle nesta sessão** (líder faz build): TDD red-green executado via
   `javac`/`java` + `junit-4.13.2` do cache para `util/` puro (com `UiMessages`
   gerado em `E:` no sourcepath); UI verificada por compilação contra `android.jar`
   + inspeção; `format-java.py --write` com o JDK 17 indicado; gate completo fica
   com o líder.

## Verificação (antes do commit)

- `javac` + `JUnitCore` verdes para `RemoteClientTextTest`, `RemoteOriginPolicyTest`,
  `RemoteClientTabsTest`, `RemoteClientEntryTest`
  (30 testes; logs em `E:/SIG-DSHA/integracao-01/cliente/logs/`).
- `grep addJavascriptInterface|WebMessageListener|HarnessService|prepareVisibleStart|startProtectedWeb`
  em `ui/ClienteLauncher*` e `ui/RemoteClient*` → só comentários.
- `grep MainActivity` em `ui/ClienteLauncherActivity.java` → 1 uso (botão Local).
  `grep ConfigStore|HarnessController|BrowserTasks` na central → vazio.
- `tools/check-ui-i18n.py` → newFindings 0; `tools/check-source-hygiene.py` → PASS;
  `tools/prepare-ui-languages.py` → 5743 entradas × 10 idiomas (saída em `E:`).
  `tools/i18n/messages.json` + `translations/pt.json` no baseline (pin intacto);
  `tools/java-format-files.json` com os 10 arquivos novos.
- `git diff --stat`: arquivos novos + bloco manifest LAUNCHER + manifesto + este doc.

## Riscos / não-escopo

- `CookieManager` é global por app e escopado por **host** (não por porta): portas do
  mesmo host compartilham cookies — o launcher só se abstém de copiar entre hosts.
  Cookie de auth remota (se o DSH remoto exigir `?token=`) viaja na URL digitada —
  mesma prática do Harness; não armazenamos token separado.
- blob:/data: da mesma origem baixam in-página (MessagePort one-shot); fora da origem
  ou com esquema especial, a navegação é bloqueada/externalizada — nunca silêncio.
- PT-BR: strings novas em `messages.json` (m9503–m9526) + `translations/pt.json`
  (novas + existentes sem pt usadas pelas telas); sem JDK 17 nesta sessão, formato
  manual no estilo gJF + `tools/java-format-files.json` atualizado (gate verifica).
- Sem alteração de entry default além do LAUNCHER da central, release, push ou aparelho.
