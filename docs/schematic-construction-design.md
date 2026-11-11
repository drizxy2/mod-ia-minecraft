# Milestone 1: construção por schematic

Este documento acompanha a construção por schematic, cuja autoridade é o
servidor. A Fase A validou o catálogo e as transformações; a Fase B adiciona
somente prévia, sem escrita. Execução server-side, HUD e ferramentas MCP
continuam condicionadas aos gates das fases seguintes. O formato inicial é
Sponge `.schem` v2/v3.

## Base existente do catálogo

O catálogo Java e os testes de transformação são a base para este milestone.
As evidências atuais de runtime estão em `docs/clean-server-test.md`.

| Entregável | Implementação | Validação em runtime | O que falta |
|---|---|---|---|
| Catálogo e parser Sponge | `SchematicCatalog`, `SchematicParser`, `SchematicDocument`, `SchematicManifest` | `list`, `search`, `info`, `materials` e `materials page` executados no servidor isolado para fixtures v2, v3 e desconhecida; a saída literal está em `docs/clean-server-test.md` | Manter cobertura de catálogo e testar novamente após mudanças no parser |
| Transformações de coordenadas e estados | `src/main/java/com/minecraftaibridge/schematics/SchematicTransform.java`, `src/main/java/com/minecraftaibridge/schematics/SchematicBlockStateTransform.java` (`ceef7df`) | GameTest NeoForge: 3 testes passaram para facing/espelho, axis e meia-altura | Manter as GameTests e ampliar cobertura se novas semânticas forem introduzidas |
| Validação no registro e relatório de materiais | `SchematicCommands`; diagnóstico `Needs attention` | Console do servidor isolado confirma materiais v2/v3 e recusa integral do bloco desconhecido; líquidos e block entities aparecem como `Needs attention` | Preservar a recusa integral diante de IDs desconhecidos e a saída paginada |
| Comandos de operador somente leitura | `src/main/java/com/minecraftaibridge/schematics/SchematicCommands.java` (`ceef7df`): `list`, `search`, `info`, `materials`, `materials page`; nível de permissão 2 | `list`, `search`, `info` executados pelo console; `materials` para fixtures v2/v3 e desconhecida, e `materials page` para bloco desconhecido, executados como jogador | Nenhuma pendência de validação runtime identificada para os comandos de catálogo |
| Plano sem escrita | `SchematicBuildPlanner`, `SchematicBuildPlan` e `SchematicCommands`; `build plan ... [--replace]` | Cinco GameTests e prévia runtime de schematic conhecida e desconhecida; conflito de neve e lista de destruição confirmados com `--replace` | Prosseguir para C somente após manter todos os gates de build/teste; a execução continua desabilitada/não implementada |
| Testes | Testes unitários em `src/test/java/com/minecraftaibridge/schematics/SchematicParserTest.java`, `SchematicTransformTest.java`; GameTests em `SchematicBlockStateTransformGameTests.java` e `SchematicBuildPlannerGameTests.java`; estrutura vazia em `src/main/resources/data/minecraftaibridge/structure/empty.nbt` | Oito GameTests passaram em NeoForge 21.1.215; execução JUnit vanilla sem loader NeoForge falha porque `LoadingModList` não está inicializado | Preservar GameTest Server isolado para validar estados Minecraft reais; não substituir por bootstrap vanilla incompleto |

O procedimento de teste e os nomes das fixtures estão em
`docs/clean-server-test.md`; as evidências de execução desta sessão também
estão registradas lá. Nenhum comando validado alterou o mundo.

## Read-only preflight requirements

O futuro construtor deve consumir o documento Sponge v2/v3 do catálogo Java e
resolver cada estado não-ar através do registro ativo do servidor. Deve recusar
o plano inteiro se houver ID de bloco desconhecido, estado/propriedade
inválido, líquido, block entity ou outro alvo sem representação de colocação
suportada. Cada entrada recusada deve aparecer como **Needs attention**, com
coordenada local, estado/ID e motivo; nenhum plano parcial pode ser aprovado.
Esses diagnósticos não autorizam colocar os blocos listados.

