# SIG-DSHA — navegação persistente

A mesma barra de 48 dp + divisor acompanha as páginas principais. Referência: HarnessTabs do SIG Harness. As abas rolam horizontalmente, mas ↻ e ⋮ (Add tab / Settings) ficam fixos. A troca de página não anima a barra. Settings mantém o shell nativo, as quatro ações, a pilha interna e os atalhos; oculta apenas o CTA de entrada quando o serviço está pronto.

## Donos de estado

- A central é a única proprietária das WebViews remotas, uma por origem normalizada. Mantém a chave de preferências existente. Trocar a seleção não descarrega uma página. Nenhuma ponte local é instalada em páginas remotas. O seletor e o download continuam vinculados à origem visível.
- O navegador local continua com BrowserPageKeeper, identidade de geração e autenticação próprias. Trazemos a Activity à frente sem limpar a pilha. Não usamos uma WebView remota para acessar o loopback. Settings e a central não adquirem posse da sessão local.
- Main continua responsável por onboarding, manutenção, recuperação e proteção do serviço. A central não inicia o runtime; a verificação de uma sessão prévia só ocorre na aba Local após o onboarding. Start é uma intenção explícita; selecionar a aba local não inicia um serviço parado. Um serviço iniciado no boot é aproveitado. Somente ↻ confirmado pode pedir reinício. Ações entre Activities exportadas não são comandos aceitos de extras arbitrários.
- O painel local usa as etapas reais. No pronto, saída e entrada usam 1 s cada, só no conteúdo. Antes de abrir, verificar foreground, geração, identidade e ausência de Stop. Sair para outra aba durante a partida não interrompe o trabalho e não rouba o foco na conclusão.

## R54 — retorno à aba e progresso

- Na abertura ou ao retornar à aba Local, verificar se há sessão pronta ou partida em andamento. Encaminhar apenas SELECT à Main, sem START nem RESTART. A Main continua verificando manutenção e recuperação e abre a identidade autenticada atual. Se a verificação terminar depois de sair ou trocar de aba, ignorar o resultado. A interface nunca pede Stop ao ir para segundo plano ou sair dos Recentes.
- Quando Voltar realmente envia a Main ao fundo, o Android pode trazer a tarefa de volta sem recriar a central. Guardar apenas SELECT para esse retorno, nunca uma autorização antiga de partida. Uma navegação explícita nova tem prioridade. Sair de Settings para uma aba não é uma saída do app.
- O resumo da partida cresce conforme as etapas, sem viewport interno fixo. Em telas curtas ou com fonte ampliada, a página inteira pode acompanhar a etapa mais recente, sem indicadores de rolagem. O log detalhado de Settings mantém o comportamento próprio.
- ⋮ → Settings leva consigo a aba de origem na navegação interna de uso único. Voltar na raiz de qualquer uma das quatro seções devolve a página remota retida ou seleciona Local sem iniciar o serviço. Nunca usar um endereço arbitrário de extras. Respeitar os níveis internos de detalhes e manter entradas externas independentes.

## Ciclo de vida e limites

A central trata rotação sem recriar as WebViews. Na Main, durante uma recriação no mesmo processo, uma solicitação ainda não enviada mantém a ação original. Depois do envio, restauramos somente o acompanhamento e a geração anterior. Uma restauração em outro processo não autoriza reinício. Uma falha na verificação ou manutenção obrigatória também invalida a autorização: após o reparo é necessário novo toque.

O reinício confirmado usa o mesmo caminho protegido do botão Restart nativo: `FirstRunWebStart.enqueueVisible` → `WebStartProtection.beginStart` → `StartupPipeline`. Ele cria nova geração e verifica a saída do processo anterior antes de substituir a sessão. Não há segunda chamada de Stop nem alteração no watchdog. A entrega ao navegador leva geração e identificação da instância; o fade de entrada acompanha a troca do host obsoleto. Sem histórico recuperável, o painel mostra `Service ready!` sem inventar tempos.

A barra é parte da janela normal da central, da Main, do navegador e do terminal. A miniatura PiP oculta a barra; o fluxo obrigatório de instalação/manutenção e os diálogos do sistema continuam separados. O menu Settings abre a seção de partida; Plugins e Terminal mantêm o encaminhamento para recuperação quando o ambiente está indisponível.

## Aceite

Testar entrada fria, Start com e sem serviço, cancelamento e confirmação de reinício, mudança de aba durante progresso e fade, edição/remoção, F5, formulários e rolagem preservados, navegação das quatro seções e retorno do terminal. Testar ainda mudança de orientação, tema e teclado. Onboarding, manutenção e recuperação obrigatórios não podem ser burlados pela barra. O sistema pode descartar páginas ao matar o processo; não persistimos DOM, cookies ou tokens em estado extra de abas.
