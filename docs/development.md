# Desenvolvimento e validação

## Comandos

```powershell
npm install
npm test
npm run build
npm run smoke:mcp
.\gradlew.bat build
.\gradlew.bat runServer
.\gradlew.bat runClient
```

`npm run smoke:mcp` compila o servidor MCP e verifica a listagem das doze
ferramentas (dez de consulta e duas de proposta/estado de alteração de blocos);
também confirma que o MCP retorna indisponibilidade explícita quando o mod não
está conectado. O smoke test não aprova nem executa alterações no mundo.

Ao orientar uma ação de blocos, leia primeiro todas as posições-alvo e planeje
um lote coeso de até oito mudanças. Apresente os estados observados, destinos e
efeito pretendido antes de solicitar aprovação do ID exato pelo operador no
Minecraft. Para ações maiores, cada lote requer aprovação independente e nova
leitura do mundo antes da próxima etapa. Após aprovação, consulte o status e
releia as posições afetadas; não presuma sucesso nem aprove em nome do operador.
Não há controle automático do jogador.

`inspect_schematic` é uma leitura local independente da conexão com Minecraft.
Ao iniciar o mod no cliente físico, ele cria `<diretório da instância>/schematics`
se necessário. No mundo integrado, o caminho é descoberto pelo MCP no handshake
autenticado, sem variável adicional; `MINECRAFT_SCHEMATICS_DIR` permanece como
override. A ferramenta recebe somente o nome do arquivo. Servidor dedicado não
anuncia a pasta do cliente. Testes do parser usam arquivos temporários e nunca
iniciam nem modificam mundos Minecraft.

`runServer` usa um diretório de execução de desenvolvimento e pode exigir
aceitação da EULA. Não automatize aceite para uma instalação de produção.

## Ciclo rápido e compatibilidade

- Use o servidor NeoForge limpo, sem ATM10, em
  `test-environment/neoforge-1.21.1-21.1.215` para iteração rápida. A EULA
  ainda precisa ser aceita manualmente pelo usuário.
- Inicie esse servidor com `.\scripts\start-test-server.ps1`; o script requer
  Java 21, compila e instala o JAR atual na pasta `mods`, e recusa iniciar se a
  EULA não estiver aceita. A atualização do JAR é interrompida se a porta
  configurada do servidor já estiver em uso; encerre o servidor normalmente
  antes de atualizá-lo.
- Para compilar/atualizar o JAR sem iniciar o servidor, execute
  `.\scripts\update-test-server-mod.ps1`. O script verifica o SHA-256 do JAR
  instalado após a cópia.
- Execute testes automatizados sempre. Para alterações de carregamento,
  lifecycle, rede ou estado do jogo, faça também smoke test in-game na cópia
  limpa quando estiver pronta.
- `inspect_schematic` suporta `.litematic`, `.schematic`, `.schem` e `.nbt` com
  limites de tamanho, volume e saída. Validar o parser com fixtures offline;
  não é necessário iniciar um servidor para a prévia somente leitura. IDs do
  formato legado `.schematic` são apresentados como `legacy_block_id:N`, sem
  conversão ou validação contra o registro da versão atual.
- A consulta de quests é uma integração opcional com FTB Quests. Valide-a em
  uma cópia isolada do pack/servidor, nunca iniciando ou alterando o mundo ATM10
  do usuário. O build da integração não comprova compatibilidade em runtime.
- `get_recipe_snapshot` lê somente o `RecipeManager` ativo na thread do servidor.
  Não inicie um pack para validar a consulta se isso executar scripts KubeJS ou
  CraftTweaker proibidos para a tarefa; registre separadamente qualquer teste
  limitado a build ou contrato MCP.
- Esses testes não substituem a etapa final de compatibilidade. Antes de
  declarar release compatível, testar ambientes NeoForge representativos,
  incluindo o ATM10 identificado e outros conjuntos de mods relevantes.
- Na matriz de compatibilidade registre nome do pack/conjunto, versões de
  Minecraft, NeoForge e mods relevantes, configuração, lado cliente/servidor,
  cenário, resultado e conflito conhecido. Não registrar combinações como
  compatíveis apenas porque compilam.
- Projetar para coexistência usando APIs públicas e evitando hooks globais
  invasivos. Nenhuma combinação não testada deve ser anunciada como garantida;
  compatibilidade universal não pode ser verificada em todos os packs e versões.

## Regras

- Atualize `documentacao.md` e `docs/protocol.md` quando contratos ou estado
  implementado mudarem.
- Não declare uma API do NeoForge existente sem confirmar documentação da
  versão alvo e compilar o mod.
- Não faça chamadas de rede bloqueantes no thread de tick do servidor.
- Toda leitura do estado de jogo deve produzir snapshot no contexto seguro do
  servidor; toda escrita atual/futura deve ser validada no servidor.
- O fluxo atual de blocos aceita no máximo oito mudanças por proposta, não
  carrega chunks, começa desabilitado, exige habilitação explícita no servidor
  e aprovação do lote por operador; desabilitar escrita cancela propostas
  pendentes, e novas propostas expiram. As pré-condições são verificadas
  novamente imediatamente antes da execução. Atualizações de vizinhança podem
  afetar blocos adjacentes; proteções de claims de outros mods não são
  verificadas. Não valide essa escrita no ATM10 nem em qualquer mundo com
  dados do usuário. Antes de pedir aprovação, consulte e explique os estados
  atuais e destinos de todas as posições. Após a aprovação, consulte status e
  estados novamente. Não aplique uma proposta ao mundo de teste sem autorização
  explícita para o efeito específico.
- Testes automatizados não devem escrever em mundos reais nem executar comandos
  do sistema.
- Não registre tokens, payloads brutos ou nomes de jogadores.
- Ao alterar protocolo, atualize conjuntamente schema JSON, schemas Zod, lado
  Java, documentação e testes.

## Estado de validação

Consulte a tabela **Estado** em `documentacao.md`. Build e testes precisam ser
executados no ambiente que contém os arquivos atuais; não inferir sucesso a
partir da criação do projeto.
