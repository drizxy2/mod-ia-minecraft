# Milestone 1: construção por schematic

Este documento acompanha a construção por schematic, cuja autoridade é o
servidor. As Fases A, B, C e D estão implementadas; as seis ferramentas MCP da
Fase E foram implementadas e aguardam validação runtime no servidor dedicado.
O formato inicial é Sponge `.schem` v2/v3.

## Base existente do catálogo

O catálogo Java e os testes de transformação são a base para este milestone.
As evidências atuais de runtime estão em `docs/clean-server-test.md`.

| Entregável | Implementação | Validação em runtime | O que falta |
|---|---|---|---|
| Catálogo e parser Sponge | `SchematicCatalog`, `SchematicParser`, `SchematicDocument`, `SchematicManifest` | `list`, `search`, `info`, `materials` e `materials page` executados no servidor isolado para fixtures v2, v3 e desconhecida; a saída literal está em `docs/clean-server-test.md` | Manter cobertura de catálogo e testar novamente após mudanças no parser |
| Transformações de coordenadas e estados | `src/main/java/com/minecraftaibridge/schematics/SchematicTransform.java`, `src/main/java/com/minecraftaibridge/schematics/SchematicBlockStateTransform.java` (`ceef7df`) | GameTest NeoForge: 3 testes passaram para facing/espelho, axis e meia-altura | Manter as GameTests e ampliar cobertura se novas semânticas forem introduzidas |
| Validação no registro e relatório de materiais | `SchematicCommands`; diagnóstico `Needs attention` | Console do servidor isolado confirma materiais v2/v3 e recusa integral do bloco desconhecido; líquidos e block entities aparecem como `Needs attention` | Preservar a recusa integral diante de IDs desconhecidos e a saída paginada |
| Comandos de operador somente leitura | `src/main/java/com/minecraftaibridge/schematics/SchematicCommands.java` (`ceef7df`): `list`, `search`, `info`, `materials`, `materials page`; nível de permissão 2 | `list`, `search`, `info` executados pelo console; `materials` para fixtures v2/v3 e desconhecida, e `materials page` para bloco desconhecido, executados como jogador | Nenhuma pendência de validação runtime identificada para os comandos de catálogo |
| Plano sem escrita | `SchematicBuildPlanner`, `SchematicBuildPlan` e `SchematicCommands`; `build plan ... [--replace]` | Cinco GameTests e prévia runtime de schematics conhecida/desconhecida; conflito de neve e lista de destruição confirmados com `--replace` | Preservar as verificações de estado, altura, borda e chunks |
| Execução server-side | `SchematicBuildService`, `SchematicBuildJournal`, `SchematicBuildProtection`, `BridgeConfig` | 13 GameTests passaram; servidor dedicado confirmou proposta recusada com a escrita desativada. Diário SavedData registra estado anterior e progresso | Nenhuma integração de claims está registrada; escrita dedicada e compatibilidade com claims permanecem não verificadas |
| HUD cliente | `SchematicPlacementHud`, `SchematicPlacementState`, `SchematicHudConfig`; eventos NeoForge de renderização, camada GUI e key mapping | `npm test` (22/22), `npm run build`, `.\gradlew.bat test runGameTestServer build` (13/13); inspeção visual ainda não executada | Seguir `docs/milestone-1-manual-test.md`; cópia cliente/servidor deve coincidir em multiplayer |
| Ferramentas MCP | `list_schematics`, `search_schematics`, `get_schematic_info`, `get_schematic_materials`, `propose_schematic_build`, `get_schematic_build_status`; protocolo v2, schemas Zod/JSON Schema, handler Java | Testes MCP em memória; GameTest de materiais e proposta; aguardando servidor dedicado | Smoke/runtime no `test-environment`; nenhuma ferramenta MCP de aprovação/cancelamento/undo |
| Testes | Testes unitários em `src/test/java/com/minecraftaibridge/schematics/SchematicParserTest.java`, `SchematicTransformTest.java`; GameTests em `SchematicBlockStateTransformGameTests.java`, `SchematicBuildPlannerGameTests.java` e `SchematicBuildServiceGameTests.java` | 13 GameTests passaram em NeoForge 21.1.215. O runtime dedicado foi somente leitura; a execução sintética ocorreu em `run/gameTestServer` | Preservar o GameTest Server isolado; não substituir por bootstrap vanilla incompleto |

## HUD de posicionamento (Fase D)

No cliente, o atalho **B** abre a prévia; o bloco adjacente à face apontada
define a origem inicial. **N** seleciona a próxima schematic; os atalhos X/Z/Y
ajustam deslocamento. Rotação, espelho e política usam
`SchematicPlacementState`; o planejador comum calcula os mesmos estados,
conflitos, política e hash canônico usados no servidor. O modelo do fantasma é
translúcido; conflitos e blocos que serão substituídos têm realce vermelho.

O atalho **Enter** envia somente `/minecraftaibridge build propose`; ele não
aprova nem executa. O HUD cliente pode divergir da cópia no servidor remoto, por
isso o chat do servidor contém o resultado autoritativo e deve ser conferido
antes da aprovação. Ativação e opacidade são opções CLIENT; todos os atalhos
podem ser reconfigurados no menu Controls. A inspeção visual manual está
pendente; o roteiro está em `docs/milestone-1-manual-test.md`.

