# Minecraft AI Bridge — instruções do workspace

Este workspace contém o mod Minecraft AI Bridge e seu servidor MCP. Consulte a
documentação existente como fonte canônica; não copie seu conteúdo para estas
instruções:

- `documentacao.md`: objetivo, estado implementado, segurança, validação e
  próximos passos.
- `docs/protocol.md`: contrato versionado entre o mod e o servidor MCP.
- `docs/architecture.md`: limites de confiança e arquitetura.
- `docs/development.md`: comandos, fluxo de testes e regras de desenvolvimento.
- `README.md`: visão rápida e estado do projeto.

## Estado e limites atuais

- Alvo confirmado: Minecraft 1.21.1, NeoForge 21.1.215 e Java 21.
- O MCP oferece sete ferramentas somente leitura: `minecraft_status`,
  `get_world_info`, `get_player_state`, `get_player_inventory`,
  `get_block_state`, `get_player_region` e `get_registry_snapshot`.
- O conjunto foi validado por MCP no servidor limpo de teste: status, mundo,
  estado do jogador, inventário, bloco, região e snapshot paginado de registros.
  A validação não comprova compatibilidade com ATM10 ou outros modpacks.
- As ferramentas são somente leitura. Ainda não há NPC, acesso a
  containers/redes, planejamento persistente, registro de contexto do agente,
  nem ações de escrita.

## Regras de desenvolvimento

- Não invente APIs NeoForge: confirme suporte para as versões alvo e compile.
- Leituras do mundo devem ser capturadas em snapshots no contexto seguro do
  servidor; o listener de rede não pode acessar objetos vivos do mundo.
- Não faça chamadas de rede bloqueantes no thread de tick.
- Trate solicitações externas como não confiáveis. Nunca execute código,
  comandos ou scripts recebidos de uma IA.
- Não registre tokens, payloads brutos, nomes de jogadores ou dados pessoais.
- Ao alterar o protocolo, atualize conjuntamente schema JSON, schemas Zod,
  código Java, testes e `docs/protocol.md`.
- Atualize `documentacao.md` e a documentação relacionada ao implementar ou
  validar uma mudança. Registre apenas combinações realmente testadas.
- Testes automatizados não devem escrever em mundos reais. Para alterações de
  ciclo de vida, rede ou estado do jogo, use primeiro o servidor limpo isolado e
  preserve a EULA e os dados do usuário.

Consulte `docs/development.md` para os comandos de build, testes e smoke test.

## Fluxo Git para alterações no mod

- Antes de implementar qualquer tarefa que altere o mod, crie uma branch nova e exclusiva para a tarefa, baseada em `main` (ou na base que o usuário indicar), com um nome descritivo, como `feature/...`, `fix/...` ou `chore/...`. Inclua nessa branch as alterações diretamente relacionadas necessárias, como protocolo, testes e documentação.
- Primeiro confira a branch atual e se o worktree está limpo. Se houver alterações existentes, não as descarte, esconda, mova ou inclua na tarefa; pare e pergunte ao usuário como proceder. Não crie branch a partir de uma base incerta.
- Depois de criar a branch, informe seu nome e peça autorização explícita antes de editar qualquer arquivo do mod ou começar a implementação. Aguarde a resposta; só prossiga após uma autorização afirmativa clara. Se o usuário negar, não altere os arquivos e informe que a branch ficou sem mudanças da tarefa.
- Se não for possível criar a branch com segurança, ou se houver dúvida sobre a base ou o escopo, não altere arquivos; explique o bloqueio e peça orientação.
- Não crie branches para investigação somente leitura ou mudanças sem relação com o mod. Não faça commit, push ou merge sem autorização explícita do usuário.
