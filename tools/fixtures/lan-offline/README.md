# Contratos LAN sem Android ou rede

`prepare.py` só emite código Java em diretório vazio fora da árvore. Copia os corpos atuais de `HarnessService.ensureLanListening` e de doze métodos de `LanProxyService` pela assinatura, sem editar as classes de produção. Assinatura ou delimitador divergente exige revisão. Os modelos `.java.in` não entram em `app/src/test` nem no APK.

O controlador fornece valores sintéticos. A solicitação de início é registrada, nunca despachada. Na parte de falha, o loop roda de forma síncrona: aquisição negada, falha ao configurar o recurso ou exceção na primeira observação. `ServerSocket`, `Thread`, rede, registro de diagnóstico e despacho são substitutos locais: criar uma thread ou entrar no ciclo de espera falha o teste. A troca de dono é simulada antes da limpeza; não testa concorrência real.

## Condições de execução

- Conferir a guarda `tools/check-lan-test-isolation.py` e preparar os fontes usando Python 3.9+ e o diretório temporário vazio. Compilar com Java 17, `-proc:none`, sourcepath restrito ao diretório temporário e lista explícita: os quatro gerados, `LanAccessPresentation`, `LanAddressPolicy`, `LanNetworkState`, `LanAuth`, `LanLoginThrottle`, `LanRequestOrigin`, `Query`, `LanPassword`, `LanDevicePairing`, `LanCookieHeader`, `LanTokenState`, dependências puras, JUnit 4 e Hamcrest. Nunca incluir o pacote Android completo, o `HttpProtocol` original, os serviços reais ou as suítes em quarentena.
- Antes de executar, conferir o JAR: as duas fixtures, o parser gerado e suas classes aninhadas não podem referenciar `java/net/` (exceto `SocketTimeoutException`), `java/nio/channels/`, `java/lang/Thread`, Android nem os serviços reais. A validação de texto do gerador é auxiliar, não uma barreira de segurança.
- **Não executar JUnit no host.** Rodar `offline.LanLifecycleTest` e `com.deepseekharness.app.LanHttpMemoryTest` apenas em VM descartável, sem NIC, loopback inativo, sem encaminhamento, com `strace -f` negando `bind`, `listen` e `connect` via `EPERM` em toda a JVM. Aceitar apenas saída zero, oito e dez testes aprovados respectivamente e zero tentativas de rede e listeners. Repetir em VM nova com o mesmo JAR.
- Manter `HarnessServiceLanWaitingTest`, `LanListenerFailureTest` e o teste de proxy em quarentena. Os substitutos não atestam login real, bind efetivo, Android, inicialização de processos nem boot real.

## Fluxo HTTP em memória

A segunda fixture extrai `LanConnection`, `Exchange`, política, verificações de geração e reescrita de cabeçalhos. `HttpProtocol` muda somente o import do tipo de socket. O substituto usa fluxos de bytes e endereços fictícios. O túnel WebSocket é substituído por uma falha explícita; não se testam túnel, keep-alive, filas reais ou concorrência. A fila de fluxo recusa o trabalho de propósito. O teste verifica a resposta ao cliente, os bytes para o backend e a variação exata dos contadores de recusa; o log Android é substituído por um coletor do código, motivo e ramo. As permissões por nome são pré-configuradas, não inferidas de DNS.
