# Arquitetura

## Componentes

- **Cliente MCP:** processo como VS Code que envia chamadas MCP por stdio.
- **MCP server:** Node.js/TypeScript com SDK MCP oficial; valida o protocolo e
  traduz `minecraft_status` para uma solicitação ao mod.
- **Ponte WebSocket:** canal local autenticado que escuta somente em loopback.
- **Mod NeoForge:** inicia/conecta o WebSocket no ciclo de vida do servidor e
  responde usando um snapshot atualizado no tick do servidor.
- O MCP expõe consultas de status, mundo, jogador, inventário, bloco, região,
  registros e, quando FTB Quests está disponível, progresso de quests. Dimensões,
  jogadores e slots ocupados do inventário são copiados para snapshots
  imutáveis no tick; o listener WebSocket não consulta entidades, níveis ou
  inventários diretamente.
- `inspect_schematic` é uma leitura local separada da ponte: lê somente um
  arquivo cujo nome esteja dentro de `MINECRAFT_SCHEMATICS_DIR`, analisa os
  formatos `.litematic`, `.schematic`, `.schem` e `.nbt` com limites rígidos e
  retorna dimensões e contagens paginadas. Descarta campos NBT de entidades/
  blocos sem incluí-los na resposta, não baixa arquivos e não altera o mundo.
- `download_schematic` é uma escrita local do processo MCP, não do mod: começa
  desativada, usa uma lista local e exata de domínios HTTPS, limita o tamanho e
  redirecionamentos, valida a schematic com o parser limitado e exige
  elicitação MCP antes de criar arquivo e sidecar sem sobrescrita. Não cria
  plano nem escreve no mundo.
- O `SchematicCatalog` Java é o leitor autoritativo inicial para Sponge
  `.schem` v2/v3. Os comandos de operador `schem list`, `search`, `info` e
  `materials` leem arquivos de `<diretório do servidor>/schematics`, calculam
  manifesto/SHA-256, validam blocos contra os registros ativos e apenas
  estimam materiais após subtrair o inventário como informação. Coordenadas e
  estados têm transformações separadas; nenhuma dessas operações aplica a
  schematic nem escreve no mundo. Outros formatos são catalogados como não
  suportados pelo leitor Java, sem dimensões ou contagens.
- No início do mod no cliente físico, a pasta `<diretório da instância>/schematics`
  é criada caso ainda não exista. No servidor integrado, o caminho dessa pasta
  é anunciado no handshake local autenticado e o MCP o usa para
  `inspect_schematic` quando `MINECRAFT_SCHEMATICS_DIR` não está definido.
  Servidores dedicados não anunciam um caminho de cliente; o override continua
  disponível para configurar manualmente uma pasta local ao MCP.
- `get_player_state` seleciona um jogador pelo nome. O nome pode ser omitido
  apenas quando há um único jogador online; vários jogadores exigem seleção
  explícita e ausência de jogadores/nome não encontrado retornam erro.
- `get_player_inventory` segue a mesma seleção e retorna somente ID de registro,
  quantidade e slot; não expõe componentes/NBT nem inventários de containers.
- `get_block_state` recebe dimensão e coordenadas explícitas, enfileira a
  consulta na thread do servidor e usa somente chunks já carregados; nunca
  carrega chunks para satisfazer a leitura.
- `get_player_region` seleciona um jogador online e consulta na thread do
  servidor uma caixa 5×3×5 (até 75 blocos) em torno de sua posição atual. Cada
  resultado é serializado antes de responder; chunks ausentes são marcados sem
  carregá-los e respostas acima de 8 KiB são truncadas explicitamente.
- `get_quest_snapshot` usa a API pública opcional do FTB Quests na thread do
  servidor. Seleciona um jogador online, consulta o progresso compartilhado da
  equipe sem criar dados e retorna páginas limitadas de IDs, dependências e
  estado de conclusão. Não retorna títulos, descrições, recompensas ou nomes
  de jogadores; ausência de FTB Quests e APIs incompatíveis são erros explícitos.
- `get_recipe_snapshot` consulta na thread do servidor páginas limitadas das
  receitas presentes no `RecipeManager` ativo. Expõe alternativas de itens por
  ID/quantidade e o resultado de exibição da receita; truncamentos e erros são
  explícitos. Componentes de itens, condições específicas de receitas e saídas
  calculadas dinamicamente não são representados.
