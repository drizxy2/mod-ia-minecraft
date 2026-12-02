# Servidor de teste NeoForge limpo

Um servidor dedicado isolado foi instalado para testar o mod sem ATM10:

```text
test-environment/neoforge-1.21.1-21.1.215
Minecraft 1.21.1
NeoForge 21.1.215
Java 21 x64
```

O JAR `minecraftaibridge-0.1.0.jar` fica na pasta `mods` desse servidor. O
inicializador compila e sincroniza o JAR atual antes de iniciar; a instância
ATM10 e os mundos do usuário não são alterados por esse fluxo.
Os arquivos baixados do servidor, mundos, logs e configs locais são ignorados
pelo Git via `test-environment/**`.

## EULA e primeiro início

Na primeira execução, o servidor gerou `eula.txt` com `eula=false` e saiu
conforme esperado. Depois do aceite manual da EULA, o servidor iniciou com
Java 21, carregou o mod Minecraft AI Bridge 0.1.0 e gerou um mundo de teste.
O bind em `127.0.0.1:25565` foi confirmado. A ponte MCP não conectou porque
`MINECRAFT_BRIDGE_TOKEN` ainda não estava configurado; o processo de teste foi
encerrado.

Inicialmente, o cliente local foi recusado com `Failed to verify username` /
`invalid session`, pois o servidor estava em `online-mode=true`. Depois, o
desenvolvedor alterou essa opção manualmente para `false` e conseguiu entrar;
o log confirmou login e saída normais. Estado atual verificado:
`online-mode=false`, `server-ip=127.0.0.1`, porta `25565`. Modo offline não
autentica nomes; mantenha este servidor somente no próprio computador, não
encaminhe a porta e não o exponha/compartilhe. A recusa anterior era
independente do token da ponte MCP.

Leia `eula.txt`. Somente se você concordar com a EULA, altere manualmente
`eula=false` para `eula=true`. O projeto não altera nem aceita a EULA
automaticamente. Não compartilhe o servidor com terceiros; está configurado
para aceitar conexões somente de `127.0.0.1`.

Depois da aceitação manual, inicie pelo PowerShell na raiz do projeto:

```powershell
.\scripts\start-test-server.ps1
```

Também é possível abrir `run.bat` dentro da pasta do servidor: ele chama esse
mesmo inicializador do projeto. Assim, é selecionado Java 21 mesmo que o `java`
no `PATH` seja uma versão anterior. O script verifica a aceitação manual da
EULA, usa somente a pasta isolada e aponta o servidor para loopback. Se o token
não estiver no ambiente do servidor, o jogo pode iniciar, mas a ponte MCP fica
desativada.
Para o teste de status, configure o mesmo `MINECRAFT_BRIDGE_TOKEN` no servidor
e na entrada secreta do MCP no VS Code antes de iniciá-los.

O servidor de teste tem diretório de mundo próprio. Não copie nem configure
mundos de produção aqui.

## Próximo teste: conexão MCP

1. Configurar o mesmo `MINECRAFT_BRIDGE_TOKEN` no servidor e no MCP do VS Code.
2. Iniciar o MCP no VS Code com o segredo configurado.
3. Iniciar o servidor com `.\scripts\start-test-server.ps1` ou `run.bat`.
4. Confirmar no log que o mod inicializou e conectou a ponte.
5. Chamar `minecraft_status` e verificar Minecraft 1.21.1, NeoForge 21.1.215,
   tipo `dedicated`, jogadores e horário.
6. Chamar `get_registry_snapshot` com `kind=mods`, página 0 e tamanho 10.
7. Desligar o servidor normalmente e confirmar que o processo saiu.

O sucesso do build Gradle, dos testes de socket simulados ou da discovery do
JAR não substitui esse teste in-game.

### Diagnóstico de timeout

Se `minecraft_status` expirar apesar do servidor e do bridge estarem ativos,
confirme em **MCP: List Servers → Show Output** que o servidor MCP iniciou uma
única vez. A linha `Minecraft status request sent` confirma que a ferramenta
enviou o pedido; `Minecraft status response received` confirma a volta da
resposta. No console do servidor, a versão com diagnóstico registra
`Status request received from the local bridge.` sem incluir token nem dados
do jogador.

Interpretação:

- Sem conexão estabelecida em TCP 8765: verificar token, endpoint e conexão do
  mod; não iniciar uma segunda instância MCP na mesma porta.
- Pedido enviado no MCP, mas sem log de recebimento no servidor: conferir que o
  JAR atualizado está na pasta `mods` do servidor e reiniciá-lo normalmente.
- Servidor registra pedido, mas o MCP não registra resposta: compartilhar
  somente essas linhas de log sanitizadas; não compartilhar tokens.
- Se status, mundo, jogador e inspeção de região respondem, mas
  `get_registry_snapshot` expira, o servidor pode estar usando um JAR anterior
  que não reconhece `registry_snapshot_request`. Faça backup, encerre o
  servidor normalmente e inicie-o por `.\scripts\start-test-server.ps1` para
  compilar e instalar o JAR atual; ou execute
  `.\scripts\update-test-server-mod.ps1` com o servidor parado e depois
  reinicie-o.

