# Protocolo da ponte — versão 2

Schema JSON Schema: `packages/protocol/protocol-v2.schema.json`. O schema v1
é mantido como histórico. Implementação
de validação do backend: `apps/mcp-server/src/bridge/protocol.ts`.

Todos os objetos rejeitam propriedades extras. `protocolVersion` precisa ser `2`.
O backend fecha a conexão para mensagens inválidas; mensagens binárias e
payloads acima de 8 KiB também são rejeitados.

## Abertura

O mod abre WebSocket para `ws://127.0.0.1:8765` por padrão e envia
`Authorization: Bearer <segredo>` durante o handshake. Após conexão, envia:

```json
{
  "protocolVersion": 2,
  "type": "server_hello",
  "modId": "minecraftaibridge",
  "gameVersion": "1.21.1",
  "neoForgeVersion": "21.1.215",
  "modVersion": "0.1.0",
  "schematicsDirectory": "C:\\Users\\<username>\\AppData\\Roaming\\.minecraft\\versions\\Neoforge limpo\\schematics"
}
```

`schematicsDirectory` é opcional e só é anunciado pelo servidor integrado
quando o mod está rodando no cliente físico. O MCP valida que seja um caminho
absoluto terminado em `schematics` e o usa para `inspect_schematic` quando
`MINECRAFT_SCHEMATICS_DIR` não foi definido. O caminho trafega pela conexão
local autenticada; ele não é enviado ao modelo por si só. Servidores dedicados
não anunciam esse diretório de cliente.
No exemplo, substitua `<username>` pelo usuário da máquina cliente antes de
enviar o caminho real.

## Solicitação de status

Backend para mod:

```json
{
  "protocolVersion": 2,
  "type": "status_request",
  "requestId": "7b04d960-6168-40cc-9bb4-75e38469fe69"
}
```

O identificador deve ser UUID v4 e é correlacionado a uma única resposta. IDs
não reconhecidos ou respostas duplicadas são ignorados. Reconexão não reenvia
comandos; a ferramenta faz uma nova consulta. As consultas abaixo são
read-only e usam snapshots coletados no tick do servidor para que a thread de
rede não acesse objetos vivos do mundo.

## Informações do mundo

Backend para mod:

```json
{
  "protocolVersion": 2,
  "type": "world_info_request",
  "requestId": "7b04d960-6168-40cc-9bb4-75e38469fe69"
}
```

Mod para backend:

```json
{
  "protocolVersion": 2,
  "type": "world_info_response",
  "requestId": "7b04d960-6168-40cc-9bb4-75e38469fe69",
  "worldInfo": {
    "onlinePlayers": 1,
    "dimensions": [
      {
        "dimension": "minecraft:overworld",
        "gameTime": 12000,
        "dayTime": 6000,
        "raining": false,
        "thundering": false,
        "playerCount": 1
      }
    ],
    "dimensionsTruncated": false,
    "observedAt": "2026-11-04T22:00:00.000Z"
  }
}
```

No máximo 16 dimensões são retornadas; `dimensionsTruncated` indica se há
outras. Horários são valores observados, não previsões.

## Estado do jogador

O nome é opcional somente quando há exatamente um jogador online:

```json
{
  "protocolVersion": 2,
  "type": "player_state_request",
  "requestId": "7b04d960-6168-40cc-9bb4-75e38469fe69",
  "playerName": "Steve"
}
```

O jogador selecionado é comparado sem diferenciar maiúsculas/minúsculas.
Sem jogadores, com nome inexistente ou com vários jogadores e sem seleção, a
resposta inclui `player: null` e um erro explícito (`no_players_online`,
`player_not_found` ou `player_name_required`). A resposta bem-sucedida inclui
dimensão, posição, rotação, vida, fome e nível de experiência; não inclui UUID,
inventário nem dados de componentes:

```json
{
  "protocolVersion": 2,
  "type": "player_state_response",
  "requestId": "7b04d960-6168-40cc-9bb4-75e38469fe69",
  "player": {
    "name": "Steve",
    "dimension": "minecraft:overworld",
    "x": 1.5,
    "y": 64.0,
    "z": -2.5,
    "yaw": 90.0,
    "pitch": 0.0,
    "health": 20.0,
    "maxHealth": 20.0,
    "foodLevel": 20,
    "experienceLevel": 0
  },
  "error": null,
  "observedAt": "2026-11-04T22:00:00.000Z"
}
```

