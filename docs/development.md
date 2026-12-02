# Desenvolvimento e validação

## Comandos

```powershell
npm install
npm test
npm run build
npm run smoke:mcp
.\gradlew.bat test
.\gradlew.bat build
.\gradlew.bat runGameTestServer
.\gradlew.bat runServer
.\gradlew.bat runClient
```

`npm run smoke:mcp` compila o servidor MCP e verifica a listagem das dezoito
ferramentas. Ele também confirma que o MCP retorna indisponibilidade explícita
quando o mod não está conectado. O smoke test não chama ferramentas de escrita,
não baixa arquivos e não altera o mundo.

Antes de uma quebra, leia o estado atual do jogador e do bloco, explique no
chat o jogador, dimensão, coordenada, bloco e efeito esperado e aguarde a
confirmação explícita do usuário para esse plano. Só então chame `break_block`
para um único alvo; o servidor não consegue verificar que a confirmação no
chat ocorreu. O servidor revalida jogador, dimensão, alcance, chunk carregado e
bloco esperado, e usa a ação normal de quebra (incluindo drops e comportamento
multibloco). Depois, releia o bloco e reporte o resultado observado. Não há
controle automático do jogador nem execução de comandos/scripts.

`inspect_schematic` é uma leitura local independente da conexão com Minecraft.
Ao iniciar o mod no cliente físico, ele cria `<diretório da instância>/schematics`
se necessário. No mundo integrado, o caminho é descoberto pelo MCP no handshake
autenticado, sem variável adicional; `MINECRAFT_SCHEMATICS_DIR` permanece como
override. A ferramenta recebe somente o nome do arquivo. Servidor dedicado não
anuncia a pasta do cliente. Testes do parser TypeScript usam arquivos
temporários e nunca iniciam nem modificam mundos Minecraft.

O catálogo Java autoritativo inicial lê Sponge `.schem` v2/v3 da pasta
`<diretório do servidor>/schematics`. `/minecraftaibridge schem list`,
`search <termo>`, `info <arquivo>` e `materials <arquivo>` são comandos de
operador somente leitura. A validação de materiais usa os registros do servidor
ativo; IDs de blocos ausentes recusam o relatório inteiro e são listados
(em páginas de até 100 tipos via `materials page <página> <arquivo>`).
A busca exige que cada palavra do termo corresponda a algum nome ou metadado
indexado, sem diferenciar maiúsculas de minúsculas. Use aspas para nomes de
arquivo com espaços nos comandos `info` e `materials`.
Líquidos, block entities, blocos sem item de colocação e estados inválidos
aparecem como “Needs attention”. A subtração do inventário é apenas
informativa. `.schematic`, `.litematic` e
`.nbt` continuam disponíveis somente na prévia TypeScript e são marcados como
não suportados pelo catálogo Java.

`download_schematic(url)` grava `.schem`, `.litematic` ou `.nbt` em
`<pasta de schematics>/downloads/` e um sidecar JSON com URL, data, SHA-256,
tamanho e nota de licença. A ferramenta é desativada por padrão e não oferece
nenhuma operação MCP para alterar sua configuração:

| Variável local do processo MCP | Padrão | Regra |
|---|---|---|
| `MINECRAFT_SCHEMATIC_DOWNLOAD_ENABLED` | `false` | Só habilita com valor `true` |
| `MINECRAFT_SCHEMATIC_DOWNLOAD_ALLOWED_DOMAINS` | vazia | Domínios exatos separados por vírgula; sem curingas |
| `MINECRAFT_SCHEMATIC_DOWNLOAD_MAX_BYTES` | `16777216` | Limite positivo de bytes, no máximo 16 MiB |