Após atualizar o JAR, faça backup de `world` e encerre o servidor normalmente
antes de substituir o arquivo em `mods`. A etapa de inspeção de bloco foi
validada no servidor limpo: status, mundo, jogador, inventário e bloco
responderam via MCP; chunk carregado foi lido e chunk distante retornou
`chunk_not_loaded` sem ser carregado. Se o servidor MCP não estiver disponível
no VS Code, inicie-o novamente pela interface MCP da workspace.

Para validar a etapa 5, entre no servidor isolado e chame
`get_player_region` (informe o nome se houver mais de um jogador). Confirme o
centro em torno do bloco atual do jogador, até 75 posições, estados por
posição e que nenhuma posição em chunk não carregado provocou carregamento.

## Catálogo Java de schematics

Use por padrão um fixture sintético criado para testes em
`test-environment/neoforge-1.21.1-21.1.215/schematics`. Só copie um arquivo da
pasta pessoal de schematics quando o usuário pedir explicitamente; não altere
o original, não sobrescreva um destino existente e confira os hashes antes e
depois. Depois de confirmar que o servidor está parado, atualize o JAR pelo
script documentado, inicie o servidor limpo e execute no console:

```text
/minecraftaibridge schem list
/minecraftaibridge schem search Runtime Test Fixture
/minecraftaibridge schem search missingmod
/minecraftaibridge schem info schematic-catalog-fixture.schem
/minecraftaibridge schem info schematic-catalog-v3.schem
/minecraftaibridge schem info schematic-catalog-unknown.schem
/minecraftaibridge schem materials schematic-catalog-fixture.schem
/minecraftaibridge schem materials schematic-catalog-unknown.schem
/minecraftaibridge schem materials page 0 schematic-catalog-unknown.schem
```

Confirme o manifesto (formato, tamanho, SHA-256, dimensões e contagens), a
busca por metadados, a recusa/listagem do ID ausente na fixture
`schematic-catalog-unknown.schem` e os avisos “Needs attention” para block
entities e líquidos na fixture conhecida. Esses comandos não alteram o mundo.
Registre a saída literal e compare o SHA-256 do JAR instalado com o artefato
de build. Não inicie ATM10 nem substitua o JAR enquanto qualquer servidor
estiver usando a pasta `mods`.

### Execução observada em 2026-11-11

JAR carregado pelo servidor isolado e artefato de build: SHA-256
`B39787FF793386D6CF876EFC9524034C0313E5F6AF32F7F57ED3F8A00FD2FC05`.
A fixture v3 foi criada dos bytes base64 já versionados em
`src/test/resources/schematics/sponge-v3.schem.b64`; SHA-256 do arquivo
descomprimido em `schematics`: `89e09a474d6da382c76d0b5500dc105b70134d49809546c67ebf402542342fa2`.

Saída literal do console dedicado para catálogo e busca:

```text
[11:05:45] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[11:05:45] [Server thread/INFO] [minecraft/MinecraftServer]: schematic-catalog-fixture.schem format=sponge_schematic_v2 size_bytes=285 sha256=3bd9df471d21a7b903a380640cdd8820cce0914b997e788b1b624875745e6781 dimensions=2x1x2 blocks=4 non_air=3 types=3 status=ready
[11:05:45] [Server thread/INFO] [minecraft/MinecraftServer]: schematic-catalog-unknown.schem format=sponge_schematic_v2 size_bytes=179 sha256=eadf6e12735f7c0d9dc17cf4e5e857565d45b830c885c5503e9ef5b6d7bd4e96 dimensions=1x1x1 blocks=1 non_air=1 types=1 status=ready
[11:05:45] [Server thread/INFO] [minecraft/MinecraftServer]: schematic-catalog-v3.schem format=sponge_schematic_v3 size_bytes=287 sha256=89e09a474d6da382c76d0b5500dc105b70134d49809546c67ebf402542342fa2 dimensions=2x1x2 blocks=4 non_air=3 types=3 status=ready
[11:05:45] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic files: 3
[11:06:10] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[11:06:10] [Server thread/INFO] [minecraft/MinecraftServer]: schematic-catalog-fixture.schem format=sponge_schematic_v2 size_bytes=285 sha256=3bd9df471d21a7b903a380640cdd8820cce0914b997e788b1b624875745e6781 dimensions=2x1x2 blocks=4 non_air=3 types=3 status=ready
[11:06:10] [Server thread/INFO] [minecraft/MinecraftServer]: schematic-catalog-v3.schem format=sponge_schematic_v3 size_bytes=287 sha256=89e09a474d6da382c76d0b5500dc105b70134d49809546c67ebf402542342fa2 dimensions=2x1x2 blocks=4 non_air=3 types=3 status=ready
[11:06:10] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic files: 2
[11:06:35] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[11:06:35] [Server thread/INFO] [minecraft/MinecraftServer]: schematic-catalog-unknown.schem format=sponge_schematic_v2 size_bytes=179 sha256=eadf6e12735f7c0d9dc17cf4e5e857565d45b830c885c5503e9ef5b6d7bd4e96 dimensions=1x1x1 blocks=1 non_air=1 types=1 status=ready
[11:06:35] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic files: 1
[11:07:00] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[11:07:01] [Server thread/INFO] [minecraft/MinecraftServer]: schematic-catalog-fixture.schem format=sponge_schematic_v2 size_bytes=285 sha256=3bd9df471d21a7b903a380640cdd8820cce0914b997e788b1b624875745e6781 dimensions=2x1x2 blocks=4 non_air=3 types=3 status=ready
[11:07:01] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic files: 1
[11:07:26] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[11:07:26] [Server thread/INFO] [minecraft/MinecraftServer]: schematic-catalog-v3.schem format=sponge_schematic_v3 size_bytes=287 sha256=89e09a474d6da382c76d0b5500dc105b70134d49809546c67ebf402542342fa2 dimensions=2x1x2 blocks=4 non_air=3 types=3 status=ready
[11:07:26] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic files: 1
[11:07:51] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[11:07:51] [Server thread/INFO] [minecraft/MinecraftServer]: schematic-catalog-unknown.schem format=sponge_schematic_v2 size_bytes=179 sha256=eadf6e12735f7c0d9dc17cf4e5e857565d45b830c885c5503e9ef5b6d7bd4e96 dimensions=1x1x1 blocks=1 non_air=1 types=1 status=ready
[11:07:51] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic files: 1
```