As ferramentas MCP correspondentes são `get_world_info` e
`get_player_state`. Ambas são somente leitura e retornam erro explícito quando
o bridge não está conectado.

## Inventário do jogador

A consulta aceita o mesmo seletor opcional de nome de
`player_state_request`. Sem jogadores, com nome inexistente ou com vários
jogadores e sem seleção, retorna `player: null` e o erro correspondente.
`player_inventory_request` é somente leitura e não acessa inventários de baús,
máquinas ou redes de armazenamento.

A resposta inclui apenas slots ocupados do inventário principal, armadura e
mão secundária. `slot` é relativo a `slotType`; no inventário principal vai de
0 a 35, na armadura de 0 a 3 e na mão secundária é 0. Cada item contém apenas
ID de registro e quantidade: componentes, nome personalizado, lore, durabilidade
e NBT são omitidos. `itemsTruncated` indica que um ID não pôde ser representado
dentro do limite ou que a resposta foi reduzida para respeitar 8 KiB. Os itens
são capturados junto aos snapshots do servidor, no tick do servidor, e não são
lidos pela thread de rede.

Exemplo de resposta:

```json
{
  "protocolVersion": 2,
  "type": "player_inventory_response",
  "requestId": "7b04d960-6168-40cc-9bb4-75e38469fe69",
  "player": {
    "name": "Steve",
    "items": [
      { "slotType": "main", "slot": 0, "itemId": "minecraft:stone", "count": 32 },
      { "slotType": "armor", "slot": 3, "itemId": "minecraft:iron_helmet", "count": 1 },
      { "slotType": "offhand", "slot": 0, "itemId": "minecraft:shield", "count": 1 }
    ],
    "itemsTruncated": false
  },
  "error": null,
  "observedAt": "2026-11-04T22:00:00.000Z"
}
```

A ferramenta MCP correspondente é `get_player_inventory`. O teste in-game
confirmou consulta real no servidor limpo; não inferir conteúdo do inventário
a partir de exemplos.

## Estado de um bloco

`block_state_request` consulta uma única coordenada inteira em uma dimensão
explícita:

```json
{
  "protocolVersion": 2,
  "type": "block_state_request",
  "requestId": "7b04d960-6168-40cc-9bb4-75e38469fe69",
  "dimension": "minecraft:overworld",
  "x": 10,
  "y": 64,
  "z": -5
}
```

O pedido é processado na thread do servidor lógico, não na thread de rede. O
mod só consulta um chunk já carregado usando `ChunkSource.getChunkNow`; se não
estiver carregado, retorna `chunk_not_loaded` sem carregá-lo. Dimensão
inexistente, coordenadas X/Z além de ±30.000.000 e altura fora dos limites da
dimensão retornam erros explícitos. A resposta contém o ID do bloco, indicação
de ar e até 32 propriedades com nomes/valores limitados. Propriedades excedentes
ou removidas para respeitar 8 KiB são indicadas por `propertiesTruncated`.
Nenhum bloco, entidade ou chunk é alterado/carregado por esta consulta.

```json
{
  "protocolVersion": 2,
  "type": "block_state_response",
  "requestId": "7b04d960-6168-40cc-9bb4-75e38469fe69",
  "block": {
    "dimension": "minecraft:overworld",
    "x": 10,
    "y": 64,
    "z": -5,
    "blockId": "minecraft:oak_log",
    "isAir": false,
    "properties": [
      { "name": "axis", "value": "y" },
      { "name": "waterlogged", "value": "false" }
    ],
    "propertiesTruncated": false
  },
  "error": null,
  "observedAt": "2026-11-04T22:00:00.000Z"
}
```

Erros possíveis: `invalid_dimension`, `dimension_not_found`,
`coordinates_out_of_range`, `out_of_build_height`, `chunk_not_loaded` e
`server_unavailable`. A ferramenta MCP `get_block_state` exige dimensão e
coordenadas; ela não explora o mundo nem escolhe coordenadas por conta própria.

## Região ao redor do jogador

`player_region_request` aceita um nome opcional. O nome é obrigatório quando
há mais de um jogador online; a correspondência não diferencia maiúsculas de
minúsculas. A leitura é enfileirada na thread do servidor e usa a posição atual
do jogador selecionado, arredondada para o bloco que contém seus pés.

