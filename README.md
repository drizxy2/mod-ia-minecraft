# Minecraft AI Bridge

Base para conectar clientes compatíveis com MCP ao estado real de um
servidor Minecraft com o mod NeoForge. As ferramentas de consulta são
`minecraft_status`, `get_world_info`, `get_player_state`,
`get_player_inventory`, `get_block_state`, `get_player_region` e
`get_registry_snapshot`, além das consultas `get_quest_snapshot` e
`get_recipe_snapshot`. `inspect_schematic` faz prévia local de schematics.
As consultas server-side `list_schematics`, `search_schematics`,
`get_schematic_info` e `get_schematic_materials` são MCP somente leitura.
`download_schematic` pode salvar `.schem`, `.litematic` e `.nbt` na pasta local
`schematics/downloads`, mas fica desativada por padrão e exige domínios HTTPS
permitidos e confirmação explícita; não cria planos nem altera o mundo.
`propose_schematic_build` apenas solicita uma proposta pendente — nunca
escreve blocos — e `get_schematic_build_status` é somente leitura; aprovação,
cancelamento e undo continuam exclusivamente dentro do jogo.
No servidor, o catálogo Java oferece `/minecraftaibridge schem list`,
`search`, `info` e `materials`, todos somente leitura; o leitor autoritativo
inicial suporta Sponge `.schem` v2/v3. A prévia TypeScript continua separada e
mantém os demais formatos.
`break_block` quebra um bloco por chamada usando a ação normal do jogador,
incluindo drops e comportamento de blocos multibloco como camas. Antes da
chamada, a IA deve apresentar alvo e efeito e aguardar confirmação explícita do
usuário no chat; o servidor não consegue verificar essa confirmação. O servidor
revalida jogador, dimensão, alcance, chunk carregado e bloco esperado. Isso não
movimenta o jogador. A única construção é por um plano de schematic aprovado
por operador dentro do jogo, com hash, limites e undo protegido; a configuração
SERVER `allowSchematicBuild` é `false` por padrão e, sem integração de claims,
a escrita é recusada por padrão. O MCP não pode aprovar, cancelar ou desfazer
essas operações. A configuração SERVER `allowBreakBlock` também é `false` por
padrão; quando desativada, o mod rejeita a chamada com `writes_disabled`.

Ao iniciar no cliente físico, o mod cria `<diretório da instância>/schematics`;
no mundo integrado o MCP descobre essa pasta pela ponte local autenticada.
`MINECRAFT_SCHEMATICS_DIR` segue disponível como override.

O conjunto validado cobre status do servidor, mundo, estado do jogador,
inventário, bloco isolado, região do jogador e snapshot paginado de registros
ativos do servidor. As ferramentas MCP de schematic passaram nos testes
automatizados; as seis ferramentas de catálogo/construção também foram
exercitadas no servidor dedicado isolado. O download foi testado contra um
servidor HTTP local sintético, sem acessar sites reais. A proposta foi recusada
porque a escrita estava desativada, e não houve proposta pendente para validar
um status positivo. A prévia offline foi exercitada com arquivos `.litematic`,
`.schem` e `.nbt`; `.schematic` tem cobertura automatizada. As consultas de
quests e receitas ainda não foram validadas em runtime no ATM10.

Leia [documentacao.md](documentacao.md) para versões, segurança, configuração,
estado de implementação e próximos passos.

O desenvolvimento rápido usa um servidor NeoForge 1.21.1/21.1.215 limpo e
isolado em `test-environment`; a primeira inicialização exige aceite manual da
EULA. Veja [docs/clean-server-test.md](docs/clean-server-test.md). A etapa final
validará coexistência com ATM10 e outros conjuntos representativos; não se pode
garantir compatibilidade universal com combinações não testadas.

Versões identificadas na instalação ATM10 analisada: pack 5.4, Minecraft 1.21.1
e NeoForge 21.1.215. O servidor limpo iniciou e carregou o mod; uma entrada de
cliente local foi confirmada com `online-mode=false` somente para esse servidor
de teste, limitado a loopback. O smoke test MCP ainda depende da configuração
do token compartilhado. A instância ATM10 não foi alterada.

O objetivo futuro é uma IA que possa planejar e, quando autorizado, executar
tarefas complexas em modpacks (por exemplo, uma farm de blaze ou a progressão
Até a ATM Star no ATM10). A IA interpreta pedidos, pergunta preferências e
propõe planos; o mod consulta o estado real, valida permissões e executa apenas
operações permitidas, mantendo um diário verificável. A forma de atuação (NPC
ou controle do jogador) é independente do nível de autonomia (Ask/Consulta ou
Agent/Agente). NPC, controle do jogador, planejamento complexo e persistência
de contexto continuam fora do escopo; o Milestone 1 implementa construção
limitada por schematic com aprovação no jogo. Veja [documentacao.md](documentacao.md) para a divisão de
responsabilidades e o fluxo conceitual.