O comando `materials schematic-catalog-fixture.schem`, digitado por jogador,
reportou os itens e avisos a seguir. As quebras de linha foram normalizadas
para refletir a saída do chat sem o wrapping visual da janela:

```text
Schematic request accepted; results will follow.
Materials for schematic-catalog-fixture.schem (inventory subtraction informational):
Item minecraft:chest required=1 in_inventory=0 missing=1 blocks=minecraft:chest[facing=north,type=single,waterlogged=false] x1
Item minecraft:stone required=1 in_inventory=0 missing=1 blocks=minecraft:stone x1
Needs attention: minecraft:water[level=0] at 0,0,1 (liquid, no_placement_item).
Needs attention: minecraft:chest[facing=north,type=single,waterlogged=false] at 1,0,1 (block_entity).
Attention entries=2 block_entities_without_position=0 entities=0
```

O comando `materials schematic-catalog-unknown.schem`, também digitado por
jogador, recusou o relatório inteiro e listou o ID ausente. Nenhum material foi
calculado:

```text
Schematic request accepted; results will follow.
Needs attention: materials refused because the server registry is missing 1 block type(s). No materials were calculated. Unknown block page 1 of 1:
Needs attention: unknown block missingmod:not_real_block x1.
```

As respostas abaixo foram observadas no chat in-game em 2026-11-11; as quebras
de linha foram normalizadas para remover o wrapping visual:

```text
Schematic request accepted; results will follow.
Needs attention: materials refused because the server registry is missing 1 block type(s). No materials were calculated. Unknown block page 1 of 1:
Needs attention: unknown block missingmod:not_real_block x1.
```

O bloco desconhecido permaneceu em **Needs attention** e o relatório de
materiais foi recusado sem calcular itens.

```text
Schematic request accepted; results will follow.
Materials for schematic-catalog-v3.schem (inventory subtraction informational):
Item minecraft:chest required=1 in_inventory=0 missing=1 blocks=minecraft:chest[facing=north,type=single,waterlogged=false] x1
Item minecraft:stone required=1 in_inventory=0 missing=1 blocks=minecraft:stone x1
Needs attention: minecraft:water[level=0] at 0,0,1 (liquid, No_placement_item).
Needs attention: minecraft:chest[facing=north,type=single,waterlogged=false] at 1,0,1 (block_entity).
Attention entries=2 block_entities_without_position=0 entities=0
```

O fluxo consultou a página 1 de 1 da fixture desconhecida e materiais da
fixture Sponge v3. Todos os comandos realizados são somente leitura e não
colocaram blocos.

### Revalidação do catálogo para o Milestone 1 em 2026-11-11

Servidor filho do processo de validação, usando Java 21.0.12.1 e NeoForge
21.1.215, com stdin/stdout/stderr redirecionados. `enable-rcon=false`.
SHA-256 do JAR de build e do JAR instalado em `mods`:
`E179B6CB09665AD296A2C6385110A559AD8E71B45A815E89FD2AFD56B3FC1452`.

Os comandos foram enviados em sequência para não exceder a fila limitada do
catálogo. Abaixo, saída literal do console (incluindo os prefixos do log):

