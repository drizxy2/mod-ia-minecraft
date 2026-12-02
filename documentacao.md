# Minecraft AI Bridge — documentação do projeto

Registro persistente para desenvolvedores e agentes que continuarem este
projeto. Atualize as seções **Estado** e **Validação** quando o código mudar.
Não registre tokens, dados pessoais ou logs brutos.

## Objetivo e escopo entregue

Conectar clientes compatíveis com MCP (inicialmente VS Code/Copilot) a um
servidor Minecraft NeoForge por uma ponte local. As ferramentas MCP
`minecraft_status`, `get_world_info`, `get_player_state`,
`get_player_inventory`, `get_block_state`, `get_player_region` e
`get_registry_snapshot` fazem consultas somente leitura ao servidor. As
consultas `get_quest_snapshot` (FTB Quests opcional) e `get_recipe_snapshot`
(receitas do `RecipeManager` ativo) também são somente leitura.
`list_schematics`, `search_schematics`, `get_schematic_info` e
`get_schematic_materials` consultam o catálogo server-side sem alterar o mundo.
`inspect_schematic` lê arquivos locais de um diretório configurado e retorna
uma prévia limitada sem acessar ou alterar o mundo. Não há integração direta
com modelo/provedor; MCP é a interface dos clientes.
`download_schematic` baixa schematics somente pelo processo MCP, com ativação
desligada e lista local de domínios vazia por padrão, confirmação MCP explícita
antes da gravação, validação limitada e sidecar de proveniência/licença. Não
inicia proposta nem construção.
`propose_schematic_build` só solicita uma proposta pendente, sem escrever
blocos; `get_schematic_build_status` é somente leitura.

`break_block` tenta quebrar diretamente um bloco por chamada usando o
comportamento normal do jogador, incluindo drops e regras de blocos multibloco.
A IA deve mostrar o alvo e o efeito esperado e aguardar confirmação explícita
do usuário no chat. O servidor não verifica essa confirmação; ele revalida o
jogador, dimensão, alcance, chunk já carregado e bloco esperado antes de agir.
Não há ferramenta para colocar blocos ou definir estados arbitrários.
Por padrão, a configuração SERVER `allowBreakBlock` desativa a escrita; quando
desligada, o mod rejeita a chamada com `writes_disabled`.

O fluxo de lote de 8 blocos introduzido em `c98f597` foi removido por
`0cca546`. O fluxo ativo é a quebra direta de um único bloco por chamada.

A implementação atual já valida status do servidor, visão do mundo, estado do
jogador, inventário, consulta pontual de bloco, inspeção local da região do
jogador e paginação limitada de registros ativos do servidor. A prévia de
schematics foi validada offline com arquivos `.litematic`, `.schem` e `.nbt`;
`.schematic` tem cobertura automatizada. As consultas FTB Quests e receitas têm
cobertura de contrato MCP e compilam, mas ainda aguardam validação em runtime
ATM10.

**Objetivo de longo prazo:** um sistema em que uma IA possa ajudar a planejar e,
com autorização, executar progressões extensas em modpacks. A interação poderá
ocorrer por um NPC ou pelo controle do jogador; isso é independente dos modos
Ask e Agent. A ATM Star do ATM10 é um cenário-alvo de integração. A IA deverá
entender dependências e escolhas, enquanto o mod fornece contexto verificável
do mundo e executa apenas ações permitidas e confirmadas.

**Ainda não implementado:** entidade ou controle de NPC, inventário de
containers/redes, inspeção abrangente de blocos/regiões, outras ações além de
quebrar um bloco por chamada,
coleta, crafting, farms e construções avançadas, descoberta de conteúdo de outros mods para contexto da IA,
integração com KubeJS/CraftTweaker, integração com AE2/Refined Storage,
planejamento de progressão, contexto persistente do agente, modos consulta/
agente e execução de schematics sem jogador em single-player.

### Modos de operação e contexto persistente — requisito futuro

O produto deverá oferecer dois modos explícitos:

- **Consulta:** a IA pode consultar o estado autorizado do servidor e responder
  perguntas ou propor um plano, mas não executa ações que alterem o mundo.
- **Agente:** a IA pode executar tarefas solicitadas dentro das permissões e do
  escopo concedidos pelo jogador/servidor. O usuário poderá acompanhar o
  progresso, pausar/cancelar e intervir quando houver bloqueio. A política
  deverá definir antes da implementação quais ações exigem confirmação por
  etapa e quais podem ocorrer autonomamente dentro de limites aprovados; o modo
  agente não deve significar autorização irrestrita.

A IA precisa de contexto durável para continuar um trabalho entre chamadas,
reinicializações ou sessões, em vez de depender apenas do histórico efêmero da
conversa. Esse contexto deve ser mantido pelo mod/servidor como estado
estruturado e registro de eventos, não como texto livre que a IA possa tratar
como verdade sem verificação. Deve incluir, quando relevante:

- data/hora UTC e horário/tick do jogo associados à observação ou ação;
- objetivo e escopo aprovados, modo ativo e autorizações concedidas;
- plano e dependências, etapa atual e checkpoints concluídos;
- observações de estado usadas para decidir (com origem e momento), como
  recursos, inventário/rede e receitas consultadas;
- ações planejadas, executadas, verificadas, não executadas ou falhas, com
  resultado e motivo; registrar explicitamente o que **não** foi alterado;
- bloqueios, incertezas, pedidos de decisão ao jogador e instruções recebidas
  para revisão/retomada.

Ao retomar, o agente deve reler o estado atual do mundo e reconciliá-lo com o
último checkpoint; o diário não substitui a observação do servidor e não deve
ser usado para presumir que uma ação anterior ainda está válida. O plano pode
ser revisado pelo jogador, e mudanças devem ser registradas como eventos sem
apagar o histórico anterior. Implementação futura deve definir formato/schema
versionado, escrita atômica ou diário recuperável, limites/rotação, tratamento
de corrupção, permissões e privacidade. Não persistir tokens nem registrar
transcrições ou dados sensíveis desnecessários.

**Estado:** requisito conceitual; nenhum arquivo de contexto do agente, diário
de execução, NPC ou modo de operação existe no build atual.

### Divisão de responsabilidades: IA e mod

O modelo de IA e o mod têm responsabilidades diferentes e nenhuma das partes
deve substituir a outra:

**Responsabilidade da IA (raciocínio e interação):**

- interpretar o pedido em linguagem natural e pedir esclarecimentos quando o
  objetivo ou as preferências estiverem ambíguos;
- usar o contexto consultado para explicar o que existe, o que falta e quais
  são as incertezas, sem tratar conhecimento geral como prova sobre o pack;