O procedimento de teste e as saídas literais estão em
`docs/clean-server-test.md`. O servidor dedicado permaneceu sem escrita; os
blocos de teste só foram alterados no mundo efêmero do GameTest Server.

## Prévia e preflight

O futuro construtor deve consumir o documento Sponge v2/v3 do catálogo Java e
resolver cada estado não-ar através do registro ativo do servidor. Deve recusar
um destino em conflito, mas registra conteúdo sem representação de colocação
como **Needs attention**, com coordenada local, estado/ID e motivo. Esses
blocos são omitidos da lista de mudanças e nunca são escritos. Um operador
pode propor e aprovar as mudanças suportadas mesmo com esses avisos; a saída
mostra o total de mudanças e os diagnósticos antes de exigir a confirmação do
volume completo. Planos com conflitos ou sem mudanças suportadas não podem ser
propostos.

Somente blocos não-ar suportados são candidatos ao construtor inicial. Ar na
schematic representa vazio, não uma instrução para limpar blocos existentes.
A política padrão é `air_only`: qualquer destino não-ar é conflito e fica
intocado. `--replace` seleciona explicitamente `replace_non_air`; a prévia
agrega os tipos e quantidades que serão destruídos e lista posições até o
limite diagnóstico, indicando qualquer truncamento. Não há limite fixo de
volume para planejamento ou construção. A leitura do arquivo continua limitada
a 1.000.000 de posições para proteger o parser contra entrada não confiável.

## Plano e operação com aprovação

`/minecraftaibridge build plan <arquivo> <x> <y> <z> <rotação> <espelho>`
gera apenas a prévia e nunca altera o mundo. A forma `--replace` é opcional e
explícita. O hash v1 é SHA-256 de uma serialização canônica versionada com:

- SHA-256 do conteúdo e nome do arquivo;
- dimensão e origem de destino;
- rotação e espelhamento;
- política `air_only` ou `replace_non_air`.

## Aprovação, execução e desfazer (Fase C)

`/minecraftaibridge build propose <arquivo> <x> <y> <z> <rotação> <espelho>`
usa o mesmo `--replace` explícito do plano e cria uma proposta imutável. O
servidor informa o volume total da schematic, a quantidade de mudanças reais,
ID e hash completo. A proposta só pode ser aprovada no chat do jogo por um
operador que informe novamente o volume exibido:
`/minecraftaibridge build approve <id> <volume>`. Volume ausente ou diferente
não aprova nem escreve blocos. A proposta expira após 6000 ticks (5 minutos).
`build cancel <id>`, `build status <id>` e `build undo <id>` completam os
comandos. Aprovação, cancelamento e undo não são chamadas MCP.

A configuração server-side `allowSchematicBuild` é `false` por padrão. O
`schematicBuildBlocksPerTick` inicia em 16 e aceita até 128; a construção e o
undo permanecem limitados por tick. O histórico persistente aceita até 50
operações e recusa novas propostas quando cheio, sem apagar diários antigos.
Sem provider de claims, `allowSchematicBuildWithoutClaims` também é `false`;
ativá-lo explicitamente permite prosseguir com aviso no log. Nenhum provider de
claims está registrado ou validado neste projeto.

Antes da aprovação, antes da primeira escrita e a cada fatia, o servidor
revalida os estados de todos os destinos, dimensões, chunks carregados, borda,
proteção de spawn, permissão do jogador e provider de claims. Antes de cada
bloco, verifica novamente chunk, estado e proteção. Nunca força carregamento
de chunks. Blocos com entidade ou fluido no destino também são `Needs
attention`, inclusive com `--replace`.

A execução serializada só chama `ServerLevel.setBlock` no executor dedicado,
em fatias limitadas e no thread do servidor. O `SavedData` registra hash,
destinos, estados anterior/pretendido, progresso e estados de undo antes de
alterações; em desligamento inesperado, a operação é marcada interrompida e
não é repetida automaticamente. Cancelamento ou falha interrompe as escritas
seguintes e registra o resultado parcial.

`build undo <id>` só restaura cada bloco se o estado atual ainda for igual ao
estado aplicado e o chunk estiver carregado, além de repetir as proteções.
Conflitos, chunks descarregados ou proteção negada ficam intocados e contam
como posições não restauradas. Não há atomicidade e alterações de jogadores
ou mods não são sobrescritas.

## Regra de arquitetura

`docs/architecture.md` registra em commit separado a exceção estrita do
executor aprovado. A regra substituta é:

> O mod não autentica confirmações em conversa e não permite colocar blocos ou
> definir estados arbitrariamente. A única exceção é `apply_schematic_plan`,
> executada no servidor e limitada a um plano tipado cujo hash foi aprovado
> uma vez por operador dentro do jogo; exige `allowSchematicBuild` (padrão
> `false`), valida novamente estados, chunks carregados e proteções, aplica
> limites por tick e mantém diário de estado anterior para desfazer sem
> sobrescrever alterações concorrentes. Nenhuma chamada externa pode invocar
> `setBlock` fora desse executor.

O registro da exceção permanece separado do commit de implementação C.