```text
--- /minecraftaibridge schem list ---
[12:42:28] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[12:42:28] [Server thread/INFO] [minecraft/MinecraftServer]: schematic-catalog-fixture.schem format=sponge_schematic_v2 size_bytes=285 sha256=3bd9df471d21a7b903a380640cdd8820cce0914b997e788b1b624875745e6781 dimensions=2x1x2 blocks=4 non_air=3 types=3 status=ready
[12:42:28] [Server thread/INFO] [minecraft/MinecraftServer]: schematic-catalog-unknown.schem format=sponge_schematic_v2 size_bytes=179 sha256=eadf6e12735f7c0d9dc17cf4e5e857565d45b830c885c5503e9ef5b6d7bd4e96 dimensions=1x1x1 blocks=1 non_air=1 types=1 status=ready
[12:42:28] [Server thread/INFO] [minecraft/MinecraftServer]: schematic-catalog-v3.schem format=sponge_schematic_v3 size_bytes=287 sha256=89e09a474d6da382c76d0b5500dc105b70134d49809546c67ebf402542342fa2 dimensions=2x1x2 blocks=4 non_air=3 types=3 status=ready
[12:42:28] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic files: 3
--- /minecraftaibridge schem search Runtime Test Fixture ---
[12:42:29] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[12:42:29] [Server thread/INFO] [minecraft/MinecraftServer]: schematic-catalog-fixture.schem format=sponge_schematic_v2 size_bytes=285 sha256=3bd9df471d21a7b903a380640cdd8820cce0914b997e788b1b624875745e6781 dimensions=2x1x2 blocks=4 non_air=3 types=3 status=ready
[12:42:29] [Server thread/INFO] [minecraft/MinecraftServer]: schematic-catalog-v3.schem format=sponge_schematic_v3 size_bytes=287 sha256=89e09a474d6da382c76d0b5500dc105b70134d49809546c67ebf402542342fa2 dimensions=2x1x2 blocks=4 non_air=3 types=3 status=ready
[12:42:29] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic files: 2
--- /minecraftaibridge schem search missingmod ---
[12:42:29] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[12:42:29] [Server thread/INFO] [minecraft/MinecraftServer]: schematic-catalog-unknown.schem format=sponge_schematic_v2 size_bytes=179 sha256=eadf6e12735f7c0d9dc17cf4e5e857565d45b830c885c5503e9ef5b6d7bd4e96 dimensions=1x1x1 blocks=1 non_air=1 types=1 status=ready
[12:42:29] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic files: 1
--- /minecraftaibridge schem info schematic-catalog-fixture.schem ---
[12:42:29] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[12:42:29] [Server thread/INFO] [minecraft/MinecraftServer]: schematic-catalog-fixture.schem format=sponge_schematic_v2 size_bytes=285 sha256=3bd9df471d21a7b903a380640cdd8820cce0914b997e788b1b624875745e6781 dimensions=2x1x2 blocks=4 non_air=3 types=3 status=ready
[12:42:29] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic files: 1
--- /minecraftaibridge schem info schematic-catalog-v3.schem ---
[12:42:29] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[12:42:29] [Server thread/INFO] [minecraft/MinecraftServer]: schematic-catalog-v3.schem format=sponge_schematic_v3 size_bytes=287 sha256=89e09a474d6da382c76d0b5500dc105b70134d49809546c67ebf402542342fa2 dimensions=2x1x2 blocks=4 non_air=3 types=3 status=ready
[12:42:29] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic files: 1
--- /minecraftaibridge schem info schematic-catalog-unknown.schem ---
[12:42:30] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[12:42:30] [Server thread/INFO] [minecraft/MinecraftServer]: schematic-catalog-unknown.schem format=sponge_schematic_v2 size_bytes=179 sha256=eadf6e12735f7c0d9dc17cf4e5e857565d45b830c885c5503e9ef5b6d7bd4e96 dimensions=1x1x1 blocks=1 non_air=1 types=1 status=ready
[12:42:30] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic files: 1
--- /minecraftaibridge schem materials schematic-catalog-fixture.schem ---
[12:42:30] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[12:42:30] [Server thread/INFO] [minecraft/MinecraftServer]: Materials for schematic-catalog-fixture.schem (inventory subtraction unavailable: console source):
[12:42:30] [Server thread/INFO] [minecraft/MinecraftServer]: Item minecraft:chest required=1 in_inventory=unavailable missing=unavailable blocks=minecraft:chest[facing=north,type=single,waterlogged=false] x1
[12:42:30] [Server thread/INFO] [minecraft/MinecraftServer]: Item minecraft:stone required=1 in_inventory=unavailable missing=unavailable blocks=minecraft:stone x1
[12:42:30] [Server thread/INFO] [minecraft/MinecraftServer]: Needs attention: minecraft:water[level=0] at 0,0,1 (liquid, no_placement_item).
[12:42:30] [Server thread/INFO] [minecraft/MinecraftServer]: Needs attention: minecraft:chest[facing=north,type=single,waterlogged=false] at 1,0,1 (block_entity).
[12:42:30] [Server thread/INFO] [minecraft/MinecraftServer]: Attention entries=2 block_entities_without_position=0 entities=0
--- /minecraftaibridge schem materials schematic-catalog-v3.schem ---
[12:42:30] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[12:42:30] [Server thread/INFO] [minecraft/MinecraftServer]: Materials for schematic-catalog-v3.schem (inventory subtraction unavailable: console source):
[12:42:30] [Server thread/INFO] [minecraft/MinecraftServer]: Item minecraft:chest required=1 in_inventory=unavailable missing=unavailable blocks=minecraft:chest[facing=north,type=single,waterlogged=false] x1
[12:42:30] [Server thread/INFO] [minecraft/MinecraftServer]: Item minecraft:stone required=1 in_inventory=unavailable missing=unavailable blocks=minecraft:stone x1
[12:42:30] [Server thread/INFO] [minecraft/MinecraftServer]: Needs attention: minecraft:water[level=0] at 0,0,1 (liquid, no_placement_item).
[12:42:30] [Server thread/INFO] [minecraft/MinecraftServer]: Needs attention: minecraft:chest[facing=north,type=single,waterlogged=false] at 1,0,1 (block_entity).
[12:42:30] [Server thread/INFO] [minecraft/MinecraftServer]: Attention entries=2 block_entities_without_position=0 entities=0
--- /minecraftaibridge schem materials schematic-catalog-unknown.schem ---
[12:42:31] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[12:42:31] [Server thread/INFO] [minecraft/MinecraftServer]: Needs attention: materials refused because the server registry is missing 1 block type(s). No materials were calculated. Unknown block page 1 of 1:
[12:42:31] [Server thread/INFO] [minecraft/MinecraftServer]: Needs attention: unknown block missingmod:not_real_block x1.
--- /minecraftaibridge schem materials page 0 schematic-catalog-fixture.schem ---
[12:42:31] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[12:42:31] [Server thread/INFO] [minecraft/MinecraftServer]: Materials for schematic-catalog-fixture.schem (inventory subtraction unavailable: console source):
[12:42:31] [Server thread/INFO] [minecraft/MinecraftServer]: Item minecraft:chest required=1 in_inventory=unavailable missing=unavailable blocks=minecraft:chest[facing=north,type=single,waterlogged=false] x1
[12:42:31] [Server thread/INFO] [minecraft/MinecraftServer]: Item minecraft:stone required=1 in_inventory=unavailable missing=unavailable blocks=minecraft:stone x1
[12:42:31] [Server thread/INFO] [minecraft/MinecraftServer]: Needs attention: minecraft:water[level=0] at 0,0,1 (liquid, no_placement_item).
[12:42:31] [Server thread/INFO] [minecraft/MinecraftServer]: Needs attention: minecraft:chest[facing=north,type=single,waterlogged=false] at 1,0,1 (block_entity).
[12:42:31] [Server thread/INFO] [minecraft/MinecraftServer]: Attention entries=2 block_entities_without_position=0 entities=0
--- /minecraftaibridge schem materials page 0 schematic-catalog-v3.schem ---
[12:42:31] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[12:42:31] [Server thread/INFO] [minecraft/MinecraftServer]: Materials for schematic-catalog-v3.schem (inventory subtraction unavailable: console source):
[12:42:31] [Server thread/INFO] [minecraft/MinecraftServer]: Item minecraft:chest required=1 in_inventory=unavailable missing=unavailable blocks=minecraft:chest[facing=north,type=single,waterlogged=false] x1
[12:42:31] [Server thread/INFO] [minecraft/MinecraftServer]: Item minecraft:stone required=1 in_inventory=unavailable missing=unavailable blocks=minecraft:stone x1
[12:42:31] [Server thread/INFO] [minecraft/MinecraftServer]: Needs attention: minecraft:water[level=0] at 0,0,1 (liquid, no_placement_item).
[12:42:31] [Server thread/INFO] [minecraft/MinecraftServer]: Needs attention: minecraft:chest[facing=north,type=single,waterlogged=false] at 1,0,1 (block_entity).
[12:42:31] [Server thread/INFO] [minecraft/MinecraftServer]: Attention entries=2 block_entities_without_position=0 entities=0
--- /minecraftaibridge schem materials page 0 schematic-catalog-unknown.schem ---
[12:42:31] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[12:42:31] [Server thread/INFO] [minecraft/MinecraftServer]: Needs attention: materials refused because the server registry is missing 1 block type(s). No materials were calculated. Unknown block page 1 of 1:
[12:42:31] [Server thread/INFO] [minecraft/MinecraftServer]: Needs attention: unknown block missingmod:not_real_block x1.
```