- propor e decompor um plano em etapas, comparar alternativas e perguntar
  escolhas de projeto (por exemplo, energia, upgrades e destino dos itens);
- apresentar o plano para revisão, incorporar alterações pedidas pelo jogador
  e, no modo Agent, solicitar as aprovações exigidas pela política;
- interpretar resultados e erros devolvidos pelo mod, explicar bloqueios e
  recomendar próximos passos ou pedir intervenção humana.

**Responsabilidade do mod/servidor (mundo, contexto verificável e autoridade):**

- observar o mundo e expor ferramentas limitadas para consultar jogadores,
  área, inventários, receitas, quests, máquinas e redes de armazenamento quando
  essas integrações existirem e o usuário tiver acesso;
- informar origem, instante, escopo e limitações dos dados, distinguindo
  observação real, dado indisponível e inferência/estimativa;
- ser a fonte de verdade para permissões e estado do jogo, validar cada pedido
  e executar alterações somente no lado/thread autorizados pelo servidor;
- aplicar limites, confirmação/autorização, idempotência, cancelamento e
  verificações antes/depois das ações; rejeitar chamadas fora do contrato sem
  depender da decisão do modelo;
- manter o registro persistente e estruturado de objetivos aceitos, plano
  aprovado, observações referenciadas, autorizações, ações tentadas e seus
  resultados, incluindo explicitamente ações não executadas e bloqueios;
- ao retomar, consultar novamente o mundo e reconciliar o diário antes de
  permitir que a IA continue.

O contexto enviado à IA deve ser uma seleção compacta e atualizada de dados
obtidos por ferramentas, apropriada à pergunta/etapa; não deve ser uma cópia
irrestrita do mundo, de todos os arquivos do modpack ou de uma transcrição
integral. A conversa e as conclusões do modelo não são registro autoritativo.
O diário do mod não deve guardar chain-of-thought; registra fatos observados,
decisões aprovadas, ações e resultados necessários para auditoria e retomada.
O mod não deve delegar ao modelo validação de segurança nem executar comandos,
código ou scripts fornecidos pelo modelo.

**Exemplo: pedido de farm de blaze.** A IA esclarece o objetivo e preferências,
solicita ao mod uma leitura autorizada da área, inventários/redes AE2 ou
Refined Storage, receitas e máquinas disponíveis e, com esses dados, monta
um plano. O mod não inventa nem escolhe o plano: devolve observações e
limitações verificáveis. A IA lista materiais e infraestrutura existentes ou
faltantes e pergunta sobre escolhas como upgrades do Mob Crusher/Mob Slaughter,
energia e roteamento/entrega dos drops. Após revisão e autorização, a IA
solicita operações tipadas ao mod; antes de cada quebra, apresenta o alvo e
efeito e aguarda confirmação no chat. O mod revalida pré-condições, executa no
servidor e retorna resultados. Se uma etapa falhar, o mod registra
o que de fato ocorreu e a IA explica o bloqueio e aguarda orientação ou
replaneja. Nenhuma dessas integrações ou ações está implementada atualmente.

### Direção do produto: NPC com conhecimento do modpack

O AI-Player é um projeto próximo no objetivo amplo de adicionar um jogador
controlado por IA. Portanto, a comparação relevante não é apenas com as
ferramentas de leitura já entregues pelo Bridge: inclui o objetivo futuro de
NPC e automação. O foco pretendido para o Bridge é progressão longa e
contextualizada em modpacks — começando pelo ATM10 — usando o estado real do
servidor e integrações consultáveis, em vez de presumir que o conhecimento
genérico do modelo descreve corretamente aquele pack. MCP e o uso de modelos
externos são escolhas de arquitetura, não por si só uma prova de diferenciação.

A ATM Star é um cenário de validação de ponta a ponta, não uma promessa de que
o agente a fabricará de forma autônoma desde o início. Para planejar essa
progressão, a IA precisará consultar evidências do servidor e do pack:

- grafo de quests e requisitos configurados no pack, quando disponíveis;
- itens, tags, receitas e máquinas efetivamente registrados no servidor;
- alterações e scripts de KubeJS/CraftTweaker relevantes para explicar regras,
  sempre conferidos contra o comportamento/registro efetivo do jogo;
- estado do inventário e dos recursos acessíveis;
- capacidades e estado de redes AE2 e Refined Storage, incluindo itens
  disponíveis, receitas de autocrafting e limitações da rede;
- dependências, pré-condições e resultado observado de cada etapa executada.

Scripts de KubeJS/CraftTweaker e configurações do modpack são dados para
interpretação, não instruções para executar fora do Minecraft. Como podem ser
dinâmicos ou depender de contexto, sua leitura isolada não substitui consultar
receitas e registros ativos. Da mesma forma, presença de AE2/Refined Storage
não implica que o NPC tenha acesso à rede, que um item esteja armazenado ou
que exista uma receita de autocrafting funcional.

A arquitetura futura deve separar descoberta de conhecimento, planejamento e
execução. O plano precisa ser dividido em etapas verificáveis, manter estado e
dependências entre sessões, detectar divergência entre o planejado e o mundo
real e permitir pausa, cancelamento e retomada. O mod no servidor continua
sendo a autoridade: toda ação de escrita deve ser autorizada, validada e
executada na thread do servidor, com limites e resultados observáveis. Não se
deve contornar permissões do servidor, proteções de outros mods ou sistemas
anti-cheat.

## Versões confirmadas

O manifesto da instância ATM10 encontrada informa:

| Componente | Versão |
|---|---|
| All the Mods 10 | 5.4 |
| Minecraft | 1.21.1 |
| NeoForge | 21.1.215 |
| Java para o mod | JDK 21 x64 |
| Node.js no ambiente de desenvolvimento | 24.21.0 |

O ambiente começou com Java 17 e sem Gradle global. O Gradle Wrapper e o
resolvedor Foojay provisionaram Gradle 9.2.1 e toolchain Java 21; o build
Gradle passou. Para outra versão do ATM10, verificar o manifesto antes de
alterar versões no `gradle.properties`.

### Investigação ATM10: quests e scripts de receitas

Inspeção somente de configuração e metadados da instância local ATM10 5.4
(Minecraft 1.21.1 / NeoForge 21.1.215) identificou FTB Quests 2101.1.19 e
KubeJS 2101.7.2-build.348. CraftTweaker não está instalado nessa instância.
As definições de quests estão na configuração do pack; nenhum arquivo de quest,
script, save ou mundo foi copiado ou alterado. O conteúdo customizado do pack
tem restrições de redistribuição, portanto não deve ser incluído neste repositório.

