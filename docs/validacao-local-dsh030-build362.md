# SPIG-Harness 362 — validação local do DSH 0.3.0-rc.5

**Escopo:** candidato Android paralelo `dsh.android.client.sig.debug`, para ensaio. Não substitui o pacote normal. Base Git `45d0400d`, código do APK em `d80ad464`. O registro abaixo descreve a validação local anterior à autorização de pré-release, sem aceite em aparelho.

## Verificação de pré-release

- O APK preservado não foi recompilado para publicar. As mudanças posteriores a `d80ad464` são de documentação, insumos de CI e verificações de fonte. A reserva de espaço em `EnvironmentMaintenance.java` mudou, mas a frase completa e o parágrafo de limpeza permaneceram idênticos. A declaração de tradução foi reconferida e o hash da fonte atualizado, sem ampliar a exceção.
- Passaram `prepare-runtime-descriptor.py --check`, `verify-runtime-descriptor-source.py`, `prepare-runtime-tools.py --check`, `generate-third-party-notices.py --check`, `check-third-party-notices.py`, `generate-builtin-plugins.py --verify`, `generate-credential-paths.py --check`, `prepare-semver-reference.py --check`, `run-host-tests.py --check-manifest`, `check-source-hygiene.py`, `check-ui-i18n.py`, `generate-changelog.py --check`, `check-document-links.py` e `test-mobile-gear-contract.mjs`.
- O Gradle offline passou em 44 testes de sete classes: `OverwriteUpgradeGateTest`, `RuntimeUpgradeStateTest`, `MaintenancePreStopTest`, `WebProofStopTest`, `UpdatePolicyTest`, `UpdateRedirectsTest` e `MaintenanceGateTest`. Não somar com as execuções anteriores, que se sobrepõem.
- `ci-assets.py --pack` validou 13 entradas e `ci-assets.py --archive` restaurou o ZIP em diretório isolado. Os cinco testes de `test-sunset-ci-inputs.py` passaram. Use o [lock do build](../ci/sunset-inputs.lock.json) e não o ZIP histórico do upstream.

## Artefato