- `break_block` tenta quebrar um único bloco usando o comportamento normal do
  jogador. Antes de agir, o mod valida jogador online, dimensão, alcance,
  coordenadas/altura, chunk já carregado e bloco ID esperado; não carrega chunks.
  A chamada roda na thread do servidor e retorna os IDs antes/depois. A
  confirmação exigida ocorre no chat e não pode ser verificada pelo mod.
  Quebrar uma metade de uma cama pode remover toda a estrutura e produzir seus
  efeitos normais. Isso não implementa NPC, controle do jogador ou aplicação
  de schematics.

## Responsabilidade sobre o mundo

O servidor lógico é autoridade sobre jogo, entidades e estado. No cliente
integrado, há servidor lógico dentro do cliente; em multiplayer há servidor
físico remoto. O código de rede só lê snapshots seguros e não modifica o mundo
diretamente. O único fluxo de escrita atual é a quebra direta de um bloco:
a solicitação externa é enfileirada para o servidor lógico, validada novamente
pelo mod e executada via modo de jogo do jogador. O mod não autentica a
confirmação na conversa e não permite colocar blocos ou definir estados
arbitrariamente. A única exceção é `apply_schematic_plan`, executada no
servidor e limitada a um plano tipado cujo hash foi aprovado uma vez por
operador dentro do jogo; exige `allowSchematicBuild` (padrão `false`), valida
novamente estados, chunks carregados e proteções, aplica limites por tick e
mantém diário de estado anterior para desfazer sem sobrescrever alterações
concorrentes. Nenhuma chamada externa pode invocar `setBlock` fora desse
executor.

Para conteúdo de outros mods, a fonte de verdade é o registro e o
`RecipeManager` do servidor ativo, consultados por ferramentas paginadas e
limitadas. A ferramenta de receitas descreve apenas ingredientes expostos pela
API `Recipe` e o resultado de exibição; não garante semântica completa de
receitas customizadas ou resultados dinâmicos. Não inferir proveniência nem
disponibilidade/mecânica apenas pelo nome do mod e não enviar o registro inteiro
ao modelo.

O objetivo de longo prazo é um NPC controlado por IA capaz de realizar
progressões complexas em modpacks, usando a ATM Star do ATM10 como cenário-alvo.
Isso exige contexto verificável sobre quests, receitas alteradas por
KubeJS/CraftTweaker e inventários/redes de autocrafting AE2/Refined Storage.
O registro ativo e o estado observado devem prevalecer sobre memória do modelo.
Scripts de KubeJS/CraftTweaker são código do pack não confiável: não são lidos
nem executados pela ponte. Mudanças efetivas podem aparecer no gerenciador
ativo, mas a API consultada não identifica qual script originou uma alteração.

Essa capacidade deve ser separada em descoberta de contexto, planejamento de
etapas e execução autorizada pelo servidor. O planejador precisa acompanhar
dependências e resultados, retomar após falhas e parar quando o estado observado
divergir do esperado. Ações futuras continuam sujeitas às permissões do
servidor, limites por operação e execução na thread do servidor lógico. A meta
da ATM Star é um benchmark futuro, não uma capacidade atual nem uma garantia de
autonomia ou compatibilidade.

## Modos de operação e estado durável do agente

O desenho futuro prevê um modo **Consulta**, que lê apenas o estado autorizado e
responde/projeta planos sem alterar o mundo, e um modo **Agente**, que executa
uma tarefa no escopo e sob as permissões concedidas. O modo Agente não equivale
a autorização irrestrita: política de confirmação por etapa, limites de ação,
pausa, cancelamento e intervenção do jogador precisam ser definidos antes de
habilitar escrita.

NPC versus controle do jogador é uma dimensão independente de Ask versus Agent:
a primeira escolhe como a IA interage com o mundo; a segunda define se ela
apenas consulta/planeja ou também pode solicitar execução de ações autorizadas.
No client-side, controle do jogador não pode contornar autoridade, permissões
ou proteções do servidor. Um NPC que altera o mundo em multiplayer precisa ser
executado e autorizado no servidor.

### Fronteira entre IA e mod

