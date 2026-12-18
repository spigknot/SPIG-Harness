# SPIG-Harness — integração Android

Decisão: manter o ambiente offline Ubuntu/Node e a verificação de integridade do DSHA; substituir a experiência de entrada, não o agente oficial. O checkout do SIG Harness e o app Controle permanecem independentes. A linha SPIG-Harness deve ter pacote Android próprio: o pacote de desenvolvimento é `dsh.android.client.sig`, sem canal de atualização de APK; não instalar sobre um aplicativo de outra assinatura. Não há migração automática de preferências, cookies ou chaves entre apps.

## Contratos de produto

- **Cliente antes do servidor.** Instalar, abrir, cadastrar um endereço e anexar um arquivo sem descompactar Ubuntu, pedir acesso amplo ao armazenamento ou iniciar DSH. A entrada local continua passando pelo onboarding, verificação, manutenção e recuperação upstream.
- **Separação de confiança.** Uma página remota não recebe a ponte Android da página local. Trocar de aba não deve trocar de servidor, conta ou destino dos arquivos. Escolher um arquivo autoriza somente aquele envio; salvar um resultado usa o armazenamento do Android.
- **Projetos não são dados do runtime.** O padrão local é a pasta `Projetos` na raiz do armazenamento interno compartilhado. Usar a pasta existente *no lugar*. Não clonar, renomear, formatar nem substituir projetos em caso de erro. A permissão Android é por pacote e precisa de uma nova concessão no fork. Sem a concessão, explicar como resolver. Sem efeito sobre o diretório de trabalho de um PC remoto.
- **3080 previsível.** A interface nativa pode usar as credenciais locais internamente. A LAN é opcional e autenticada. Porta em uso deve resultar em diagnóstico: nunca encerrar outro app, apontar o usuário para um desconhecido ou selecionar uma porta silenciosamente. HTTP não oferece sigilo: em rede não confiável usar um túnel criptografado.
- **Servidor sob controle do usuário.** Inicialização no boot e recuperação de queda são opções independentes. Parar é intenção explícita; não restaurar o processo em seguida. Não contornar o primeiro desbloqueio, nem manutenção, nem as restrições de serviços de cada versão do Android.
- **DSH oficial primeiro.** Manter plugins/adaptações DSHA opcionais sem destruir escolhas do usuário nem interferir no ambiente independente de recuperação.

## Como experimentar sem mexer no Controle

- **Somente o DSH do PC:** na central de abas, adicione a URL do servidor no PC (por exemplo, `http://IP-DO-PC:3080/`). `127.0.0.1` no telefone é o próprio telefone. Se o DSH do PC só escuta no loopback, trocar o endereço no celular não basta: use um túnel privado autenticado até o PC. Não exponha uma instância sem autenticação à internet nem abra uma porta no roteador para este teste. Não é preciso concluir a instalação do ambiente local para esse uso. Fora de uma rede confiável, use HTTPS ou um túnel privado criptografado.
- **DSH no telefone:** use a entrada **Local**, conclua a preparação do runtime e conceda ao novo pacote o acesso aos arquivos quando quiser usar `Projetos`. A concessão feita para o app antigo não vale para o SPIG-Harness. Confirme o caminho criando um arquivo de ensaio dentro de uma conversa nova e abrindo o mesmo arquivo no gerenciador Android. Não importe, copie nem apague a pasta para fazer o teste.
- **Porta ocupada:** dois servidores não podem usar `127.0.0.1:3080` simultaneamente. Com o Controle mantendo o servidor atual ativo, teste apenas o acesso remoto ou use outro aparelho para testar o servidor local. Não é necessário desativar nada no telefone de uso diário.
- **Dados:** o backup automático de dados privados do app **não é** backup da árvore compartilhada `Projetos`. Mantenha seu método atual de backup dos projetos. Não desinstale o app existente para instalar o SPIG-Harness.

Estas são instruções de aceite do fork, não um registro de que o teste já passou em um aparelho. Não use um APK parcial da integração para substituir seu fluxo atual.

## Aceitação em aparelho de teste

1. Instalação limpa: abrir somente uma URL remota antes de instalar o ambiente local. Trocar de aba, testar login, enviar arquivo escolhido e baixar resultado; verificar nome e conteúdo nos dois sentidos.
2. Com arquivos de ensaio em `Projetos`, negar acesso e tentar iniciar localmente. Conceder acesso, iniciar e abrir um projeto existente; criar um arquivo pelo DSH e conferir no gerenciador Android. Reabrir, reiniciar e revogar a permissão. Em nenhuma fase o app pode escolher silenciosamente outro diretório, destruir arquivos ou reimportar uma cópia antiga.
3. Validar no aparelho o acesso local na 3080; com LAN desligada, outro aparelho não deve alcançar o servidor. Com LAN ligada, cliente novo precisa autenticar e cookie válido continua funcionando. Testar conflito de porta em aparelho de ensaio, sem parar instalações existentes.
4. Separar recuperação de queda de um comando **Parar**; testar limite de tentativas, boot opt-in após desbloqueio e notificações. Não testar no telefone de produção com o Controle ativo na mesma porta.
5. Comparar perfil limpo e móvel antes/depois de mudança e reinício. Não confundir teste de host/compilação com homologação em ROM real.