- `SPIG-Harness-362-dsh-0.3.0-rc.5-sig-debug.apk` · versão `0.3.0-20261226.0312-dsh0.3.0-rc.5-SunsetDebug` · API mínima 30 · ARM64.
- **584.761.327 bytes** (584,76 MB, 557,67 MiB). O [APK paralelo publicado do build 361](https://github.com/spigknot/SPIG-Harness/releases/tag/v0.2.2-spig.361) tem 468.594.409 bytes: aumento de 116.166.918 bytes, em grande parte pelo novo runtime e pelo Node. O arquivo 361 preservado localmente para comparação de componentes é outro pacote, de 476.469.768 bytes.
- SHA-256: `c39969701978c37474f7782726b69b57cc73b24967ceb2f6c6ca73bcd3763304`. A cópia guardada em `D:\Projetos\SPIG-Harness\entregas-locais` teve o mesmo tamanho e o mesmo SHA-256 do APK verificado.
- O empacotamento incremental deixou 211.433.656 bytes a mais. Uma nova execução apenas da tarefa de empacotamento, pelo Gradle offline, eliminou esse excesso. Os SHA-256 individuais das 2.751 entradas fora de `META-INF` coincidiram antes e depois.

## Verificação do APK final

As seis verificações terminaram com código 0 no mesmo arquivo, identificado pelo SHA-256 acima. Registros na área de evidências: `final-9-*.log` e `verified-9.sha256`.

| Verificação | Resultado |
|---|---|
| `tools/sig/check-debug-apk.py --parallel` | Identidade paralela, assinatura de debug, provedores, versão e conjunto de plugins conferidos. |
| `tools/verify-apk-managed-assets.py` | 1.401 membros verificados, incluindo nome no APK, tamanho e SHA-256 do Node. |
| `tools/verify-dsh-upgrade-apk.py` | 392 manifestos DSH; 61 receitas em 47 cadeias verificadas integralmente; os 18 ELF da sobreposição DSH são AArch64, incluindo `dsoffice` com permissão de execução. |
| `tools/verify-recovery-apk.py` | Recuperação `0.2.2-rc.1`, 23.818 arquivos declarados. Comparação independente com o APK 361: mesmos SHA-256 da base e da recuperação. SHA-256 do runtime de emergência: `c1bd68330a10776f304a92a19d8f82c184c1abf523275a9e28dbb2c2e764e4fe`. |
| `tools/test-web-search-patch-chain.py --apk` | Cadeia Java de produção e reaplicação nos bytes do módulo extraído deste APK. Sem replay do build 191. |
| `tools/prepare-runtime-descriptor.py --check` | Descritor igual ao gerado com os insumos locais. |

## Evidências do host

- Gradle offline: **123 testes JVM/Robolectric em 16 classes, zero falhas, erros ou ignorados**. Os testes com arquivos sintéticos verificaram a substituição do Node apenas após a validação, rejeição de membro com digest incorreto, arquivo truncado e restauração conjunta de Node e DSH ao simular falha na prova de saúde. Não houve instalação real. `preBuild`, desativação de telemetria, compilação e montagem `standardDebug` passaram.

- O DSH principal foi preparado para Linux ARM64 a partir do lock. O arquivo `dsh-runtime.bin` tem SHA-256 `4a905b4fc66f615f9eac7875599769de6aaf022be5ad81a2c49eb24b91c598ec`. O descritor de execução tem ID `4dfc76325941e4c4d4e33ac6d7cee991c6483ff51b7225d649c6ee3a7e5b795c`. Base Ubuntu 10 mantida. Recuperação separada em `0.2.2-rc.1`.
- O Node gerenciado é `24.24.0`, alvo `usr/local/bin/node`, SHA-256 do binário `b8f5804352b9aa4f85b08680b5f0f9d98b3fa1f8962ba6666b81bc9d4e1bc04d`. Foi conferido como arquivo, sem executar o ARM64 no PC. A versão é exigida na prova de saúde. O limite maior de extração só vale para o Node. A reserva da atualização é de 1 GiB e a instalação inicial soma 512 MiB à estimativa descompactada, que já inclui o Office.
- O toolkit local `2.5.0-rc.1` está travado exatamente em `0.3.0-rc.5`. Identidade `df3a79abf3416d26`, árvore Git `f245c6705f18a369798c870c3707b974c27d266d`, SHA-256 do tarball `6aef5f77d1dfe5f9f0b02a31b513c69214a4870ea7b939c008529b6c1359e264`. A árvore está no índice de sua branch local, não em um commit: o hook exige a suíte integral com testes de rede. Não foi contornado. O importador conferiu 494 arquivos, incluindo `undici@7.30.2`, com 21 testes isolados de propriedade, conflitos, substituição e recuperação de falhas. A prova de consistência do toolkit e 123 testes dirigidos passaram em modo estrito, sem ignorados. Não se trata da suíte completa.
- A receita real de instalação permitiu importar os três plugins e os nove componentes do toolkit. A prova negativa detectou helpers ausentes. O teste com Peer, Connection e Device Hub da 0.3 admitiu a identidade com vínculo de login e negou um proprietário sem vínculo, uma identidade encerrada e falha no serviço. A credencial e as requisições foram sintéticas. Não foi feita autenticação HTTP. O Better Harness é opcional e foi importado, não ativado em navegador.
- A prova de inicialização isolada passou em 12 casos, incluindo reabertura do armazenamento JSON em subprocesso, gravação de um turno sintético e reabertura por `sessionData`. A camada WebServer e os eventos de renderização foram simulados. A integração Android passou nos testes de atividade e de ciclo de vida do Cordis.
- As duas provas cruzadas passaram com árvores gerenciadas em processos separados. A referência `0.2.2-rc.5` da repetição final foi reconstruída em E: a partir do commit-base e do APK 361 preservado. Cinco fases de escrita/leitura, verificações de não modificação durante leituras, sessões sem preset, com equipe, compactadas, bifurcadas e com mudança de pasta, `none` e `zstd`; 12 testes adicionais de sessões. [Compatibilidade e limites](runtime-data-compatibility-0.3.0-rc.5.md).
- Os testes de identidade de chamadas passaram com o consumidor gerenciado; o de consentimento global passou nos 77 casos. As provas anteriores do guard cobriram 241 casos e o pipeline de consentimento passou em 17. `apply_patch` está desligado no provedor de arquivos e negado no despacho; execuções com host remoto também são negadas. A prova de skills cobriu descoberta, recusa e autorização única com o serviço de aprovação simulado.
- As 61 receitas ativas foram revisadas e reaplicadas de forma idempotente. Foram verificados o inventário com referência a plugin, a ordem dos locks de configuração, o cache de módulos, sete casos do composer em VM e 47 casos de busca com `fetch` interceptado. O aviso de boas-vindas usou um predecessor sintético, não os bytes históricos. A conferência de idiomas passou com 5.465 mensagens; a de avisos de terceiros conferiu 14 identidades JNI e 751 declarações npm. [Revisão Web](revisao-web-dsh030.md) · [Revisão do host](revisao-host-dsh030.md).

## Antes de usar

**Não há downgrade seguro dos dados.** O leitor antigo recusa explicitamente o evento `workspace-root/change` nos dois formatos. Uma falha de instalação antes do uso é diferente de reverter dados após a 0.3 gravá-los. Mudanças antigas de pasta podem ser ignoradas. Desativações em perfis antigos que apontam para `tool-office`, `tool-executor-ptc` e `tool-working-directory` não se transferem para os novos IDs. Revise os perfis antes de usar; não use dados pessoais no primeiro ensaio.

## Limites e desvios

Os testes JS do PC usaram Node `24.18.0` em Windows x64, abaixo do requisito do DSH de destino. Não houve instalação ou operação em aparelho, execução do Node ARM64, proot/proroot, Office nativo, teste visual da WebView, aceite de toque/IME, contas reais, transporte autenticado completo, transferência de arquivos de ponta a ponta ou teste de atualização de perfil real nesta validação. Nem todas as receitas tiveram teste funcional individual. Rodadas amplas anteriores continham falhas de infraestrutura e de fixtures; os testes dirigidos não comprovam suíte completa verde. As revisões vinculadas separam os achados iniciais dos posteriormente corrigidos. Sem atualização do Desktop, push, merge, tag ou release.

**Desvios de escopo:** em rodadas anteriores executei testes que iniciaram listeners locais em `127.0.0.1` e alterei `tools/host-tests.manifest.json` na worktree de referência `dsh-0.3-base`. Isso contrariou os limites solicitados. Não voltei a operar nessa árvore para desfazer a alteração. Nenhum desses testes integra o aceite offline final. As novas provas de rede foram simuladas em memória; os testes de host com servidores foram excluídos da repetição dirigida. Os logs e insumos de evidência estão preservados em `E:\SPIG-Harness\dsh030-exec`.