A IA é responsável por interpretar objetivos, pedir esclarecimentos, raciocinar
com o contexto retornado, propor/decompor planos, perguntar preferências,
incorporar revisões e explicar resultados ou bloqueios. Suas propostas são
intenções não confiáveis, nunca comandos executáveis ou autorização.

O mod/servidor é responsável por observar o estado real, fornecer ferramentas
de consulta com escopo e limitações explícitos, decidir permissões, validar
novamente cada operação e executar alterações autorizadas na thread do servidor
lógico. Também verifica pré/pós-condições, aplica limites e cancelamento e
retorna resultados observáveis. A validação de segurança não pode depender do
modelo; o mod não executa código, scripts ou comandos produzidos pela IA.

O contexto fornecido ao modelo é montado sob demanda a partir de consultas
limitadas e recentes (por exemplo, área selecionada, itens acessíveis na rede,
receitas e infraestrutura), com origem e horário. Dados indisponíveis não são
substituídos por suposições. O modelo não recebe uma cópia ilimitada do mundo
nem precisa da transcrição integral para planejar.

O servidor deve manter um contexto estruturado e durável do trabalho, separado
da conversa com o modelo. Um diário de eventos registra horário UTC e tempo do
jogo, objetivo/escopo e autorizações, observações com origem, plano/checkpoints,
ações tentadas e resultados verificados, alterações efetuadas e não efetuadas,
falhas/bloqueios e decisões do jogador. Ao retomar, o agente reconcilia esse
registro com uma nova leitura do mundo; registro antigo não prova o estado atual.
O histórico deve ser versionado e recuperável, com limites e controles de
privacidade. Tokens e transcrições desnecessárias não pertencem a esse contexto.
O diário registra evidências, aprovações, ações e resultados, não chain-of-thought
nem alegações do modelo como fatos.

### Exemplo conceitual de fluxo de tarefa

Para um pedido de construir uma farm de blaze, a IA esclarece requisitos e
solicita consultas autorizadas da área, inventários/redes AE2 ou Refined
Storage, receitas e máquinas disponíveis. O mod retorna observações com
escopo, origem e limitações; a IA identifica o que existe/falta e pergunta
decisões como upgrades do Mob Crusher/Mob Slaughter, fonte de energia e destino
dos itens. Após revisão e autorização, a IA pede operações tipadas; o mod
revalida e executa no servidor, verificando o resultado. Falhas e bloqueios são
registrados pelo mod e explicados pela IA, que aguarda orientação ou apresenta
um plano revisado. Este é um fluxo-alvo, não uma capacidade implementada.

Schematics locais são dados não confiáveis: a prévia MCP limita tamanho
comprimido/descomprimido, volume, profundidade e quantidade de tipos de bloco;
rejeita caminhos fora do diretório configurado e ignora dados de entidades/
blocos sem incluí-los na resposta. A prévia não valida disponibilidade contra
um registro ativo e não aplica alterações. Downloads externos e qualquer
aplicação futura precisam de validação contra o registro do servidor, aprovação
explícita, permissões e cancelamento. Nunca executar código vindo de arquivos
ou URLs.

Uma instalação de mod somente no cliente não deve tentar contornar autorização
ou proteções do servidor. Um modo futuro de NPC exige que o mod esteja instalado
no servidor. Execução sem jogador depende de servidor dedicado ativo e de
chunks/ticks disponíveis.

## Fluxo de status

1. O mod recebe `ServerStartedEvent`, captura o primeiro snapshot e inicia a
   conexão WebSocket com reconexão exponencial limitada.
2. O backend valida o Bearer token e espera `server_hello` versão 2.
3. `minecraft_status` gera UUID e envia `status_request`.
4. O mod responde com `status_response` e o snapshot observado no servidor.
5. O backend valida schema e correlação, então retorna conteúdo estruturado MCP.
6. Timeout, desconexão, ausência do mod ou resposta inválida geram erro explícito.

## Limites de confiança

- MCP stdio é local ao cliente MCP; o WebSocket é local à máquina nesta versão.
- Credenciais são fornecidas via ambiente/entrada do VS Code e não pertencem ao
  código versionado.
- Mensagens têm limite de 8 KiB, versão explícita e schema estrito.
- Não há endpoint remoto; não se deve expor a porta ou usar `ws://` pela rede.
- Nenhum comando de sistema, código Java ou string de comando é parte do protocolo.
