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
- [x] MCP ao vivo no servidor local (mundo descartável, 18 tools): proposta recusada por volume e proposta sintética 1×1×1 mantida como PROPOSED sem escrita
- [x] Download: desativado recusa, HTTP recusado (insecure_url), domínio não permitido recusado e URL malformada rejeitada
- [ ] Quests e receitas de mods tecnológicos (adiado: sem ATM10 por enquanto, testes na mesma versão do NeoForge/jogo)
- [ ] Verificação visual do HUD em mundo descartável
- [ ] Confirmação de break_block com alvo exato, ao vivo
- [ ] Proposta aprovada e construção/undo ao vivo de uma schematic pequena e construível (GameTests só cobriram planos sintéticos)
- [ ] Materiais ausentes/parciais/completos comparados com o inventário real
- [ ] Download com URL HTTPS de domínio permitido e recusa por falta de confirmação
- [ ] Compatibilidade com outros modpacks
- [ ] Decisão de design: reintroduzir escrita em lote de 8 blocos? (hoje removida do código)
- [ ] Decisão de design: o limite de construção (4.096 blocos de volume) recusa a JapaneseTreeNP60 (182.400); aumentar o limite, construir por recortes ou aceitar só schematics pequenas?
- [ ] Investigar as 26 ocorrências "Needs attention" nos materiais da JapaneseTreeNP60

## Resultados verificados

Construção aprovada, limitada por tick, com desfazer: validada só em GameTests sintéticos; falta teste ao vivo.

O download manual existe e exige configuração e confirmação; o download automático continua desativado.

As consultas seguras foram testadas em servidor NeoForge limpo, ainda não no ATM10.

`break_block` atua em um bloco por chamada; a confirmação textual na conversa não é comprovada pelo servidor.

Builds e testes automatizados: 33 testes MCP, 10 JUnit, 14/14 GameTests.

Ponte no servidor dedicado limpo: status, mundo, receitas, entrada inválida e writes desativados.

Prévia de schematic real (`JapaneseTreeNP60.schem`, 80×60×38, 10.936 blocos, 16 tipos).

MCP ao vivo no servidor local (mundo descartável, 18 tools): proposta recusada por volume e proposta sintética 1×1×1 mantida como `PROPOSED` sem escrita.

Download: desativado recusa, HTTP recusado (`insecure_url`), domínio não permitido recusado e URL malformada rejeitada.

## Decisões de design pendentes

decisão de design: pendente — reintroduzir escrita em lote de 8 blocos? (hoje removida do código).

decisão de design: pendente — o limite de construção (4.096 blocos de volume) recusa a JapaneseTreeNP60 (182.400); aumentar o limite, construir por recortes ou aceitar só schematics pequenas?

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