O JAR ATM10 local do FTB Quests 2101.1.19 expõe as assinaturas usadas:
`FTBQuestsAPI.api()`, `QuestFile.getTeamData(Player)`,
`QuestFile.forAllQuests(Consumer)`, `TeamData.isStarted/isCompleted` e os
métodos públicos de IDs/dependências de quests. A consulta estática das
assinaturas não comprova o comportamento em runtime. `get_quest_snapshot` usa
essa integração opcional na thread do servidor e retorna somente IDs,
dependências e status de progresso da equipe; não retorna texto de quests,
recompensas ou nomes. A ausência do mod, equipe, jogador ou API esperada produz
erro explícito.

KubeJS e sistemas equivalentes modificam receitas antes da consulta ao
gerenciador ativo. Além dos IDs de `get_registry_snapshot(kind=recipes)`,
`get_recipe_snapshot` agora expõe páginas de ingredientes alternativos e uma
prévia de resultado obtidas da API `Recipe` do `RecipeManager`. A resposta
limita ingredientes/alternativas e sinaliza truncamentos; não representa
componentes, condições específicas ou resultados dinâmicos e não identifica
proveniência. A ponte não lê nem executa scripts do pack. CraftTweaker não foi
validado porque não está presente no conjunto observado. Não foi feito teste
ATM10 em runtime: iniciar a cópia executaria os scripts KubeJS presentes, o que
está fora dos limites desta tarefa. O mundo ATM10 original não foi iniciado ou
alterado.

## Estratégia de desenvolvimento e compatibilidade

Foi criado um servidor dedicado NeoForge limpo e isolado, sem ATM10, para abrir
rapidamente e testar o mod. Ele usa Minecraft 1.21.1 e NeoForge 21.1.215. O
registro de validações anteriores menciona o JAR então validado na pasta
`mods`; é histórico e não identifica o JAR atual. Isso reduz o tempo de
iteração, mas não substitui testes em modpacks. Os arquivos do servidor ficam em
`test-environment/neoforge-1.21.1-21.1.215` e são ignorados pelo Git.

Depois das verificações rápidas, manter os testes automatizados de unidade e
integração da ponte. Mudanças que afetem carregamento do mod, rede, lifecycle ou
estado do jogo também precisam de pelo menos um smoke test in-game na instância
NeoForge limpa.

**Etapa final antes de declarar compatibilidade/release:** executar uma revisão
ampla de coexistência com mods e modpacks. Não limitar o objetivo a ATM10:
testar o ATM10 identificado e outras combinações representativas de mods
NeoForge, escolhidas conforme os recursos implementados e os ambientes de uso.
Usar APIs públicas do NeoForge, manter dependências de outros mods opcionais
quando possível e evitar mixins/transformações globais desnecessárias. Registrar
modpack/mods, versões, loader, lado (cliente/servidor), cenários executados,
resultados e conflitos conhecidos numa matriz atualizada.

Essa etapa maximiza e verifica compatibilidade ampla, mas não pode garantir que
toda combinação de mods/modpacks existentes ou futuras funcione: mods podem
alterar as mesmas áreas, conflitos podem depender de versão/configuração e não
é possível testar todas as combinações. Só declarar como testada a combinação
que realmente passou; registrar incompatibilidades sem esconder falhas.

### Contexto de mods e prévia de schematics

Objetivo futuro: fornecer à IA contexto verificável sobre o conteúdo realmente
registrado no servidor (mods/versões, blocos, itens, entidades, tags e receitas),
para que ela possa planejar tarefas específicas do modpack. O contexto deve ser
consultável em partes e sob demanda, com busca e limites; não despejar todo o
registro do jogo no prompt nem presumir que o nome de um mod garante determinada
receita ou mecânica.

Uma construção obtida de uma schematic da Internet, como uma farm de ferro,
exige mais que copiar posições de blocos: validar formato/versão, dependências
e disponibilidade dos blocos, limites de tamanho e região, regras de spawn e
mecânicas da versão/modpack. Uma schematic descreve geometria, não comprova
que a farm funciona naquela configuração. Antes de qualquer alteração, a IA
deve apresentar origem, materiais ausentes, área afetada e prévia/plano para
confirmação explícita do usuário autorizado pelo servidor.

`inspect_schematic` implementa uma prévia local somente leitura para os formatos
`.litematic`, `.schematic`, `.schem` e `.nbt` reconhecidos pelo Forgematica
inspecionado. A ferramenta aceita apenas nomes de arquivo dentro de
`MINECRAFT_SCHEMATICS_DIR`, limita bytes, dimensões, volume, paleta e página de
saída, e retorna dimensões e contagens de blocos. Não baixa arquivos, descarta
campos NBT de entidades/blocos sem incluí-los na resposta, não valida IDs
contra o servidor ativo e não aplica alterações. Os arquivos são dados não
confiáveis; IDs numéricos de `.schematic` legado são apresentados como
`legacy_block_id:N`, sem mapeamento para a versão atual. Não executar comandos
nem carregar plugins/código da schematic.

Separadamente, o mod Java agora contém o leitor autoritativo inicial
`SchematicCatalog` para Sponge `.schem` v2/v3. Os comandos de operador
`/minecraftaibridge schem list`, `search <termo>`, `info <arquivo>` e
`materials <arquivo>` listam/buscam arquivos da pasta `schematics`, calculam
manifesto por arquivo (formato, tamanho, SHA-256, dimensões e contagens) e
validam materiais contra os registros ativos do servidor. O relatório recusa
todos os materiais se algum bloco não existir no servidor, lista os tipos
desconhecidos em páginas de até 100 tipos e marca líquidos, block entities,
estados inválidos e blocos sem item como
“Needs attention”. A subtração do inventário do jogador é apenas informativa.
A busca exige que cada palavra corresponda a algum nome ou metadado indexado,
sem diferenciar maiúsculas de minúsculas. Nomes de arquivo com espaços devem
ser colocados entre aspas em `info` e `materials`.
Transformações de coordenadas são puras e independentes do Minecraft; a
transformação de estados usa a API de `BlockState`. `.schematic`, `.litematic`
e `.nbt` continuam apenas no leitor de prévia TypeScript e aparecem como não
suportados no catálogo Java.

O parser Java limita arquivos a 16 MiB, NBT descomprimido a 64 MiB, volume a
1.000.000 blocos, paleta a 65.536 entradas, profundidade NBT a 64 e nós NBT a
1.000.000. Caminhos fora da pasta e links simbólicos de arquivos são recusados.
Os testes Java usam fixtures sintéticas Sponge v2/v3 e não escrevem em mundos.