A resposta cobre uma caixa fixa de 5×3×5 (X/Z ±2 e Y ±1), no máximo 75
posições, sem propriedades detalhadas. Cada posição tem `status`; somente
`loaded` inclui `blockId` e `isAir`. Chunks não carregados são marcados como
`chunk_not_loaded`, sem carregamento. Posições fora da altura válida ou do
limite horizontal também são marcadas sem leitura; IDs de registro maiores que
255 caracteres são indicados como `block_id_too_long`. `blocksTruncated` indica
que posições do fim da lista foram removidas para respeitar o limite de 8 KiB;
a ordem é Y, Z e X crescentes.

Exemplo de resposta:

```json
{
  "protocolVersion": 2,
  "type": "player_region_response",
  "requestId": "7b04d960-6168-40cc-9bb4-75e38469fe69",
  "region": {
    "dimension": "minecraft:overworld",
    "centerX": 10,
    "centerY": 64,
    "centerZ": -5,
    "blocks": [
      { "x": 8, "y": 63, "z": -7, "status": "loaded", "blockId": "minecraft:stone", "isAir": false },
      { "x": 9, "y": 63, "z": -7, "status": "chunk_not_loaded", "blockId": null, "isAir": null }
    ],
    "blocksTruncated": false
  },
  "error": null,
  "observedAt": "2026-11-04T22:00:00.000Z"
}
```

`error` pode ser `no_players_online`, `player_name_required`,
`player_not_found` ou `server_unavailable`. A ferramenta MCP
`get_player_region` não aceita coordenadas arbitrárias nem inspeciona NPCs;
nesta etapa o centro é exclusivamente um jogador online.

## Snapshot paginado de conteúdo registrado

`registry_snapshot_request` consulta um conjunto de registros do servidor em
páginas limitadas, com filtros seguros e sem explorar o mundo. O tipo de
conteúdo pode ser `mods`, `items`, `blocks`, `tags` ou `recipes`, com `page` e
`pageSize` inteiros e um máximo de 50 entradas por página.

Exemplo de requisição:

```json
{
  "protocolVersion": 2,
  "type": "registry_snapshot_request",
  "requestId": "7b04d960-6168-40cc-9bb4-75e38469fe69",
  "kind": "items",
  "page": 0,
  "pageSize": 20
}
```

A resposta inclui `snapshot` com `kind`, `page`, `pageSize`, `total`,
`entries` e `observedAt`. Cada entrada contém um `id` único e, quando útil,
`label` e/ou `count`. Para `kind: "mods"`, `count` representa a quantidade de
itens, blocos e receitas observados por namespace; para outros tipos, o valor
pode ser `0` ou omitido. `error` pode ser `invalid_kind`,
`page_out_of_range` ou `server_unavailable`.

A ferramenta MCP correspondente é `get_registry_snapshot`; ela é somente
leitura, paginada e não altera o mundo. A descoberta de tags fica exposta em
`kind: "tags"` e a estrutura continua pronta para ampliar consultas mais
detalhadas sem quebrar o contrato.

## Snapshot de quests e progresso FTB Quests

`quest_snapshot_request` lê a API pública do FTB Quests no servidor lógico. A
integração é opcional; sem FTB Quests, retorna `quests_unavailable`. A consulta
exige um jogador online. Se houver vários jogadores, `playerName` é obrigatório.
O progresso retornado pertence à equipe FTB do jogador (`progressScope` é
`ftb_team`); a ferramenta não cria dados para jogadores sem equipe.

Exemplo de requisição:

```json
{
  "protocolVersion": 2,
  "type": "quest_snapshot_request",
  "requestId": "7b04d960-6168-40cc-9bb4-75e38469fe69",
  "playerName": "Steve",
  "page": 0,
  "pageSize": 10
}
```

Uma resposta bem-sucedida contém somente IDs de quests/capítulos, IDs de
dependências, status (`not_started`, `started` ou `completed`), quantidade
mínima de dependências exigidas e indicação de quest opcional. Títulos,
descrições, recompensas e nomes de jogadores não são retornados. Cada página
contém até 10 quests e até 16 dependências por quest; truncamento de
dependências é indicado explicitamente. O total é limitado a 10.000 quests.

`error` pode ser `server_unavailable`, `quests_unavailable`,
`no_players_online`, `player_name_required`, `player_not_found`,
`player_progress_unavailable`, `page_out_of_range`,
`integration_incompatible`, `too_many_quests` ou `response_too_large`.
Nenhum caminho de escrita, claim de recompensa ou leitura de arquivos de mundo
faz parte desta consulta.

## Scripts de receitas do modpack

