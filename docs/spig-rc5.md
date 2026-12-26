# SPIG Harness — candidato Android com DSH rc.5

Base: `40303af6`. A marca do aplicativo na UI é **SPIG Harness** e o motor iniciado pelo usuário é **DSH**. O nome do repositório e o rótulo do launcher permanecem `SPIG-Harness`. IDs de arquivos, diretórios públicos, formatos de backup, nomes de protocolos e atribuição de terceiros não são marcas de interface.

## Candidato local 362 — linha 0.3

A branch `feat/dsh-0.3` usa `dsh.android.client.sig.debug`, DSH `0.3.0-rc.5`, Node gerenciado `24.24.0` e toolkit `2.5.0-rc.1` (identidade `df3a79abf3416d26`). Ubuntu continua na base 10 e a recuperação independente em `0.2.2-rc.1`. Esta identificação local não promove o APK nem autoriza uso em dados pessoais. Veja [relatório do build 362](validacao-local-dsh030-build362.md), [compatibilidade de dados](runtime-data-compatibility-0.3.0-rc.5.md), [revisão Web](revisao-web-dsh030.md) e [revisão do host](revisao-host-dsh030.md). As seções seguintes descrevem a linha anterior.

## Decisões e critérios de aceite

1. Manter a interface nativa, abas, permissões, shell e regras de rede do fork. Reconciliar os insumos da bancada com o código do fork em vez de substituir a árvore inteira. Preservar a recuperação independente e a verificação de integridade de todos os insumos.
2. O motor principal deve corresponder ao requisito exato do toolkit. Não aprovar exceções de versão. Não abrir dados pessoais no candidato. O retorno à rc.1 não é seguro para sessões rc.5 que contêm `team/mode`.
3. Separar o núcleo obrigatório (integração Android, base e Web) do único opcional pré-instalado (toolkit). Não montar dois adaptadores Mobile, reativar escolhas desativadas ou apagar plugins e configurações do usuário. A retirada dos opcionais também retira suas ferramentas específicas; o toolkit não as substitui integralmente. Exceção obrigatória: a instrução de uso do `adb-shell` fica em `dsh-app-integration`, porque sem ela o agente não encontra os canais nativos (Root, Shizuku ou ADB). O build falha em `verifyDeviceShellGuide` se ela deixar de ser embarcada. O modo oficial puro não carrega essa integração e, portanto, não recebe a instrução.
4. Usar identidade debug paralela, sem canal de atualização. Conferir manifesto, assinatura, payload e instalação limpa com dados sintéticos. Testar inicialização, reabertura, seleção de modelo, Mobile e transferência de arquivos no Android antes de considerar uso pessoal. Não executar fixtures de rede no host. A exportação sem senha não é autorizada como meio de migração de credenciais.

## Builds publicados

- **361** (25/12/2026): verificação e atualização de plugins na tela de Plugins com linha do tempo de tarefas, tradução dos textos de progresso/resultado, correção do vínculo do `spig-dsh-toolkit` e permissão de microfone em abas HTTPS remotas confiáveis.

- **360** (24/12/2026): telemetria de sessões desativada no DSH local, inclusive no feedback. Não altera o comportamento de servidores remotos nem dos provedores de IA.

