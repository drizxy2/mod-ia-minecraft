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

Use um fixture sintético criado para testes em
`test-environment/neoforge-1.21.1-21.1.215/schematics`; não copie arquivos da
pasta pessoal de schematics. Depois de confirmar que o servidor está parado,
atualize o JAR pelo script documentado, inicie o servidor limpo e execute no
console:

```text
/minecraftaibridge schem list
/minecraftaibridge schem search Runtime Test Fixture
/minecraftaibridge schem info schematic-catalog-fixture.schem
/minecraftaibridge schem materials schematic-catalog-fixture.schem
/minecraftaibridge schem materials schematic-catalog-unknown.schem
```

Confirme o manifesto (formato, tamanho, SHA-256, dimensões e contagens), a
busca por metadados, a recusa/listagem do ID ausente na fixture
`schematic-catalog-unknown.schem` e os avisos “Needs attention” para block
entities e líquidos na fixture conhecida. Esses comandos não alteram o mundo.
Registre a saída literal e compare o SHA-256 do JAR instalado com o artefato
de build. Não inicie ATM10 nem substitua o JAR enquanto qualquer servidor
estiver usando a pasta `mods`.
