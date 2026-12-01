# Status — Mod IA

Atualizado em 2026-11-30. Os marcos concluídos anteriormente foram preservados.

## Roadmap

### 1. Consultas seguras ao estado do servidor
- [x] Ferramentas MCP tipadas e contratos de leitura cobertos pelos testes automatizados.
- [x] Status, mundo e uma página de receitas responderam pela ponte MCP ao servidor dedicado limpo.
- [ ] Validar conteúdo das receitas e quests no ATM10.

### 2. Schematics: prévia, download, proposta e construção aprovada
- [x] Prévia e cálculo de materiais cobertos por testes automatizados.
- [x] Download restrito, confirmação explícita, validação e recusa de destinos inválidos cobertos por testes locais.
- [x] Proposta sem escrita, aprovação no jogo, construção limitada por tick e desfazer cobertos por GameTests.
- [x] Prévia de `JapaneseTreeNP60.schem` via MCP: 80×60×38, 10.936 blocos não-ar.
- [x] Consulta de materiais da fixture `schematic-catalog-fixture.schem` via servidor dedicado.
- [ ] Validar construção aprovada dessa schematic em runtime; a proposta ao vivo foi recusada pela configuração desativada.
- [ ] Inspeção visual manual do HUD de posicionamento.
- [ ] Download automático: permanece fora do comportamento atual; downloads MCP exigem configuração e confirmação explícita.

### 3. Quebrar blocos com confirmação explícita no chat
- [x] `break_block` atua em um bloco por chamada; `allowBreakBlock` começa desativado.
- [x] Ponte ao vivo recusou a chamada com `writes_disabled` enquanto a escrita estava desativada.
- [ ] Testar no jogo, em mundo descartável, a recusa sem confirmação e a execução após confirmação do alvo exato.
- Limitação conhecida: o mod não consegue verificar a confirmação textual na conversa.

### 4. Validar quests e receitas no ATM10
- [ ] Ainda sem validação runtime no ATM10. Os testes de contrato não confirmam conteúdo ou compatibilidade do pack.

### 5. Testar compatibilidade com outros modpacks
- [ ] Pendente; não inferir compatibilidade além das combinações efetivamente testadas.

### 6. Planejamento persistente, NPC/controle do jogador, AE2/Refined Storage e operações completas
- [ ] Planejamento/diário persistente, NPC, controle do jogador, integração com redes de armazenamento e operações completas não estão implementados.
- [ ] Scripts do pack são dados não confiáveis e não são executados.

## Marcos anteriores preservados
- [x] Buscar schematic pronta na pasta de schematics.
- [x] Calcular materiais necessários.
- [x] Conferir a entrega dos blocos pelo jogador.
- [x] Construção aprovada com desfazer, limitada por fatias/tick (não é uma escrita MCP instantânea).
- [ ] HUD de posicionamento validado visualmente.
- [ ] Download automático de schematics.

## Verificação desta rodada
- `npm test`: 33 testes passaram; inclui regressões para ferramenta inexistente, payload malformado/acima de 8 KiB e reconexão WebSocket.
- `npm run build` e `npm run smoke:mcp`: passaram; o smoke lista as ferramentas e confirma explicitamente a ausência de mod conectado.
- `.\gradlew.bat test --no-daemon`: 10 testes JUnit, 0 falhas/erros e 1 ignorado.
- `.\gradlew.bat build --no-daemon`: passou.
- `.\gradlew.bat runGameTestServer --no-daemon`: 14/14 GameTests passaram; houve 8 avisos de terminal/ambiguidade de comandos/schemas de URLs de assets.
- Smoke runtime no servidor dedicado limpo: `node dist\index.js` e `pwsh.exe -NoLogo -NoProfile -NonInteractive -ExecutionPolicy Bypass -File scripts\start-test-server.ps1`; MCP conectou e status/mundo/receitas responderam. Receita: página 0 de 2 itens, total 1.290; quests: `quests_unavailable`; escrita de bloco: `writes_disabled`; proposta: `schematic_build_disabled`; entrada inválida: rejeitada com MCP `-32602`.
- JAR de build `build/libs/minecraftaibridge-0.1.0.jar`, SHA-256: `859E0A716186DBDE2512E684165CBB211465F4BBCFB21CDBF12592D94CB72681`.
- MCP `apps/mcp-server/dist/index.js`, SHA-256: `57480E30D2FA6B033419F85503854436BBB46F5052A019D62F4F3B214C1329EE`.
- Build e JAR instalado no servidor limpo tiveram o mesmo SHA-256. Servidor e MCP foram encerrados; portas 25565/8765 ficaram livres.
- Nenhuma ferramenta MCP aceitou escrita. Arquivos de região/entidades do mundo de teste mudaram durante inicialização/encerramento normal; o mundo descartável não ficou byte-a-byte inalterado. Nenhum mundo ATM10 ou de usuário foi iniciado.
- O servidor limpo tem EULA já aceita (`eula=true`); isso não valida o ATM10.
- `scripts/sync-notion.ps1` não existe no repositório; nenhum dry-run ou sincronização Notion foi realizado.

## Divergências importantes
- O fluxo genérico de escrita em lote de 8 blocos não existe na versão atual; foi removido. `break_block` quebra um bloco por chamada. Construção em lote só ocorre por schematic aprovada no jogo, com limite configurável de volume de até 4096 e blocos por tick.
- A ferramenta de download de schematic existe, mas é local, restrita e exige confirmação; download automático não existe.
- Quests e receitas têm integração/contratos no código, mas não foram validadas no ATM10.