`get_registry_snapshot(kind: "recipes")` lista IDs do gerenciador de receitas
ativo, após o carregamento do servidor. Isso não expõe ingredientes,
resultados nem proveniência. `get_recipe_snapshot` consulta esse mesmo
`RecipeManager` na thread do servidor e retorna páginas de até cinco receitas,
ordenadas por ID. Para cada receita, inclui até 16 ingredientes, até 16 itens
alternativos por ingrediente e um `displayResult` baseado em
`Recipe.getResultItem`; limites atingidos são indicados por
`ingredientsTruncated` e `alternativesTruncated`.

Os itens são representados apenas por ID e quantidade. Componentes/NBT,
condições específicas de tipos customizados e resultados montados
dinamicamente não são representados; `displayResult` é uma prévia da API da
receita, não garantia do resultado de toda montagem. Receitas sem prévia de
resultado usam `displayResult: null`. A consulta não lê nem executa scripts
KubeJS/CraftTweaker e não infere a origem de nenhuma alteração.

`error` pode ser `server_unavailable`, `page_out_of_range`,
`too_many_recipes`, `response_too_large` ou `recipe_data_unavailable`. Uma lista
vazia é uma resposta válida quando não há receitas ativas.

## Catálogo de schematics no servidor

As ferramentas MCP `list_schematics`, `search_schematics`, `get_schematic_info`
e `get_schematic_materials` consultam o diretório `schematics` do servidor
ativo, por meio de `schematic_catalog_request` / `schematic_catalog_response`.
`list` e `search` aceitam páginas de até 10 manifests; busca exige que todos os
termos correspondam. `info` retorna um manifest e `materials` resolve blocos e
itens contra os registros ativos. A resposta omite os campos metadata name e
author, limita diagnósticos e não consulta inventário de jogador. As leituras
de arquivos e cálculos demorados usam worker fora da thread de tick; resolução
de materiais acessa registros no servidor e não lê nem escreve blocos do mundo.

Exemplo de requisição:

```json
{
  "protocolVersion": 2,
  "type": "schematic_catalog_request",
  "requestId": "7b04d960-6168-40cc-9bb4-75e38469fe69",
  "operation": "list",
  "page": 0,
  "pageSize": 10
}
```

Uma resposta inclui `operation`, paginação, `entries`, `manifest`, `fileName`,
`materials`, `error` e `observedAt`; campos não usados são `null` ou listas
vazias. O manifest contém hash SHA-256, formato, dimensões, contagens e status,
sem metadados pessoais. O relatório de materiais inclui até cinco itens,
blocos desconhecidos e diagnósticos, com totais de truncamento explícitos.
Materiais indisponíveis por blocos desconhecidos não são estimados e o
inventário é sempre marcado indisponível. Erros incluem `invalid_file_name`,
`file_not_found`, `unsupported_format`, `invalid_search_term`,
`page_out_of_range`, `schematic_worker_busy` e `response_too_large`.

Essas ferramentas são somente leitura. Elas não propõem nem executam uma
construção.

## Proposta e status de construção schematic

`propose_schematic_build` envia `schematic_build_request` com
`operation: "propose"`, nome de arquivo, dimensão, origem, rotação, espelho e
política `replace` explícita. A política normal é somente construir sobre ar;
`replace: true` inclui no resumo os tipos e quantidades que serão removidos.
O servidor calcula o mesmo plano/hash usado pelos comandos do jogo, limita a
prévia MCP a três entradas por lista e informa contagens de truncamento,
conflitos, `Needs attention`, tamanho e volume. Chunks não são carregados.

Exemplo de requisição:

```json
{
  "protocolVersion": 2,
  "type": "schematic_build_request",
  "requestId": "7b04d960-6168-40cc-9bb4-75e38469fe69",
  "operation": "propose",
  "fileName": "tower.schem",
  "dimension": "minecraft:overworld",
  "x": 100,
  "y": 64,
  "z": -20,
  "rotation": "cw90",
  "mirror": "none",
  "replace": false
}
```

Uma resposta bem-sucedida inclui ID, hash SHA-256, estado `PROPOSED` e resumo
do plano. A configuração SERVER `allowSchematicBuild` permanece `false` por
padrão; nesse caso, a resposta inclui o resumo e `error:
"schematic_build_disabled"` sem criar uma proposta. Se ativada, a chamada MCP
apenas cria uma proposta pendente: ela não escreve blocos. O plano inclui o
volume total, sem limite fixo de volume de construção, e os detalhes limitados
do plano. Entradas `Needs attention` são omitidas das mudanças e informadas;
conflitos continuam bloqueando a proposta. Um operador precisa revisar a
proposta e confirmar o volume no chat
do jogo com `/minecraftaibridge build approve <id> <volume>`; a omissão ou
divergência do número não aprova a operação. Aprovação, cancelamento e undo
nunca são operações MCP.

