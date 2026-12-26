# Compatibilidade de dados: DSH 0.2.2-rc.5 → 0.3.0-rc.5

Declaração: a 0.3.0-rc.5 **lê** dados gravados pela 0.2.2-rc.5. Nenhuma outra origem foi declarada e **não há volta segura** de versão.

## O que foi provado (runtimes reais, dados sintéticos, no PC)

`tools/test-dsh-data-cross-runtime.mjs` e `tools/test-dsh-session-shapes-cross-runtime.mjs`, com logs `none` e `zstd`:

- armazenamento JSON único e por registro; anexos e imagens; referências de credencial; leitura do perfil YAML;
- sessões V4, acréscimo e reabertura; sessão V3 migrada com o arquivo original intacto;
- sessão com `team/mode`, compactada, bifurcada, sem preset e com troca de pasta: eventos e mensagens visíveis idênticos nas duas versões.

## Mudanças de comportamento para o usuário

- **Pasta de trabalho:** a 0.3 ignora os eventos `working-directory/change`. Uma sessão que trocou de pasta na rc.5 volta à pasta original do projeto. O histórico permanece.
- **Sem retorno:** `SESSION_FORMAT_VERSION` continua 4, mas a 0.3 grava tipos novos (`workspace-root/change`, `action-cards/decision`). A rc.5 recusa o log inteiro que os contenha; o teste confirma a recusa. Além disso, sessões sem preset recebem `agent-preset/selected` no primeiro uso.

## Não provado

Dados reais de aparelho, reconstrução do índice SQLite, escrita ao vivo pelo editor de configuração, proot/proroot e todas as formas históricas de sessão.