Três GameTests passaram em `.\gradlew.bat runGameTestServer`:
`rotatesAndMirrorsFacing`, `rotatesPillarAxisAndKeepsItUnderMirror` e
`preservesStairHalfUnderRotationAndMirror`. Nenhum bloco do mundo dedicado foi
alterado.

### Prévia da Fase B em 2026-11-11

O JAR de build e o JAR instalado em `mods` tinham SHA-256
`DA3CD681B845FDF72411522B44656B0E75DE2591AD864C2E0EB6E1E94CD27BAC`.
Os três comandos abaixo foram executados pelo console no servidor isolado. A
prévia não escreveu blocos; a fixture conhecida reportou dois itens `Needs
attention` e um destino de neve já ocupado, e `--replace` listou a neve que
seria destruída.

```text
--- /minecraftaibridge build plan schematic-catalog-unknown.schem 0 64 0 none none ---
[12:54:56] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[12:54:56] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic build plan preview; no blocks were changed.
[12:54:56] [Server thread/INFO] [minecraft/MinecraftServer]: Plan hash=sha256:af58815e1a62b8cba2c2ee1661cd04c628832a8e0a3abeb975371b8accf3e860 file=schematic-catalog-unknown.schem dimension=minecraft:overworld origin=0,64,0
[12:54:56] [Server thread/INFO] [minecraft/MinecraftServer]: Transform rotation=none mirror=none policy=air_only size=1x1x1 volume=1
[12:54:56] [Server thread/INFO] [minecraft/MinecraftServer]: Preflight=blocked changes=0 unchanged=0 conflicts=0 needs_attention=1
[12:54:56] [Server thread/INFO] [minecraft/MinecraftServer]: New blocks: none
[12:54:56] [Server thread/INFO] [minecraft/MinecraftServer]: Blocks to destroy: none
[12:54:56] [Server thread/INFO] [minecraft/MinecraftServer]: Needs attention: missingmod:not_real_block at 0,0,0 (unknown_block).
--- /minecraftaibridge build plan schematic-catalog-fixture.schem 0 64 0 none none ---
[12:54:56] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[12:54:56] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic build plan preview; no blocks were changed.
[12:54:56] [Server thread/INFO] [minecraft/MinecraftServer]: Plan hash=sha256:05e5ba3bfb84adaf358fe3bb3b89bc74a4278bcc88424f2ad99dd8b394cc002c file=schematic-catalog-fixture.schem dimension=minecraft:overworld origin=0,64,0
[12:54:56] [Server thread/INFO] [minecraft/MinecraftServer]: Transform rotation=none mirror=none policy=air_only size=2x1x2 volume=4
[12:54:56] [Server thread/INFO] [minecraft/MinecraftServer]: Preflight=blocked changes=0 unchanged=0 conflicts=1 needs_attention=2
[12:54:56] [Server thread/INFO] [minecraft/MinecraftServer]: New blocks: none
[12:54:56] [Server thread/INFO] [minecraft/MinecraftServer]: Blocks to destroy: none
[12:54:56] [Server thread/INFO] [minecraft/MinecraftServer]: Conflicting non-air blocks: minecraft:snow x1
[12:54:56] [Server thread/INFO] [minecraft/MinecraftServer]: Conflict: non-air minecraft:snow at 1,64,0; pass --replace to include it in the destruction preview.
[12:54:56] [Server thread/INFO] [minecraft/MinecraftServer]: Needs attention: minecraft:water[level=0] at 0,0,1 (liquid, no_placement_item).
[12:54:56] [Server thread/INFO] [minecraft/MinecraftServer]: Needs attention: minecraft:chest[facing=north,type=single,waterlogged=false] at 1,0,1 (block_entity).
--- /minecraftaibridge build plan schematic-catalog-fixture.schem 0 64 0 none none --replace ---
[12:54:57] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[12:54:57] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic build plan preview; no blocks were changed.
[12:54:57] [Server thread/INFO] [minecraft/MinecraftServer]: Plan hash=sha256:cd23c2030057f790f408add314cb0833626ac0f266529792134066c8d0edc0ab file=schematic-catalog-fixture.schem dimension=minecraft:overworld origin=0,64,0
[12:54:57] [Server thread/INFO] [minecraft/MinecraftServer]: Transform rotation=none mirror=none policy=replace_non_air size=2x1x2 volume=4
[12:54:57] [Server thread/INFO] [minecraft/MinecraftServer]: Preflight=blocked changes=1 unchanged=0 conflicts=0 needs_attention=2
[12:54:57] [Server thread/INFO] [minecraft/MinecraftServer]: New blocks: none
[12:54:57] [Server thread/INFO] [minecraft/MinecraftServer]: Blocks to destroy: minecraft:snow x1
[12:54:57] [Server thread/INFO] [minecraft/MinecraftServer]: Needs attention: minecraft:water[level=0] at 0,0,1 (liquid, no_placement_item).
[12:54:57] [Server thread/INFO] [minecraft/MinecraftServer]: Needs attention: minecraft:chest[facing=north,type=single,waterlogged=false] at 1,0,1 (block_entity).
[12:54:57] [Server thread/INFO] [minecraft/MinecraftServer]: Will destroy minecraft:snow at 1,64,0 and place minecraft:stone.
```