Somente blocos não-ar suportados são candidatos ao construtor inicial. Ar na
schematic representa vazio, não uma instrução para limpar blocos existentes.
A política padrão é `air_only`: qualquer destino não-ar é conflito e fica
intocado. `--replace` seleciona explicitamente `replace_non_air`; a prévia
agrega os tipos e quantidades que serão destruídos e lista posições até o
limite diagnóstico, indicando qualquer truncamento. A prévia tem limite rígido
de volume de 4096 blocos.

## Plano e operação com aprovação

`/minecraftaibridge build plan <arquivo> <x> <y> <z> <rotação> <espelho>`
gera apenas a prévia e nunca altera o mundo. A forma `--replace` é opcional e
explícita. O hash v1 é SHA-256 de uma serialização canônica versionada com:

- SHA-256 do conteúdo e nome do arquivo;
- dimensão e origem de destino;
- rotação e espelhamento;
- política `air_only` ou `replace_non_air`.

Na Fase C, `build propose`, `build approve <id>`, `build cancel <id>` e
`build undo <id>` serão comandos de operador. A proposta referencia o hash
recalculado pelo servidor; um operador deve aprovar o ID dentro do jogo depois
de conferir esse hash e o resumo. A aprovação é de uso único, expira e não
pode vir de uma solicitação MCP nem ser inferida do texto do chat. A
configuração server-side `allowSchematicBuild` permanece desativada por padrão;
desativada, proposta/aprovação e execução são recusadas. MCP poderá solicitar
proposta e ler status, mas nunca aprovar, cancelar ou desfazer.

Antes da primeira escrita, o servidor precisa verificar todo o volume de
destino: altura/limites de coordenadas, chunks carregados, estados presentes no
registro, política de conflito e permissão de colocação. Nunca deve forçar o
carregamento de chunks. As verificações de permissão precisam usar hooks/APIs
públicas confirmadas para os sistemas de claims/proteção ativos e falhar de
forma fechada quando não for possível comprovar a proteção; escritas diretas
de estado não podem contornar esses sistemas. Revalidar estado do alvo, chunk
e permissão imediatamente antes da primeira escrita e a cada fatia de ticks,
na thread do servidor lógico.

A execução é serializada e distribuída entre ticks, com limites rígidos de
blocos e tempo por tick. Persistir um diário write-ahead antes da primeira
alteração e registrar, para cada posição, estado anterior, estado pretendido e
resultado aplicado. Cancelamento ou falha interrompe as escritas seguintes e
informa o resultado parcial exato; não alegar atomicidade nem repetir
automaticamente.

Desfazer é uma operação separada, referenciada pelo ID da operação. Para cada
posição registrada, restaurar o estado anterior somente se
o estado atual ainda for igual ao aplicado pela operação e o chunk já estiver
carregado. Conflitos, chunks descarregados ou verificações de proteção negadas
permanecem intocados e são informados. Nunca sobrescrever alterações
intermediárias de jogador/mod em nome do rollback. O desfazer também exige a
autorização normal do servidor e preserva as mesmas verificações de permissão.

## Reescrita mínima futura da regra

`docs/architecture.md:74` diz atualmente: “o mod não autentica a confirmação
na conversa e não permite colocar blocos ou definir estados.” Esta regra não é
alterada por este projeto ou milestone.

Se a operação futura for aprovada para implementação, a menor substituição
proposta é:

> O mod não autentica confirmações em conversa e não permite colocar blocos ou
> definir estados arbitrariamente. A única exceção é `apply_schematic_plan`,
> executada no servidor e limitada a um plano tipado cujo hash foi aprovado
> uma vez por operador dentro do jogo; exige `allowSchematicBuild` (padrão
> `false`), valida novamente estados, chunks carregados e proteções, aplica
> limites por tick e mantém diário de estado anterior para desfazer sem
> sobrescrever alterações concorrentes. Nenhuma chamada externa pode invocar
> `setBlock` fora desse executor.

Este texto é somente uma proposta; `docs/architecture.md` e a implementação
permanecem inalterados.