`get_schematic_build_status` envia `operation: "status"` e o ID de 10
caracteres. Retorna hash, estado, quantidade total/aplicada, progresso de undo,
expiração e detalhe limitado. Essa consulta é somente leitura. Os estados
incluem `PROPOSED`, `EXPIRED`, `CANCELLED`, `RUNNING`, `PARTIAL`, `COMPLETE`,
`FAILED`, `INTERRUPTED`, `UNDOING`, `UNDONE`, `UNDO_PARTIAL` e `UNDO_FAILED`.
Erros incluem `schematic_build_disabled`, `plan_not_ready`,
`dimension_not_found`, `build_not_found`, `schematic_worker_busy` e
`response_too_large`.

## Quebra direta de bloco

`break_block` tenta quebrar imediatamente um bloco alvo por chamada. A
requisição inclui jogador, dimensão, coordenada e `expectedBlockId`; o servidor
rejeita se o estado observado já não corresponder ao ID esperado. A chamada usa
o comportamento normal do jogador via `ServerPlayerGameMode.destroyBlock`,
incluindo drops e regras de blocos multibloco: quebrar uma metade da cama pode
remover a cama inteira. Isso não coloca blocos nem define estados arbitrários.
O mod registra a configuração SERVER `allowBreakBlock`, com padrão `false`.
Quando desativada, a solicitação é rejeitada com `error: "writes_disabled"`;
essa configuração é verificada ao receber o pedido e novamente na thread do
servidor antes da ação.

Exemplo de requisição:

```json
{
  "protocolVersion": 2,
  "type": "block_break_request",
  "requestId": "7b04d960-6168-40cc-9bb4-75e38469fe69",
  "playerName": "TestPlayer",
  "dimension": "minecraft:overworld",
  "x": 1,
  "y": 64,
  "z": 2,
  "expectedBlockId": "minecraft:stone"
}
```

Uma resposta bem-sucedida ou rejeitada contém:

```json
{
  "protocolVersion": 2,
  "type": "block_break_response",
  "requestId": "7b04d960-6168-40cc-9bb4-75e38469fe69",
  "dimension": "minecraft:overworld",
  "x": 1,
  "y": 64,
  "z": 2,
  "state": "broken",
  "blockIdBefore": "minecraft:stone",
  "blockIdAfter": "minecraft:air",
  "error": null,
  "observedAt": "2026-11-03T22:00:00.000Z"
}
```

Antes da chamada, o agente deve consultar o alvo e o jogador, explicar no chat
o alvo e o efeito esperado e aguardar confirmação explícita do usuário para
esse plano delimitado. O servidor MCP não consegue verificar que essa
confirmação ocorreu. A confirmação não vale para tarefas ou alvos futuros.

O mod executa a solicitação na thread do servidor e valida jogador online,
dimensão correspondente, coordenadas/altura, chunk já carregado, alcance
normal do jogador e correspondência do ID do bloco. Não carrega chunks. A
resposta inclui o estado `broken` ou `rejected`, IDs de bloco antes/depois,
erro explícito quando rejeitada e horário da observação. O agente deve reler o
bloco após a chamada antes de relatar o resultado. Erros incluem
`writes_disabled`, `player_not_found`, `player_dimension_mismatch`,
`chunk_not_loaded`, `state_changed`, `out_of_reach` e `break_denied`.
Proteções de claims de outros mods não são verificadas.

## Resposta

Mod para backend:

```json
{
  "protocolVersion": 2,
  "type": "status_response",
  "requestId": "7b04d960-6168-40cc-9bb4-75e38469fe69",
  "status": {
    "connected": true,
    "gameVersion": "1.21.1",
    "neoForgeVersion": "21.1.215",
    "modVersion": "0.1.0",
    "serverType": "dedicated",
    "onlinePlayers": 1,
    "maxPlayers": 20,
    "uptimeSeconds": 30,
    "observedAt": "2026-11-03T22:00:00.000Z"
  }
}
```

É um exemplo do formato, não dado real. `serverType` pode ser `dedicated` ou
`integrated`. Nunca use o exemplo como fallback. Se servidor/mod não responder
em até 4 segundos, `minecraft_status` retorna erro MCP.