A lista deve ser configurada pelo operador fora das ferramentas do agente. Só
URLs HTTPS e domínios exatamente permitidos são aceitos; redirecionamentos são
seguidos manualmente por até três etapas e cada destino é revalidado. O corpo
é limitado em streaming mesmo sem `Content-Length`. Para calcular o hash e
validar o formato, o MCP grava o conteúdo limitado em um diretório temporário,
remove-o e então solicita elicitação explícita com URL, domínio, bytes,
SHA-256, nome e nota de licença. Sem suporte de elicitação, em caso de recusa
ou sem confirmação positiva, nenhum arquivo é gravado em
`schematics/downloads`. Após aprovação, arquivo e sidecar são criados sem
sobrescrever arquivos existentes. O download nunca cria proposta de construção
nem escreve no mundo. Testes usam uma exceção interna não exposta ao MCP para
servir fixtures em `127.0.0.1` por HTTP; o runtime normal continua exigindo
HTTPS. Valores de query com nomes indicativos de token/segredo e fragmentos
são ocultados na confirmação e no sidecar.

A busca e raspagem de sites de schematics não foram implementadas. Em 2026-11-11,
os termos oficiais de [Minecraft-Schematics.com](https://www.minecraft-schematics.com/terms/)
(revisão de 2013) dizem que as schematics têm copyright de seus autores e que
quem envia precisa deter os direitos. A [FAQ oficial](https://www.minecraft-schematics.com/help/)
diz que é necessária conta para baixar; os links externos enviados ao site
devem ser HTTPS e diretos, sem redirecionamento. Não encontramos API oficial
(`/api/` respondeu 404) nem autorização explícita para raspagem; isso não concede
licença geral de reutilização dos arquivos.

Para [Planet Minecraft](https://www.planetminecraft.com/), as tentativas de ler
as páginas de termos/API foram bloqueadas com HTTP 403. Não foi possível
determinar se existe API oficial, regra de raspagem ou licença dos arquivos.
Em [GrabCraft](https://www.grabcraft.com/), o
[`robots.txt`](https://www.grabcraft.com/robots.txt) só exclui URLs de busca
`?q=`; isso não é autorização para reutilizar conteúdo. Não localizamos termos
de uso nem API oficial, e as licenças das plantas/arquivos individuais não
foram verificadas.

No [Abfielder](https://abfielder.com/), a página inicial e o sitemap mostram um
catálogo com itens da comunidade e da loja; a [FAQ oficial](https://abfielder.com/faqs)
descreve downloads de `.litematic`/`.schematic` e ressalta que versões podem não
ser testadas/atualizadas. Não confirmamos termos de uso, política de API ou
licenças dos arquivos; `/terms` e `/api` não estavam disponíveis. Para Planet
Minecraft, GrabCraft e Abfielder, não presumimos permissão de raspagem/API nem
licença dos arquivos. Nenhuma integração será feita sem permissão explícita
verificável. Licenças individuais devem ser verificadas pelo usuário e
registradas na nota do sidecar.

O leitor Java verificado em `SchematicParser.java` impõe 16 MiB de arquivo
comprimido, 64 MiB descomprimidos, profundidade NBT 64 e até 1.000.000 nós,
equivalentes aos limites aplicados pelo leitor TypeScript durante a validação
do download. O Java só suporta Sponge `.schem`; não há leitor Java para
`.litematic` nem `.nbt`, portanto esses dois formatos ficam apenas armazenados e
inspecionáveis localmente pelo TypeScript, sem suporte de construção pelo mod.

O MCP oferece `list_schematics`, `search_schematics`, `get_schematic_info` e
`get_schematic_materials` para consultas server-side limitadas e somente
leitura. `propose_schematic_build` apenas cria uma proposta pendente, sem
escrever blocos; com `allowSchematicBuild=false` (padrão), o servidor a recusa.
`get_schematic_build_status` é somente leitura. Aprovação, cancelamento e undo
permanecem exclusivamente dentro do jogo.

`/minecraftaibridge build plan <arquivo> <x> <y> <z> <rotação> <espelho>`
gera uma prévia somente leitura. Use `none`, `cw90`, `cw180` ou `ccw90` para a
rotação; espelho aceita `none`, `x` ou `z`. A política padrão só aceita
destinos em ar; o sufixo `--replace` inclui substituições explícitas e mostra
os tipos/quantidades destruídos. Não há limite fixo de volume para planejamento
ou construção; a leitura do arquivo continua limitada a 1.000.000 de posições.
O plano recusa conteúdo `Needs attention`, altura/borda inválida e chunks não
carregados, sem forçar carregamento. O hash SHA-256 liga conteúdo, dimensão,
origem, transformação e política. A prévia não escreve no mundo.

`build propose` recebe os mesmos argumentos e cria uma proposta com ID e hash.
`build propose` mostra o volume total e o número de mudanças reais. Para
aprovar, um operador no chat do jogo deve repetir o volume exato:
`build approve <id> <volume>`; sem essa confirmação ou com outro número nada
é construído. Conteúdo `Needs attention` é explicitamente omitido e informado;
as mudanças suportadas podem ser propostas, mas conflitos e planos sem mudança
suportada continuam recusados. `build cancel <id>` e `build undo <id>` também exigem operador;
`build status <id>` é somente leitura. A configuração server-side
`allowSchematicBuild` começa em `false`. Sem integração de claims, a aprovação
também é recusada por padrão; `allowSchematicBuildWithoutClaims` precisa ser
ativada explicitamente e registra um aviso. A construção e o undo são limitados
por tick (padrão 16 blocos, máximo configurável 128). O executor revalida o
estado, chunks carregados e proteções; undo não restaura posições alteradas
desde a construção.

`runServer` usa um diretório de execução de desenvolvimento e pode exigir
aceitação da EULA. Não automatize aceite para uma instalação de produção.

`runGameTestServer` executa os testes reais de `BlockState`, planejamento e
execução de schematic em um mundo efêmero NeoForge, incluindo cancelamento,
falha parcial, proteção e undo; sua configuração usa `run/gameTestServer` e
porta efêmera para não interferir no servidor limpo que pode estar ativo em
`test-environment`.

O HUD de posicionamento tem um roteiro visual manual em
`docs/milestone-1-manual-test.md`. Execute-o somente em um cliente descartável
NeoForge conectado ao servidor de `test-environment`; mantenha a escrita
desativada por padrão e confira o hash/ID informado pelo servidor no chat.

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
  limpa quando estiver pronta. O runtime dedicado validado para C permaneceu
  somente leitura; nenhuma escrita dedicada foi habilitada.
- `inspect_schematic` suporta `.litematic`, `.schematic`, `.schem` e `.nbt` com
  limites de tamanho, volume e saída. Validar o parser com fixtures offline;
  não é necessário iniciar um servidor para a prévia somente leitura. IDs do
  formato legado `.schematic` são apresentados como `legacy_block_id:N`, sem
  conversão ou validação contra o registro da versão atual.
- Para testar o catálogo Java em runtime, use somente um fixture sintético em
  `test-environment/neoforge-1.21.1-21.1.215/schematics`; não copie schematics
  pessoais. Com o JAR atualizado e o servidor limpo iniciado, execute no
  console `/minecraftaibridge schem list`, `info <arquivo>` e
  `materials <arquivo>`; use `materials page <página> <arquivo>` para avançar
  entre blocos desconhecidos. Registre a saída literal e o SHA-256 do JAR instalado.
  Não substitua o JAR enquanto o servidor estiver ativo.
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
- `break_block` altera o mundo diretamente: só use após confirmação explícita
  no chat para o alvo e efeito exatos. O servidor não verifica a confirmação,
  mas exige jogador online, dimensão correspondente, alcance normal, chunk
  carregado e correspondência do ID esperado; não carrega chunks. A quebra
  segue o comportamento normal do jogador e pode ter efeitos multibloco (por
  exemplo, remover a cama inteira) e de vizinhança. Proteções de claims de
  outros mods não são verificadas. Não teste em ATM10 nem em mundos com dados
  do usuário; use somente a cópia isolada do servidor limpo e nunca execute
  scripts KubeJS/CraftTweaker.
- Testes automatizados não devem escrever em mundos reais nem executar comandos
  do sistema.
- Não registre tokens, payloads brutos ou nomes de jogadores.
- Ao alterar protocolo, atualize conjuntamente schema JSON, schemas Zod, lado
  Java, documentação e testes.

## Estado de validação

Consulte a tabela **Estado** em `documentacao.md`. Build e testes precisam ser
executados no ambiente que contém os arquivos atuais; não inferir sucesso a
partir da criação do projeto.