### Fase C — proposta e escrita desativada por padrão

Servidor filho PID `26568`, Java 21.0.12.1, NeoForge 21.1.215; stdin/stdout/
stderr redirecionados; `enable-rcon=false`; encerrou graciosamente com exit
code `0`. O JAR build e instalado em `mods` tem SHA-256
`E0A1FC2AD62C34AE49A5DF849C925D78BB85A8E880E9067A4E648D0FDF9133BB`.
O servidor carregou o mod e registrou `Done`. A configuração server-side
observada foi `allowSchematicBuild=false`,
`allowSchematicBuildWithoutClaims=false`, volume máximo `4096` e `16`
blocos/tick. Essa execução documenta a implementação anterior à remoção do
limite e não representa o comportamento atual.

A saída literal dos comandos enviados em sequência:

```text
--- /minecraftaibridge schem list ---
[13:17:54] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[13:17:54] [Server thread/INFO] [minecraft/MinecraftServer]: schematic-catalog-fixture.schem format=sponge_schematic_v2 size_bytes=285 sha256=3bd9df471d21a7b903a380640cdd8820cce0914b997e788b1b624875745e6781 dimensions=2x1x2 blocks=4 non_air=3 types=3 status=ready
[13:17:54] [Server thread/INFO] [minecraft/MinecraftServer]: schematic-catalog-unknown.schem format=sponge_schematic_v2 size_bytes=179 sha256=eadf6e12735f7c0d9dc17cf4e5e857565d45b830c885c5503e9ef5b6d7bd4e96 dimensions=1x1x1 blocks=1 non_air=1 types=1 status=ready
[13:17:54] [Server thread/INFO] [minecraft/MinecraftServer]: schematic-catalog-v3.schem format=sponge_schematic_v3 size_bytes=287 sha256=89e09a474d6da382c76d0b5500dc105b70134d49809546c67ebf402542342fa2 dimensions=2x1x2 blocks=4 non_air=3 types=3 status=ready
[13:17:54] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic files: 3
--- /minecraftaibridge build plan schematic-catalog-unknown.schem 0 64 0 none none ---
[13:18:17] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[13:18:17] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic build plan preview; no blocks were changed.
[13:18:17] [Server thread/INFO] [minecraft/MinecraftServer]: Plan hash=sha256:af58815e1a62b8cba2c2ee1661cd04c628832a8e0a3abeb975371b8accf3e860 file=schematic-catalog-unknown.schem dimension=minecraft:overworld origin=0,64,0
[13:18:17] [Server thread/INFO] [minecraft/MinecraftServer]: Transform rotation=none mirror=none policy=air_only size=1x1x1 volume=1
[13:18:17] [Server thread/INFO] [minecraft/MinecraftServer]: Preflight=blocked changes=0 unchanged=0 conflicts=0 needs_attention=1
[13:18:17] [Server thread/INFO] [minecraft/MinecraftServer]: New blocks: none
[13:18:17] [Server thread/INFO] [minecraft/MinecraftServer]: Blocks to destroy: none
[13:18:17] [Server thread/INFO] [minecraft/MinecraftServer]: Needs attention: missingmod:not_real_block at 0,0,0 (unknown_block).
--- /minecraftaibridge build plan schematic-catalog-fixture.schem 0 64 0 none none --replace ---
[13:19:07] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[13:19:07] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic build plan preview; no blocks were changed.
[13:19:07] [Server thread/INFO] [minecraft/MinecraftServer]: Plan hash=sha256:cd23c2030057f790f408add314cb0833626ac0f266529792134066c8d0edc0ab file=schematic-catalog-fixture.schem dimension=minecraft:overworld origin=0,64,0
[13:19:07] [Server thread/INFO] [minecraft/MinecraftServer]: Transform rotation=none mirror=none policy=replace_non_air size=2x1x2 volume=4
[13:19:07] [Server thread/INFO] [minecraft/MinecraftServer]: Preflight=blocked changes=1 unchanged=0 conflicts=0 needs_attention=2
[13:19:07] [Server thread/INFO] [minecraft/MinecraftServer]: New blocks: none
[13:19:07] [Server thread/INFO] [minecraft/MinecraftServer]: Blocks to destroy: minecraft:snow x1
[13:19:07] [Server thread/INFO] [minecraft/MinecraftServer]: Needs attention: minecraft:water[level=0] at 0,0,1 (liquid, no_placement_item).
[13:19:07] [Server thread/INFO] [minecraft/MinecraftServer]: Needs attention: minecraft:chest[facing=north,type=single,waterlogged=false] at 1,0,1 (block_entity).
[13:19:07] [Server thread/INFO] [minecraft/MinecraftServer]: Will destroy minecraft:snow at 1,64,0 and place minecraft:stone.
--- /minecraftaibridge build propose milestone1-stone.schem 0 100 0 none none ---
[13:20:21] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic request accepted; results will follow.
[13:20:21] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic build plan preview; no blocks were changed.
[13:20:21] [Server thread/INFO] [minecraft/MinecraftServer]: Plan hash=sha256:b0b6ca2ba8751284a96f43a82a2eb7e9144fa925ea4a12f76cf5ac1b21cac0f9 file=milestone1-stone.schem dimension=minecraft:overworld origin=0,100,0
[13:20:21] [Server thread/INFO] [minecraft/MinecraftServer]: Transform rotation=none mirror=none policy=air_only size=1x1x1 volume=1
[13:20:21] [Server thread/INFO] [minecraft/MinecraftServer]: Preflight=ready changes=1 unchanged=0 conflicts=0 needs_attention=0
[13:20:21] [Server thread/INFO] [minecraft/MinecraftServer]: New blocks: minecraft:stone x1
[13:20:21] [Server thread/INFO] [minecraft/MinecraftServer]: Blocks to destroy: none
[13:20:21] [Server thread/INFO] [minecraft/MinecraftServer]: Needs attention: none.
[13:20:21] [Server thread/INFO] [minecraft/MinecraftServer]: Schematic build refused: schematic_build_disabled
```