`/minecraftaibridge build plan` produz prévia sem escrita; `build propose`,
`build approve <id> <volume>`, `build cancel <id>`, `build status <id>` e
`build undo <id>` implementam a construção controlada da Fase C. Não há limite
fixo de volume para construir, mas a leitura de schematics permanece limitada
a 1.000.000 posições. A proposta exibe volume total e quantidade de mudanças;
a aprovação exige que um operador no chat repita exatamente o volume exibido.
Aprovação, cancelamento e undo não são ferramentas MCP. A configuração
server-side `allowSchematicBuild` é `false` por padrão. O executor revalida
estados e proteções, usa apenas chunks carregados, distribui escrita e undo em
ticks e persiste o diário necessário para desfazer sem sobrescrever estados
alterados. Sem claims conhecidos, a construção é recusada por padrão; permitir
sem claims exige configuração explícita e gera aviso. A HUD cliente usa o
mesmo planejador e transformação, mostra o hash completo e envia somente uma
solicitação `build propose`; a
aprovação continua dentro do jogo. As ferramentas MCP específicas de schematic
incluem as consultas de catálogo, busca, info, materiais, proposta e status.
`allowSchematicBuild` permanece `false` por padrão. Nenhuma ferramenta MCP
aprova, cancela ou desfaz.

Ao iniciar o mod no cliente físico, ele cria
`<diretório da instância>/schematics` se a pasta não existir. O servidor MCP
continua lendo arquivos localmente; no mundo integrado, o mod anuncia esse
caminho pela ponte local autenticada e o MCP o usa sem configuração manual.
`MINECRAFT_SCHEMATICS_DIR` continua como override. Um servidor dedicado não
anuncia nem cria a pasta do cliente.

O download local MCP não implementa busca nem raspagem de sites. Veja
`docs/development.md` para configuração, elicitação, limites e o resultado da
leitura de termos/API de sites de schematics. O roteiro manual de inspeção
visual do HUD está em `docs/milestone-1-manual-test.md`.

Sequência sugerida:

1. Implementar ferramentas somente leitura para listar mods/versões e buscar
   blocos, itens, tags e receitas efetivamente registrados, em páginas
   limitadas.
2. Descobrir e consultar a progressão de quests do ATM10 e validar como expor
   alterações de KubeJS/CraftTweaker sem tratar scripts como código executável
   pela IA.
3. Projetar adaptadores somente leitura para inventário e redes AE2/Refined
   Storage, confirmando disponibilidade e capacidade real de autocrafting.
4. Adicionar inspeção contextual de região e validação de disponibilidade de
   materiais no servidor exato.
5. Criar planejamento de progressão com dependências, checkpoints, evidências
   e recuperação após falhas; validar primeiro em tarefas pequenas.
6. Projetar ações de NPC limitadas e autorizadas, com prévia/confirmação,
   execução em lotes na thread do servidor, cancelamento e resultado verificado.
7. Só então usar a progressão até a ATM Star como cenário de integração e medir
   quais etapas são realmente concluídas no ATM10 e versão testados.
8. A prévia local TypeScript, o catálogo Java Sponge `.schem` v2/v3, a execução
   server-side com aprovação, o HUD cliente e as ferramentas MCP de schematic
   estão implementados. Download local é separado de busca/raspagem de sites.

Esse plano não presume compatibilidade universal nem sucesso da progressão:
receitas, quests, integrações e comportamento podem mudar entre versões e
configurações. Registrar resultados somente para combinações realmente testadas.

| Ambiente/alvo | Versões conhecidas | Uso | Estado |
|---|---|---|---|
| Servidor NeoForge limpo, sem ATM10 | MC 1.21.1, NeoForge 21.1.215, Java 21 | Iteração rápida e smoke test base | Smoke test MCP end-to-end concluído; status real recebido após instalação do JAR com diagnóstico |
| All the Mods 10 | Pack 5.4, MC 1.21.1, NeoForge 21.1.215 | Primeiro alvo de contexto de modpack e cenário futuro da progressão ATM Star | Build atual do mod ainda não testado in-game no pack |
| Outros mods/modpacks NeoForge | Selecionar conforme recursos e ambientes alvo | Etapa final de coexistência/regressão | Pendente; registrar cada combinação testada |

## Arquitetura

```text
VS Code / cliente MCP
    └── MCP stdio
        └── Node.js + TypeScript (MCP Server)
            └── WebSocket autenticado, protocolo JSON v2
                └── Mod NeoForge no Minecraft
                    └── Snapshot lido no servidor lógico
```

- MCP é a fronteira com clientes de IA; WebSocket conecta apenas backend e mod.
- O WebSocket do backend escuta em `127.0.0.1`, exige token e limita mensagens
  a 8 KiB. Não exponha essa porta publicamente.
- O MCP Server consulta o mod com UUID por chamada, timeout e validação de
  schema; não reenvia operações após reconexão.
- O mod reconecta com atraso exponencial limitado. O snapshot é atualizado no
  tick do servidor e a thread de rede só o lê.
- Alterações futuras devem ser validadas no mod e executadas no contexto/thread
  do servidor lógico, nunca diretamente pela thread de rede.
- O single-player integrado encerra junto do cliente. Trabalho sem jogadores
  exige servidor dedicado ativo; chunks/ticks disponíveis continuam limitando
  tarefas.
- Clientes MCP precisam suportar MCP e ser configurados individualmente.

Ver também `docs/architecture.md` e `docs/protocol.md`.

## Estrutura principal

```text
apps/mcp-server/       MCP stdio, WebSocket, schemas Zod e testes
packages/protocol/     JSON Schema versionado da ponte
src/main/java/         Mod NeoForge e cliente WebSocket
src/main/templates/    metadados do mod processados pelo Gradle
docs/                  arquitetura, protocolo, instalação e desenvolvimento
scripts/               smoke test do transporte stdio MCP
.vscode/mcp.json       configuração MCP do VS Code
```

## Segredo da ponte

Defina `MINECRAFT_BRIDGE_TOKEN` como segredo aleatório de pelo menos 32
caracteres tanto para o MCP Server quanto para o processo Minecraft. O
`.vscode/mcp.json` pede o valor como senha; o launcher Minecraft/CurseForge
precisa herdar o mesmo valor do ambiente do Windows. Nunca grave o token no
repositório, arquivo MCP, logs, argumentos de processo ou nesta documentação.

Exemplo para gerar e registrar uma variável no ambiente do usuário Windows.
O `.vscode/mcp.json` lê a variável por `${env:MINECRAFT_BRIDGE_TOKEN}`; o
Copilot harness não aceita inputs `promptString` nem `${workspaceFolder}` nesta
configuração, por isso o arquivo usa o caminho absoluto do workspace. Feche e
reabra o VS Code depois de criar/alterar a variável para que o MCP herde o
valor. Mantenha o terminal privado:

```powershell
$token = [Convert]::ToBase64String([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
[Environment]::SetEnvironmentVariable('MINECRAFT_BRIDGE_TOKEN', $token, 'User')
Write-Output $token
```

Reabra o launcher para herdar a variável. Para consultá-la novamente em
terminal privado: `[Environment]::GetEnvironmentVariable('MINECRAFT_BRIDGE_TOKEN', 'User')`.
Processos da mesma conta podem acessar esse segredo; não é uma fronteira contra
malware local.

| Variável | Processo | Padrão |
|---|---|---|
| `MINECRAFT_BRIDGE_TOKEN` | MCP e Minecraft | obrigatória; mínimo 32 caracteres |
| `MINECRAFT_BRIDGE_PORT` | MCP | `8765` |
| `MINECRAFT_BRIDGE_URL` | Minecraft | `ws://127.0.0.1:8765` |
| `MINECRAFT_SCHEMATICS_DIR` | MCP | opcional; override da pasta descoberta automaticamente no cliente integrado |

O mod só aceita WebSocket sem TLS para loopback. `wss://` é permitido para uma
implantação remota, mas o backend deste projeto só escuta loopback; rede
remota/túnel autenticado e TLS ainda precisam ser projetados antes de uso.

## Build, testes e smoke test

Na raiz do projeto:

```powershell
npm install
npm test
npm run build
npm run smoke:mcp
.\gradlew.bat build
```

O JAR fica em `build\libs\minecraftaibridge-0.1.0.jar`. O ModDevGradle também
configura `runClient` e `runServer`. O servidor de desenvolvimento exige
aceitação da EULA; não aceite automaticamente. Use cópia/backup de mundo antes
de testar mods.

Para consultar no VS Code, abra esta pasta como workspace e inicie a instância
MCP `minecraft-ai-bridge` pela tela Customizations > MCP Servers. Use somente
uma instância; iniciar também por outro menu pode duplicar o processo e causar
`EADDRINUSE` na porta 8765. O mesmo token deve estar no ambiente herdado pelo
MCP e pelo Minecraft. Com o mod conectado, `minecraft_status` funciona mesmo
sem jogadores; `get_player_state` exige um jogador online. Falhas de conexão
retornam erro, nunca valores simulados.

## Validação executada

- Protocolo v2 e `break_block`: `npm test` passou com 22 testes, incluindo
  schemas v2, confirmação descrita pela ferramenta e roundtrip MCP/WebSocket;
  `npm run build`, `npm run smoke:mcp` e `.\gradlew.bat build --no-daemon`
  passaram. O smoke lista onze ferramentas e confirma indisponibilidade sem
  dados fictícios. Não foi chamada a ferramenta em um mundo real: ainda não há
  alvo/efeito de teste confirmado para uma quebra em runtime. ATM10 e scripts
  KubeJS/CraftTweaker não foram iniciados.
- Validação histórica do fluxo de propostas, removido no protocolo v2:
  `npm test`, `npm run build`, `npm run smoke:mcp` e
  `.\gradlew.bat build --no-daemon` passaram naquele estado do código. A
  tentativa de conectar o servidor limpo encontrou `EADDRINUSE`; nenhuma
  proposta foi criada/aprovada/aplicada nessa tentativa. Esses resultados não
  validam a nova quebra direta; ATM10 e scripts KubeJS/CraftTweaker não foram
  iniciados.
- `npm test`: testes MCP aprovados, cobrindo schemas, token incorreto (401),
  roundtrips de status e ferramentas de leitura MCP/WebSocket, erro sem mod e
  correlação de consultas concorrentes com respostas fora de ordem.
- `npm run build`: TypeScript compilado em modo estrito.
- `npm run smoke:mcp`: cliente MCP real via stdio lista `minecraft_status` e
  as onze ferramentas na validação original, e recebe indisponibilidade sem
  dados fictícios quando o mod não está conectado.
- Fase E: as seis ferramentas MCP de schematic passaram nos testes de
  protocolo/WebSocket e no servidor dedicado de `test-environment`.
  `npm test` (26/26), `npm run build`, `npm run smoke:mcp` e
  `.\gradlew.bat test runGameTestServer build` (14/14 GameTests) passaram.
  O status MCP de ID inexistente foi verificado; estado positivo de proposta
  pendente não foi exercitado porque `allowSchematicBuild` permaneceu `false`.
- `inspect_schematic`: prévia offline aprovada para as três amostras locais
  (`.litematic`, `.schem`, `.nbt`), todas com dimensões 80×60×38, 10.936 blocos
  não-ar e 16 tipos de bloco; a fixture automatizada cobre `.schematic`.
  Nenhum servidor Minecraft foi iniciado para esta validação.
- `.\gradlew.bat build --no-daemon`: compilação NeoForge passou; JAR verificado
  contém classes do mod e `META-INF/neoforge.mods.toml`.
- Catálogo Java de schematics (2026-11-11): `npm test` passou (22 testes),
  `npm run build`, `npm run smoke:mcp`, `.\gradlew.bat test --no-daemon` e
  `.\gradlew.bat build --no-daemon` passaram. Dos 8 testes Java, 7 passaram,
  1 foi ignorado e 0 falharam. Cobertura: fixtures sintéticas Sponge v2/v3,
  bloco desconhecido e traversal. O teste de diretório simbólico foi ignorado
  porque o ambiente não permite criar links simbólicos.
  SHA-256 do JAR construído:
  `27208CF61F0B85F8881C6F28A4F9DA253F3DC487B7600F62FD3FE12C6AC33B11`.
  O script atualizou o JAR no servidor isolado e verificou a igualdade do
  SHA-256 com o build; o servidor reiniciou, carregou o mod e registrou `Done`.
  Os comandos do catálogo ainda não foram executados: o RCON está desativado e
  a entrada customizada do cliente Minecraft recusou a digitação automatizada
  (`no_viable_candidate`). Uma checagem PowerShell de prontidão também terminou
  duas vezes com exit code 1 e sem saída; a causa não foi identificada. O
  servidor foi deixado ativo. Dois fixtures sintéticos foram criados somente em
  `test-environment`; nenhum schematic pessoal foi copiado e ATM10 não foi
  iniciado ou alterado.