- **359** (24/12/2026): instrução do `adb-shell` embarcada, idioma automático do teclado e remoção das referências que apresentavam o fork como DSHA. Mesmo motor e mesma base do 358; hash e APK em [Releases](https://github.com/spigknot/SPIG-Harness/releases).
- **358**: primeira pré-release. Os registros abaixo são dele.

## Candidato verificado em 18/12/2026

- Standard debug, Android 11+ ARM64, `dsh.android.client.sig.debug`, build 358. Compilação offline com `:app:assembleStandardDebug -Pdsha.debugPackage=true`. Assinatura de depuração, não de distribuição. O launcher tem o mesmo rótulo da variante `.sig`; diferencie pelo pacote. Não instale sobre um `.sig.debug` existente com dados importantes.
- APK local `entregas-locais/SPIG-Harness-358-rc5-paralelo.apk`, 468.548.179 bytes, SHA-256 `43a080c55e2428fe5f436b5c032f87a1354e09c75057015046cfc245cc8b1086`. O hash identifica esta compilação, não todas as futuras assinaturas debug.
- DSH `0.2.2-rc.5`: SHA-256 do runtime `3e3f79123e04a0919fba9a7eb139d3b893cb48825c3b5761f27d0c9ba2e3669e`. Base Ubuntu 10 mantida. A recuperação separada permanece em `0.2.2-rc.1`, com seu próprio dicionário: o helper já está no módulo original e não pode ser empilhado com o da rc.5. O descritor principal só declara leitura e escrita de `dsh-0.2.2-rc.5`. A compatibilidade de leitura de dados rc.1 no Android permanece **desconhecida**.
- `spig-dsh-toolkit@2.4.0-rc.1`, fonte `f6084cbaeebf0d3490b2a16e9768194a0152bf8c`, identidade `92100487962c830d`. `tools/sig/import-toolkit.py` compara os 354 arquivos originais e os 119 arquivos do `undici@7.30.2` privado com os tarballs fixados. Não alterar o código do toolkit nem substituir `undici@8` do DSH. Os peers do DSH são compartilhados. O núcleo mantém `@deepseek-ai/dsh-base`, `@deepseek-ai/dsh-web-app` e `dsh-app-integration@1.2.3`.
- O registrador desassocia as referências gerenciadas dos dez nomes retirados, sem excluir os diretórios antigos. Se detectar um `dsh-web-mobile` externo selecionado, conserva a instalação do usuário e mantém o toolkit desativado para não montar dois Mobile. A ativação normal foi testada em perfil sintético novo, não em atualização pessoal.

## Evidências e limites

`tools/sig/check-debug-apk.py APK BUILD_TOOLS --parallel` verificou assinatura, pacote, provedores, rótulo e conteúdo gerenciado. `tools/verify-dsh-upgrade-apk.py APK` conferiu os 344 manifestos oficiais da plataforma, arquivos de recursos e ferramentas Ubuntu contra a árvore `npm ci --ignore-scripts` preparada por `tools/prepare-test-runtime.py --platform linux-arm64 --offline --cache CACHE`. A verificação rejeita o pacote opcional exclusivo do macOS no Android. `tools/verify-recovery-apk.py APK` validou o descritor e os arquivos de recuperação. O arquivo principal contém 17 ELF AArch64. A validação também conferiu 659 provas de pacotes e 61 receitas ativas em 47 grupos. As receitas específicas de diretório inicial e projetos do fork foram preservadas.

Na rodada final do Gradle, 70 testes dirigidos em 12 classes passaram, sem falhas ou saltos. Incluem navegação, menu `+`, instalação simulada da cadeia de patches, reaplicação idempotente, contratos de recuperação, seleção de plugins e leitura de flags históricas. Em Python, passaram os 14 testes de perfil e 38 de descoberta; dois testes adicionais de links POSIX foram pulados no Windows. O teste Node da receita de instalação passou tanto para os dois pacotes presentes quanto para a ausência deliberada de auxiliares obrigatórios.

A importação de oito componentes no Node do PC e as provas de identidade não executam a ativação dentro do Android. Os catálogos de dez idiomas da interface nativa e 4.275 mensagens Web passaram nos verificadores estruturais; há textos novos com fallback em inglês e traduções a revisar. As verificações não cobrem todas as combinações de idiomas, fonte e tamanho de tela. Nenhuma instalação, conta, credencial, sessão pessoal ou serviço de rede do aparelho foi usado.

**Aceite no aparelho ainda pendente:** em perfil descartável, conferir `Iniciar DSH`, `+ → Sobre o SPIG Harness`, links e rolagem com fonte ampliada. Concluir a instalação limpa, abrir, fechar e reabrir uma sessão sintética. Verificar o painel do toolkit, alternar componentes, confirmar um único Mobile, testar seleção de modelo e transferir um arquivo não sensível nos dois sentidos. Confirmar persistência após reinício e modo oficial. Não usar a recuperação rc.1 para reabrir sessões rc.5.