Uma fixture v2 sintética de uma pedra foi criada para este comando e removida
após o teste. A proposta passou no preflight, mas a configuração padrão a
recusou antes da aprovação; o mundo dedicado permaneceu sem escrita. Os testes
de aplicação, cancelamento, falha parcial e undo ocorreram no mundo efêmero do
GameTest Server: `13 GAME TESTS COMPLETE`; `All 13 required tests passed`.
O teste não comprova integração com claims nem habilitação de escrita no
servidor dedicado.

## Fase E — ferramentas MCP no servidor dedicado

- JAR instalado em `test-environment\neoforge-1.21.1-21.1.215\mods`;
  SHA-256: `859E0A716186DBDE2512E684165CBB211465F4BBCFB21CDBF12592D94CB72681`.
- Servidor dedicado iniciado como processo filho com stdin/stdout/stderr
  redirecionados; `enable-rcon=false`. PID 26600 terminou graciosamente e as
  portas 25565 e 8765 ficaram livres.
- Resposta do servidor: Minecraft 1.21.1, NeoForge 21.1.215, mod 0.1.0,
  dedicado, zero jogadores.
- `list_schematics`: 3 fixtures sintéticas:
  `schematic-catalog-fixture.schem` (v2, 285 bytes, SHA-256
  `3bd9df471d21a7b903a380640cdd8820cce0914b997e788b1b624875745e6781`),
  `schematic-catalog-unknown.schem` (v2, 179 bytes, SHA-256
  `eadf6e12735f7c0d9dc17cf4e5e857565d45b830c885c5503e9ef5b6d7bd4e96`) e
  `schematic-catalog-v3.schem` (v3, 287 bytes, SHA-256
  `89e09a474d6da382c76d0b5500dc105b70134d49809546c67ebf402542342fa2`).