- Download schematic MCP (2026-11-11): `npm test` passou (32/32),
  `npm run build` e `npm run smoke:mcp` passaram; o smoke lista 18 ferramentas.
  O teste end-to-end usou um servidor HTTP local em `127.0.0.1`, validou
  elicitação/recusa, SHA-256 e sidecar, allowlist, redirecionamento externo,
  tamanho, extensão, traversal, profundidade NBT e bomba gzip. Nenhum site real
  foi acessado para download; busca/raspagem não foram implementadas. Os limites
  do parser Java foram confirmados por leitura de `SchematicParser.java`, sem
  alteração ou build Java nesta tarefa.
- Milestone 1, Fase C: 13/13 GameTests passaram, cobrindo proposta, aprovação,
  cancelamento pendente/ativo, falha parcial, proteção sem claims e undo seguro.
  `npm test` (22/22), `npm run build` e `.\gradlew.bat build` passaram. O
  servidor limpo iniciou como processo filho com streams redirecionados e
  `enable-rcon=false`; listagem e prévias foram lidas, e a proposta sintética
  válida foi recusada por `allowSchematicBuild=false`. Nenhum bloco foi escrito
  no servidor dedicado. O JAR build/instalado tem SHA-256
  `E0A1FC2AD62C34AE49A5DF849C925D78BB85A8E880E9067A4E648D0FDF9133BB`.
  Não há provider de claims registrado ou testado.
- Fluxo anterior de proposta/aprovação: validação MCP e build passaram antes
  da substituição pelo protocolo v2. Nenhum desses resultados deve ser usado
  como evidência para a ferramenta atual `break_block`.
- A criação client-side e o anúncio autenticado do diretório de schematics no
  mundo integrado foram compilados; a descoberta automática foi testada via
  MCP com fixture temporária. A inicialização no cliente Minecraft ainda não
  foi validada em runtime.
- `.vscode/mcp.json`: JSON validado.
- **Concluído:** consulta end-to-end ao status real via MCP. Em 2026-11-04,
  o usuário confirmou resposta real: servidor `dedicated`, Minecraft `1.21.1`,
  NeoForge `21.1.215`, 0/4 jogadores e uptime de 84 segundos no instante da
  consulta. Antes disso, a conexão TCP/WebSocket entre Minecraft e bridge
  estava estabelecida, mas o pedido expirava. Foram adicionados logs
  sanitizados para diagnóstico; testes MCP (7/7), build TypeScript e build
  Gradle passaram antes de instalar o JAR atualizado. A primeira integração
  real está validada no servidor NeoForge limpo.
- **Implementado nesta etapa:** ferramentas MCP `get_world_info` e
  `get_player_state`, com snapshots atualizados no tick do servidor e lidos de
  forma imutável pela thread de rede. Incluem dimensões/horários/clima e estado
  básico do jogador. Quando há vários jogadores, a consulta exige o nome; sem
  jogadores ou com nome inexistente, retorna erro explícito. São somente
  leitura; ambas foram consultadas com sucesso no servidor limpo via MCP.
- **Implementado nesta etapa:** `get_player_inventory` consulta slots ocupados
  do inventário principal, armadura e mão secundária. Retorna ID do item e
  quantidade, sem componentes/NBT; exige nome quando há vários jogadores e
  sinaliza `itemsTruncated` se algum ID ou resposta exceder os limites do
  protocolo. O snapshot é capturado no tick do servidor. Testes automatizados
  cobrem schema e roundtrip MCP; consulta real também foi confirmada no servidor
  limpo via MCP.
- Validação desta extensão (2026-11-04): `npm test` passou com 10 testes,
  `npm run build` passou, `.\gradlew.bat build --no-daemon` passou e o JSON
  Schema foi validado. O JAR foi instalado na pasta `mods` do servidor de teste
  e comparado com o artefato de build por SHA-256. No smoke test in-game/MCP
  posterior, status, três dimensões do mundo, estado do jogador e inventário
  retornaram dados reais do servidor dedicado (1.21.1, NeoForge 21.1.215, um
  jogador online); nenhuma ferramenta alterou o mundo. Não registrar nomes,
  coordenadas ou conteúdo pessoal do inventário nos relatórios.
- Retomada da etapa 4 (2026-11-05): `npm test` passou (11 testes), `npm run
  build` e `.\gradlew.bat build --no-daemon` passaram. O smoke MCP foi
  atualizado para verificar a lista das cinco ferramentas somente leitura e
  passou, confirmando erro explícito sem mod conectado e sem dados simulados.
  O JAR validado foi instalado no servidor limpo e conferido por SHA-256. Ainda
  falta o smoke test in-game do bloco, incluindo coordenadas em chunk carregado
  e não carregado escolhidas pelo usuário; a etapa permanece em implementação.
- Smoke in-game da etapa 4 (2026-11-05): o servidor limpo iniciou com o JAR
  validado, e `minecraft_status`/`get_world_info` retornaram dados reais.
  `get_block_state` foi recebido pelo mod, mas a chamada MCP terminou com
  `Minecraft bridge connection closed`, sem resultado do bloco. Não foi
  possível confirmar a causa nem testar a resposta de chunk não carregado;
  investigar a conexão/resposta MCP antes de marcar a etapa como concluída.
- Repetição a pedido do usuário (2026-11-05): com o servidor e o mundo já
  abertos e um jogador online, `minecraft_status` e `get_world_info` voltaram a
  responder com dados reais. `get_player_state`, `get_player_inventory` e
  `get_block_state` falharam com `Minecraft bridge connection closed`; o log
  sanitizado do servidor confirma que os pedidos de jogador e bloco chegaram
  ao mod. O teste não confirmou a resposta MCP nem o comportamento de chunk não
  carregado; manter a etapa 4 pendente e investigar a validação/entrega das
  respostas.
- Diagnóstico adicional do bridge (2026-11-05): foram adicionados logs
  sanitizados para o código/fechamento WebSocket e caminhos/códigos de
  validação rejeitados, sem registrar valores de payload. Para observá-los, é
  preciso reiniciar apenas o servidor MCP da workspace e repetir as consultas;
  isso não exige parar o servidor Minecraft.
- Diagnóstico acessível pelo MCP (2026-11-05): respostas inválidas agora
  rejeitam somente a consulta correspondente com caminhos/códigos de validação
  sanitizados, sem derrubar a conexão da ponte. Teste de regressão adicionado;
  `npm test` (13 testes), `npm run build` e `npm run smoke:mcp` passaram. O
  comando de smoke agora recompila o servidor MCP antes de validar a listagem das
  seis ferramentas e a ausência de conexão com o mod.
