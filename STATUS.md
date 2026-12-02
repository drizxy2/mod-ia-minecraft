# Status — Mod IA (proposta)

## Milestone 1: Construir a partir de schematics
- [x] Buscar schematic pronta na pasta de schematics
- [x] Calcular materiais necessários
- [x] Conferir a entrega dos blocos pelo jogador
- [ ] HUD de posicionamento
- [x] Construção aprovada, limitada por tick, com desfazer (validada só em GameTests sintéticos; falta teste ao vivo)
- [ ] Download automático de schematics (o download manual existe, exige configuração e confirmação)

## Milestone 2: Configurações do mod
- [ ] Opção ativável para a IA assumir o controle e tentar por conta própria

## Roadmap (plano do Copilot, ATM10 primeiro)
- [x] 1. Consultas seguras ao estado do servidor (testado em servidor NeoForge limpo, ainda não no ATM10)
- [ ] 2. Schematics: prévia, download, proposta e construção aprovada (detalhado no Milestone 1)
- [ ] 3. Quebrar blocos com confirmação explícita no chat (break_block atua em 1 bloco por chamada; falta teste real)
- [ ] 4. Validar quests e receitas do pack (decisão: não testar no ATM10 por causa do tempo de carregamento; usar servidor com a mesma versão do NeoForge/jogo. Receitas e quests do pack ficam sem validação real)
- [ ] 5. Testar compatibilidade com outros modpacks
- [ ] 6. Planejamento persistente, NPC/controle do jogador, AE2/Refined Storage e operações mais completas

## Fase de testes (2026-11-30)
- [x] Builds e testes automatizados: 33 testes MCP, 10 JUnit, 14/14 GameTests
- [x] Ponte no servidor dedicado limpo: status, mundo, receitas, entrada inválida e writes desativados
- [x] Prévia de schematic real (JapaneseTreeNP60.schem, 80×60×38, 10.936 blocos, 16 tipos)
- [x] MCP ao vivo no servidor local (mundo descartável, 18 tools): historicamente, proposta recusada pelo limite antigo de volume; uma proposta sintética 1×1×1 ficou PROPOSED sem escrita
- [x] Download: desativado recusa, HTTP recusado (insecure_url), domínio não permitido recusado e URL malformada rejeitada
- [ ] Quests e receitas de mods tecnológicos (adiado: sem ATM10 por enquanto, testes na mesma versão do NeoForge/jogo)
- [ ] Verificação visual do HUD em mundo descartável
- [ ] Confirmação de break_block com alvo exato, ao vivo
- [ ] Proposta aprovada e construção/undo ao vivo de uma schematic pequena e construível (GameTests só cobriram planos sintéticos)
- [ ] Materiais ausentes/parciais/completos comparados com o inventário real
- [ ] Download com URL HTTPS de domínio permitido e recusa por falta de confirmação
- [ ] Compatibilidade com outros modpacks
- [ ] Decisão de design: reintroduzir escrita em lote de 8 blocos? (hoje removida do código)
- [x] Decisão de design: não há limite fixo de volume; propostas exibem a quantidade total e exigem confirmação numérica explícita no chat. Construção e undo permanecem limitados por tick.
- [ ] Investigar as 26 ocorrências "Needs attention" nos materiais da JapaneseTreeNP60

## Resultados verificados

Construção aprovada, limitada por tick, com desfazer: validada só em GameTests sintéticos; falta teste ao vivo.

O download manual existe e exige configuração e confirmação; o download automático continua desativado.

As consultas seguras foram testadas em servidor NeoForge limpo, ainda não no ATM10.

`break_block` atua em um bloco por chamada; a confirmação textual na conversa não é comprovada pelo servidor.

Builds e testes automatizados: 33 testes MCP, 10 JUnit, 14/14 GameTests.

Ponte no servidor dedicado limpo: status, mundo, receitas, entrada inválida e writes desativados.

Prévia de schematic real (`JapaneseTreeNP60.schem`, 80×60×38, 10.936 blocos, 16 tipos).

MCP ao vivo no servidor local (mundo descartável, 18 tools): historicamente, a proposta foi recusada pelo limite antigo de volume; uma proposta sintética 1×1×1 ficou `PROPOSED` sem escrita.

Download: desativado recusa, HTTP recusado (`insecure_url`), domínio não permitido recusado e URL malformada rejeitada.