- `search_schematics("missingmod")` encontrou
  `schematic-catalog-unknown.schem`.
- `get_schematic_info` foi exercitado para v2, v3 e bloco desconhecido.
  `get_schematic_materials` para v2/v3 retornou chest ×1 e stone ×1; água e
  chest foram Needs attention. A fixture desconhecida retornou
  `missingmod:not_real_block` ×1 sem estimativa de material.
- `propose_schematic_build` produziu plano de volume 4, zero conflitos e dois
  itens Needs attention, com hash
  `5df351beadb2ca4fae35400ab9edcc0bf6bd1d4bfcd0eb2cc1dbf506037334b9`;
  resposta final: `proposalId=null`,
  `error=schematic_build_disabled`. Nenhuma proposta foi criada.
- `get_schematic_build_status("0000000000")` retornou
  `error=build_not_found`. Um status MCP positivo de proposta pendente não foi
  verificado, pois `allowSchematicBuild` permaneceu desativada.
- Não foram chamadas ferramentas MCP de aprovação, cancelamento ou undo.
  `world_writes=none`.

Smoke MCP sem mod conectado (saída literal):

```text
> minecraft-ai-bridge@0.1.0 smoke:mcp
> npm --workspace @minecraft-ai-bridge/mcp-server run build && node scripts/smoke-mcp-stdio.mjs

> @minecraft-ai-bridge/mcp-server@0.1.0 build
> tsc -p tsconfig.json

Minecraft bridge WebSocket listening on 127.0.0.1:61678
PASS: stdio MCP lists its tools and reports the absent mod without fake data.
```

### Schematic pessoal explicitamente autorizada — 2026-11-11

Foi copiado `JapaneseTreeNP60.schem` de
`%APPDATA%\.minecraft\schematics` para o servidor de teste. A leitura NBT e
`schem info` confirmaram Sponge v2, 80×60×38 (182400 blocos), 10936 não-ar e
16 tipos. O arquivo tinha 11037 bytes e SHA-256
`5396a308385c122671602c5283a78a25684830eebd605ea2c5d5bc1ac6e024ea`; o mesmo
hash foi confirmado na cópia, e o original permaneceu inalterado.

Com o JAR `859E0A716186DBDE2512E684165CBB211465F4BBCFB21CDBF12592D94CB72681`,
RCON desativado e servidor restrito a loopback, foram executados `schem info`,
`schem materials` e `build plan` na origem `0,64,0`. Materiais reportou
inventário indisponível (console) e 26 entradas Needs attention para
block entities de campfire. O plano foi recusado porque o volume excedia o
limite de 4096 daquela versão; nenhuma proposta ou escrita ocorreu, e nenhum
chunk foi forçado. Servidor filho encerrado normalmente (exit code 0).

Em 2026-12-02, o limite fixo de volume foi removido do código atual. Propostas
agora mostram o volume e exigem que um operador repita a contagem no chat antes
da aprovação. Essa mudança ainda não foi exercitada em um servidor real; ver
`STATUS.md` e os GameTests de planejamento, confirmação e undo.