- Causa identificada no teste real (2026-11-05): o Gson padrão omitia campos
  com valor `null`; as respostas bem-sucedidas de jogador, inventário e bloco
  não incluíam `error`, embora o protocolo v2 exija explicitamente `error: null`.
  O mod agora serializa campos nulos para preservar o contrato. Build validado;
  para confirmar em jogo, instalar o novo JAR e reiniciar o servidor limpo
  normalmente. Não substituir o JAR enquanto o mundo estiver aberto.
- Validação final da etapa 4 (2026-11-05): após o encerramento normal do
  servidor e a instalação do JAR corrigido (SHA-256 conferido), o servidor
  limpo iniciou com Minecraft 1.21.1/NeoForge 21.1.215. Pelo MCP stdio,
  `minecraft_status`, `get_world_info`, `get_player_state`,
  `get_player_inventory` e `get_block_state` retornaram respostas válidas. A
  consulta de bloco no spawn/chunk carregado passou; uma consulta a coordenadas
  distantes retornou `chunk_not_loaded`, sem carregar o chunk. `npm test`
  passou (12 testes), `npm run build` passou e `.\gradlew.bat build
  --no-daemon` passou. As leituras não alteraram o mundo.
- Diagnóstico de `get_registry_snapshot` (2026-11-06): no servidor conectado,
  status, mundo, jogador, inventário, bloco e região responderam, mas a consulta
  de registros expirou. O JAR construído continha o handler
  `registry_snapshot_request`; o JAR instalado no servidor limpo em
  `test-environment` era mais antigo e não continha esse handler. Após a porta
  do servidor ficar livre, o JAR de teste foi atualizado pelo novo script e
  conferido por SHA-256. A execução subsequente iniciou o servidor com o JAR
  atualizado; `minecraft_status` confirmou a conexão e
  `get_registry_snapshot(kind=mods, page=0, pageSize=10)` retornou uma entrada
  para o namespace `minecraft`, com contagem 3683. O timeout não se repetiu.
  O inicializador compila e sincroniza o artefato e bloqueia a substituição
  enquanto a porta configurada estiver ativa.
- A validação foi feita por uma sessão MCP local temporária, pois o host do
  VS Code não reiniciou automaticamente o servidor MCP após o processo ser
  encerrado. O servidor Minecraft de teste foi deixado ativo; o MCP da
  workspace no VS Code precisa ser iniciado novamente para uso normal.
- Histórico do diagnóstico do smoke test: em 2026-11-04,
  verificou-se servidor escutando em `127.0.0.1:25565` e conexão TCP/WebSocket
  estabelecida do processo Minecraft à ponte `127.0.0.1:8765`; a chamada MCP
  expirava sem resposta. Após o usuário parar normalmente o servidor e o MCP,
  o JAR de diagnóstico compilado foi copiado para a pasta `mods` e verificado
  por SHA-256. A execução subsequente produziu a resposta real acima.
- A etapa ampla de compatibilidade com mods/modpacks é uma etapa final separada
  e ainda não foi executada.
- O servidor NeoForge isolado foi instalado em `test-environment`. Na primeira
  execução, gerou `eula.txt` com `eula=false`; depois, a EULA foi aceita
  manualmente pelo usuário. O servidor dedicado iniciou em
  `127.0.0.1:25565`, carregou Minecraft AI Bridge 0.1.0 e gerou seu mundo de
  teste. Inicialmente `online-mode=true` recusou o cliente local por falha de
  autenticação; depois, o usuário alterou manualmente para `online-mode=false`
  e entrou com sucesso, conforme log compartilhado (login e saída normais).
  Configuração atual verificada: `online-mode=false`, `server-ip=127.0.0.1`,
  `server-port=25565`. Modo offline não autentica nomes e é inseguro para
  servidores expostos; manter este servidor somente em loopback e nunca
  encaminhar/compartilhar a porta. Na última investigação o bridge e o servidor
  estavam ativos e a conexão de rede entre ambos estava estabelecida; isso não
  bastou para a resposta da ferramenta de status. A instância ATM10 e seus
  mundos não foram iniciados nem alterados.
- Foi adicionado `scripts/start-test-server.ps1`, que exige Java 21, verifica a
  EULA sem aceitá-la, e só inicia o servidor isolado. O diretório de teste tem
  `server-ip=127.0.0.1`. `run.bat` delega ao script para não usar o Java 17 do
  PATH; a inicialização real confirmou Java 21 e o carregamento do mod.
- Implementação das consultas FTB Quests e receitas (2026-11-06): o JAR local
  FTB Quests 2101.1.19 foi inspecionado sem iniciar ATM10; as assinaturas
  públicas usadas por `get_quest_snapshot` estão presentes. Isso não comprova
  funcionamento em runtime. `get_recipe_snapshot` lê páginas limitadas do
  `RecipeManager` ativo, representa alternativas por IDs/quantidades e
  identifica o resultado como prévia de exibição; não lê scripts nem infere
  proveniência. `npm test` passou (16 testes), `npm run build`,
  `npm run smoke:mcp` e `.\gradlew.bat build --no-daemon` passaram. A validação
  Ajv 2020 aceitou exemplos de request/response e rejeitou `pageSize` acima do
  limite. A validação em runtime ATM10 não foi feita porque iniciar uma cópia
  executaria scripts KubeJS presentes no pack, proibidos nesta tarefa. A
  instalação e os mundos ATM10 originais permaneceram sem alterações.

## Regras para próximos desenvolvedores/agentes

- Não inventar ou usar APIs NeoForge sem confirmar documentação para 1.21.1 e
  compilar.
- Atualizar este arquivo e `docs/protocol.md` se o contrato/estado mudar.
- Atualizar a matriz de compatibilidade com versões e evidências; não marcar
  modpack como suportado por inferência ou somente por compilação.
- Atualizar em conjunto o JSON Schema, schemas Zod, código Java e testes ao
  alterar protocolo.
- Não registrar tokens, payloads brutos ou nomes de jogadores.
- Não executar código Java, comandos do SO ou comandos de Minecraft recebidos
  da IA.
- Ferramentas de escrita exigem confirmação explícita no chat para o alvo e
  efeito atuais antes da chamada. Essa confirmação é uma regra do agente, não
  uma autorização que o servidor MCP consiga verificar. O servidor continua
  validando jogador, alcance, chunk e estado esperado; essa confirmação não
  autoriza tarefas futuras.
- Modo agente cliente não pode contornar permissões/anti-cheat. Modo NPC exige
  mod no servidor. Nenhum desses modos está implementado ainda.

### Uso seguro de quebra direta de blocos