## Decisões de design pendentes

decisão de design: pendente — reintroduzir escrita em lote de 8 blocos? (hoje removida do código).

decisão adotada — sem limite fixo de volume; exigir confirmação numérica da quantidade total no chat e manter escrita/undo limitados por tick.

## Reconciliação do Notion — 2026-12-01

Dry-run do Mod IA: 28 itens pareados, 10 marcados e 18 desmarcados; a página permaneceu em 21/44 (47%). Zero alterações de checkbox, zero adições e painel sem alteração. Itens adicionais existentes no Notion foram preservados. A sincronização real não foi executada; o projeto permanece desativado na configuração compartilhada.

## Higienização da documentação — 2026-12-01

- Estado desta alteração: Implementado (aguardando teste).
- Caminhos locais foram removidos do guia de instalação; o exemplo de protocolo usa `<username>` como placeholder explicado e continua sendo JSON válido.
- `git diff --check`: passou. Testes de aplicação não executados (alterações somente documentais).
- Pendente: validação do usuário; sincronização live do Notion não executada conforme a regra de escopo.

## Sanitização do histórico público — 2026-12-01

- Estado: Implementado (aguardando teste).
- .vscode/launch.json, .vscode/mcp.json e as instruções de instalação usam referências portáveis ao workspace/repositório.
- O dry-run do Mod IA não planejou alterações; a sincronização live do Notion não foi executada.
- O histórico alcançável da branch foi sanitizado; verificações de JSON, diff e histórico passaram.
- Testes da aplicação e build não foram executados; syncEnabled:false permanece na configuração compartilhada.

## Remoção do limite fixo de volume — 2026-12-02

- Estado: Implementado (aguardando teste).
- Removido o limite de construção de 4.096 blocos do planner, executor, configuração e schemas do protocolo. O parser continua limitado a 1.000.000 posições para proteger a leitura de dados não confiáveis.
- A proposta informa o volume total e as mudanças efetivas; `build approve <id> <volume>` exige repetição exata do volume por operador no chat. Sem confirmação ou com contagem divergente, nada é construído.
- Schematic com conteúdo `Needs attention` pode propor apenas as mudanças suportadas, após exibir os avisos; conflitos e planos sem mudanças suportadas continuam bloqueados.
- GameTests sintéticos: JapaneseTreeNP60 (80×60×38, volume 182.400 e 26 posições de block entity) proposta pendente, confirmação incorreta sem escrita, confirmação correta, e undo de 4.097 blocos. Estes testes não equivalem a teste ao vivo.
- Verificação release após alinhar as versões: `.\gradlew.bat clean test runGameTestServer build --no-daemon` passou (JUnit 10, 0 falhas e 1 ignorado; GameTests 18/18); `npm test` passou (33/33); `npm run build` e `npm run smoke:mcp` passaram.
- Artefatos regenerados fora do repositório em `..\release-0.1.0-alpha.1\`: `minecraftaibridge-0.1.0-alpha.1.jar` (SHA-256 `FD79EAC45CAC06739531F81BE6B8DC1E5F4470E70DE5456DBCE1915DCDF1CC3E`) e `minecraft-ai-bridge-mcp-0.1.0-alpha.1.zip` (SHA-256 `ACA38C583DE6F2EEA1FE4584443406D81CB74C378C683B5846D32C49C0C06328`). O pacote MCP não contém `node_modules` nem `*.test.js`; notas e `SHA256SUMS.txt` acompanham os artefatos.
- Escopo/pendências: somente NeoForge limpo, não ATM10; quests/receitas ATM10 não validadas. `break_block`, construção e undo não foram testados ao vivo. Sem teto fixo de volume; aprovação exige confirmação numérica explícita, e construção/undo têm limite por tick.
- Release alpha local: commit na branch e tag anotada `v0.1.0-alpha.1` locais, sem push/publicação. Não foi possível consultar tags/releases remotas devido à quota da API GitHub (402), portanto a versão é provisória e colisão remota desconhecida.
- Estado: Implementado (aguardando teste). Falta validação em jogo real, incluindo proposta com a schematic original, aprovação/construção/undo e `break_block`; compatibilidade ATM10 e outros modpacks permanece pendente.
- Dry-run Notion tentado anteriormente, mas o script compartilhado não foi encontrado. Sync live não executado: bloqueado pela regra permanente para alterações planejadas em Mod IA.
