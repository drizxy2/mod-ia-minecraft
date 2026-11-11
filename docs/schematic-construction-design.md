# Milestone 1: projeto da construção por schematic

Este documento descreve uma futura operação de construção, cuja autoridade é o
servidor. É somente um projeto: este milestone não implementa operação de
construção, HUD, chamada a `setBlock` ou escrita no mundo. O formato inicial
continua sendo Sponge `.schem` v2/v3.

## Inventário da Etapa 1 em `main`

O baseline revisado é o merge `206d05d`; a implementação do catálogo somente
leitura está no commit `ceef7df`.

| Entregável | Existe em `main` | Validação em runtime | O que falta |
|---|---|---|---|
| Catálogo e parser Sponge | `src/main/java/com/minecraftaibridge/schematics/SchematicCatalog.java`, `src/main/java/com/minecraftaibridge/schematics/SchematicParser.java`, `src/main/java/com/minecraftaibridge/schematics/SchematicDocument.java`, `src/main/java/com/minecraftaibridge/schematics/SchematicManifest.java` (`ceef7df`) | `list`, `search` e `info` executados no servidor isolado para fixtures v2, v3 e desconhecida; `materials page` inspecionou a página única da fixture desconhecida | Manter cobertura de catálogo e testar novamente após mudanças no parser |
| Transformações de coordenadas e estados | `src/main/java/com/minecraftaibridge/schematics/SchematicTransform.java`, `src/main/java/com/minecraftaibridge/schematics/SchematicBlockStateTransform.java` (`ceef7df`) | GameTest NeoForge: 3 testes passaram para facing/espelho, axis e meia-altura | Manter as GameTests e ampliar cobertura se novas semânticas forem introduzidas |
| Validação no registro e relatório de materiais | `src/main/java/com/minecraftaibridge/schematics/SchematicCommands.java` (`ceef7df`); diagnóstico `Needs attention` alterado nesta branch | Prints in-game confirmam materiais v2/v3 e recusa paginada do bloco desconhecido, sem calcular materiais; líquidos e block entities aparecem como `Needs attention` | Preservar a recusa integral diante de IDs desconhecidos e a saída paginada |
| Comandos de operador somente leitura | `src/main/java/com/minecraftaibridge/schematics/SchematicCommands.java` (`ceef7df`): `list`, `search`, `info`, `materials`, `materials page`; nível de permissão 2 | `list`, `search`, `info` executados pelo console; `materials` para fixtures v2/v3 e desconhecida, e `materials page` para bloco desconhecido, executados como jogador | Nenhuma pendência de validação runtime identificada para os comandos de catálogo |
| Testes | Testes unitários em `src/test/java/com/minecraftaibridge/schematics/SchematicParserTest.java`, `SchematicTransformTest.java`; GameTests em `src/main/java/com/minecraftaibridge/schematics/SchematicBlockStateTransformGameTests.java`; estrutura vazia em `src/main/resources/data/minecraftaibridge/structure/empty.nbt` | Os 3 GameTests passaram em NeoForge 21.1.215; execução JUnit vanilla sem loader NeoForge falha porque `LoadingModList` não está inicializado | Preservar GameTest Server isolado para validar estados Minecraft reais; não substituir por bootstrap vanilla incompleto |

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
A política selecionada para blocos não-ar que já ocupam coordenadas de destino
faz parte do plano; a primeira implementação deve oferecer
`ABORT_ON_NON_AIR` e `SKIP_NON_AIR`, sem oferecer substituição neste milestone.

## Operação única com aprovação — proposta

O HUD seleciona a origem de destino e exibe a prévia transformada completa
antes da aprovação. O cliente envia uma única solicitação tipada
`apply_schematic_plan`, não uma sequência de chamadas MCP por bloco. A
solicitação referencia o hash do plano calculado pelo servidor; o hash cobre
uma serialização canônica versionada de:

- SHA-256 do conteúdo da schematic, formato/versão e lista normalizada de blocos;
- dimensão de destino e origem selecionada pelo HUD;
- rotação e espelhamento;
- política de conflito com blocos não-ar; e
- tratamento explícito do ar da schematic como operação sem efeito.

O servidor recalcula e valida o plano. Um operador do servidor precisa aprovar
aquele hash exato uma vez dentro do jogo, depois de ver o resumo e a prévia. A
aprovação é de uso único, expira e não pode vir de uma solicitação MCP nem ser
inferida do texto do chat. A configuração server-side `allowSchematicBuild`
permanece desativada por padrão; desativada, aprovação e execução são recusadas.

Antes da primeira escrita, o servidor precisa verificar todo o volume de
destino: altura/limites de coordenadas, chunks carregados, estados presentes no
registro, política de conflito e permissão de colocação. Nunca deve forçar o
carregamento de chunks. As verificações de permissão precisam usar hooks/APIs
públicas confirmadas para os sistemas de claims/proteção ativos e falhar de
forma fechada quando não for possível comprovar a proteção; escritas diretas
de estado não podem contornar esses sistemas. Revalidar estado do alvo, chunk
e permissão imediatamente antes de cada escrita, na thread do servidor lógico.

A execução é serializada e distribuída entre ticks, com limites rígidos de
blocos e tempo por tick. Persistir um diário write-ahead antes da primeira
alteração e registrar, para cada posição, estado anterior, estado pretendido e
resultado aplicado. Cancelamento ou falha interrompe as escritas seguintes e
informa o resultado parcial exato; não alegar atomicidade nem repetir
automaticamente.

Desfazer é uma operação tipada separada, referenciada pelo ID da operação
concluída. Para cada posição registrada, restaurar o estado anterior somente se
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
