# Instalação de desenvolvimento

## Requisitos

- Windows x64.
- Node.js 20 ou superior (o ambiente testado tem Node 24).
- JDK 21 x64 para Minecraft/NeoForge 1.21.1; ModDevGradle pode baixar o
  toolchain se o resolvedor estiver disponível.
- VS Code com suporte a MCP e Minecraft/servidor de desenvolvimento NeoForge.
- Uma cópia de teste/backups antes de carregar mods em mundos existentes.

ATM10 identificado no manifesto instalado: versão 5.4 / Minecraft 1.21.1 /
NeoForge 21.1.215. Confirme as versões ao usar outro build do modpack.

Um servidor dedicado NeoForge limpo, sem ATM10, foi instalado em
`test-environment/neoforge-1.21.1-21.1.215` e o JAR foi copiado para sua pasta
`mods`. A primeira execução gerou `eula.txt` com `eula=false`. Leia e aceite
manualmente a EULA somente se concordar; ela não é aceita automaticamente.
Mantenha mundos de teste separados dos mundos de produção.

## Construir

```powershell
# Execute os comandos a partir da raiz clonada do repositório.
npm install
npm test
npm run build
npm run smoke:mcp
.\gradlew.bat build
```

As configurações de execução do VS Code usam `${workspaceFolder}` para localizar
os argumentos gerados pelo Gradle sem depender do caminho local do clone.

O JAR será criado em `build\libs`. Para o servidor limpo isolado, use
`.\scripts\update-test-server-mod.ps1`; o script recompila, só atualiza quando
a porta do servidor estiver livre e confirma a cópia por SHA-256. Para outras
instâncias, faça backup, encerre o servidor normalmente e copie o JAR atual
para a pasta `mods` antes de reiniciá-lo.

Para desenvolvimento iterativo, use `.\scripts\start-test-server.ps1` para
iniciar o servidor limpo; o script compila e instala o JAR atual antes do
início. Testes no ATM10 e em outros modpacks fazem parte de uma etapa final de
compatibilidade, depois das mudanças funcionais; compilação na instância limpa
não prova compatibilidade com todos os packs.

## Segredo da ponte

Defina `MINECRAFT_BRIDGE_TOKEN` como segredo aleatório com pelo menos 32
caracteres tanto para o MCP server quanto para o processo Minecraft. O
`.vscode/mcp.json` lê `${env:MINECRAFT_BRIDGE_TOKEN}` e usa `${workspaceFolder}`
para localizar o servidor MCP compilado a partir da raiz do workspace. Compile o
servidor antes de iniciar essa configuração. Defina a variável
no ambiente do usuário antes de abrir o VS Code e reinicie completamente o VS
Code e o launcher Minecraft para que ambos herdem o valor. Nunca salve o token
nos arquivos do projeto, no Git ou em capturas.

O backend escuta em `127.0.0.1:8765`. A variável opcional
`MINECRAFT_BRIDGE_PORT` muda a porta do backend; `MINECRAFT_BRIDGE_URL` muda o
endereço que o mod tenta conectar. Nesta versão não há configuração de host
remoto segura; mantenha a ponte no loopback.

Para habilitar `inspect_schematic` no cliente integrado, inicie o mod no
Minecraft uma vez: ele cria `<diretório da instância>/schematics` e anuncia o
caminho ao MCP local pela ponte autenticada. Depois coloque os arquivos nessa
pasta; não é necessário configurar manualmente uma variável. O MCP usa
`MINECRAFT_SCHEMATICS_DIR` como override, se definido. Em servidor dedicado,
configure esse override para uma pasta acessível localmente ao processo MCP; o
servidor dedicado não anuncia nem cria a pasta de schematics do cliente.
A ferramenta aceita apenas nomes de arquivo dentro do diretório escolhido; não
recebe caminhos arbitrários, não baixa arquivos e nunca aplica blocos ao mundo.
Formatos aceitos: `.litematic`, `.schematic`, `.schem` e `.nbt`.

## Teste

Abra o projeto no VS Code e inicie a configuração `minecraft-ai-bridge` pela
tela **Customizations > MCP Servers** do workspace. Inicie somente uma
instância; começar outra pelo comando MCP enquanto a primeira já está ativa
gera conflito `EADDRINUSE` na porta 8765. No Agent mode, habilite as ferramentas
do bridge em **Select Tools**. Com o servidor/mod conectado, `minecraft_status`
retorna estado real mesmo sem jogadores; `get_world_info` mostra dimensões,
horário e clima; `get_player_state` e `get_player_inventory` requerem um jogador
online (e nome quando há mais de um). A consulta de inventário lista itens e
quantidades, sem componentes/NBT; `get_block_state` consulta uma coordenada
explícita sem carregar chunks; `get_player_region` consulta até 75 posições
numa caixa 5×3×5 ao redor do jogador selecionado, também sem carregar chunks.
`get_registry_snapshot` lista conteúdo registrado em páginas limitadas;
`get_recipe_snapshot` consulta ingredientes e resultado de exibição das receitas
ativas no `RecipeManager`, também de forma paginada. `inspect_schematic` retorna
dimensões e contagens de blocos em páginas limitadas sem depender de um mod
Minecraft conectado.
Para pedidos que dependem do estado do jogo, as instruções do workspace
orientam o Copilot a consultar `minecraft_status` e depois chamar somente as
ferramentas necessárias. Isso é acionamento pelo agente, não uma função de
gatilho do protocolo MCP; o servidor precisa estar iniciado e selecionado em
**Select Tools**. Sem mod/servidor ou com token diferente, as ferramentas de
estado do jogo retornam erro explícito, não estado fictício.
`inspect_schematic` só depende do diretório local configurado.