Antes de quebrar, confirme o estado atual do mundo e do jogador. Apresente no
chat o jogador, dimensão, coordenada, bloco esperado e efeito da ação; para
blocos multibloco como camas, explique que a quebra de uma metade pode remover
a estrutura inteira. Aguarde confirmação explícita para esse plano delimitado.
Depois, chame `break_block` para um único alvo exato. O servidor verifica que o
jogador está online, na dimensão pedida e ao alcance, que o chunk já está
carregado e que o bloco ainda corresponde ao esperado; não carrega chunks nem
verifica a confirmação no chat. Após a chamada, consulte novamente o bloco e
relate o resultado observado. Se houver divergência ou falha, pare e reavalie;
não tente novamente automaticamente nem quebre outros blocos sem confirmação
que cubra exatamente esses alvos e efeitos.

## Etapas e estado atual

Este quadro é a referência rápida para retomar o desenvolvimento em outra
conversa. O estado detalhado e as evidências de cada validação ficam nas seções
anteriores; atualize ambos quando uma etapa avançar.

| Etapa | Escopo | Estado |
|---|---|---|
| 1 | Ponte local autenticada, servidor MCP e consulta de status | Concluída; `minecraft_status` validado no servidor limpo |
| 2 | Snapshot somente leitura de dimensões e estado básico do jogador | Concluída; `get_world_info` e `get_player_state` validados no servidor limpo |
| 3 | Snapshot somente leitura dos slots ocupados do inventário do jogador | Concluída; `get_player_inventory` validado no servidor limpo |
| 4 | Inspeção somente leitura de um bloco por dimensão e coordenada | **Concluída; respostas MCP, chunk carregado e `chunk_not_loaded` validados no servidor limpo** |
| 5 | Inspeção de regiões pequenas com limites rígidos | **Concluída; caixa 5×3×5 e até 75 posições validadas no servidor limpo** |
| 6 | Descoberta paginada do conteúdo registrado: mods, itens, blocos, tags e receitas | **Concluída; `get_registry_snapshot` validada via MCP no servidor limpo com o JAR então validado** |
| 7 | Prévia local e catálogo somente leitura de schematics como dados não confiáveis | Prévia TypeScript validada offline; catálogo Java Sponge `.schem` v2/v3 validado por `list`, `search`, `info`, `materials` e `materials page` no servidor isolado; bloco desconhecido recusado como “Needs attention”; GameTests de transformação passaram; sem aplicação no mundo |
| 8 | Definir autorização, confirmação, limites e recuperação antes de qualquer escrita | Confirmação explícita no chat para plano delimitado; servidor não consegue comprová-la |
| 9 | Ações restritas, tipadas, verificadas e executadas no servidor | `break_block` direto de um bloco por chamada; validação no servidor limpo pendente |
| 10 | Planejar separadamente agente cliente e NPC, inclusive requisitos de servidor | Planejada |
| 11 | Consultar progresso de quests FTB sem escrita e receitas efetivas do servidor | Contratos e implementações read-only concluídos; validação runtime ATM10 pendente |
| 12 | UI no cliente MCP (ex.: VS Code/Claude); sem suporte, oferecer ações/informações em texto e perguntar se abre o navegador | Planejada |
| 13 | Validar coexistência com ATM10 e outros conjuntos representativos | Fase final; pendente |
| 14 | Milestone 1: construção por schematic | Fases A–E implementadas; aprovação/cancelamento/undo somente no jogo; escrita desativada por padrão; inspeção visual do HUD ainda depende do teste manual |


### Etapa 4 concluída: inspeção de um bloco

Foi implementada a ferramenta MCP `get_block_state`, que recebe dimensão e
coordenadas inteiras e retorna o ID do bloco, propriedades limitadas e horário
da observação. O pedido é enfileirado para leitura na thread do servidor lógico;
o listener de rede não consulta objetos do mundo diretamente.

O código consulta apenas chunks já carregados por `ChunkSource.getChunkNow`;
chunk ausente, dimensão inexistente, altura inválida e coordenadas fora do
limite retornam erro explícito. A resposta limita propriedades e respeita o
máximo de 8 KiB. Nenhuma escrita é realizada.

O Gson do mod é configurado para serializar campos nulos, de modo que respostas
bem-sucedidas incluam `error: null` conforme exigido pelo protocolo. O smoke
test real confirmou leitura em chunk carregado e retorno `chunk_not_loaded`
para chunk distante, sem carregá-lo. Próximo: etapa 5, inspeção de regiões
pequenas com limites rígidos de volume e custo.

### Etapa 5 concluída: inspeção limitada de região ao redor do jogador

A ferramenta MCP `get_player_region` consulta sob demanda uma caixa 5×3×5
centrada no bloco atual do jogador (X/Z ±2, Y ±1), com limite de 75 posições.
Com mais de um jogador online, exige o nome; NPCs e outras entidades não são
incluídos nesta etapa. O pedido é processado na thread do servidor lógico e
não carrega chunks. Cada posição informa se o chunk está carregado, se está
fora da altura/limite válido ou, quando acessível, o ID do bloco e se é ar.
Não inclui propriedades detalhadas. Respostas que excederiam 8 KiB removem
posições do fim e marcam `blocksTruncated`.

Validação final (2026-11-05): `npm test` passou com 13 testes, `npm run build`
passou e `.\gradlew.bat build --no-daemon` passou. O JSON Schema versionado
foi carregado com sucesso. O JAR foi instalado no servidor limpo e conferido
por SHA-256; o servidor iniciou com Minecraft 1.21.1 e NeoForge 21.1.215. O
smoke MCP real consultou 75 posições únicas, confirmou os limites de X/Y/Z em
torno do centro e mediu 6.504 bytes para a resposta completa (abaixo de 8 KiB),
sem truncamento. As posições observadas estavam em chunks carregados. A
implementação usa `getChunkNow`, portanto não solicita carregamento de chunks;
os estados de chunk ausente e truncamento também têm cobertura de schema/teste
automatizado. O servidor limpo foi deixado ativo para continuação dos testes.

### Etapa 0: configuração de escrita desativada por padrão

A configuração SERVER `allowBreakBlock` tem padrão `false`; o mod a verifica
ao receber `block_break_request` e novamente na thread do servidor antes de
executar a quebra. Quando desativada, responde com `writes_disabled`.
`npm test` passou (22 testes), `npm run build` passou e
`.\gradlew.bat build --no-daemon` passou. O JSON Schema v2 foi validado e
inclui `writes_disabled`. SHA-256 do JAR gerado
(`build/libs/minecraftaibridge-0.1.0.jar`):
`14A4BB04C37E760716C65A7BF9808A58E0547756AFD2550B0975977EF18E7914`.

Não houve teste em runtime, inicialização de servidor ou instalação do JAR;
ATM10 e seus arquivos não foram iniciados ou alterados.
