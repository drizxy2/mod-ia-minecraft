# Minecraft AI Bridge 0.1.0-alpha.1

Pré-release local, preparada em 2026-12-02. Não publicada.

## Alterações

- Removido o teto fixo de 4.096 blocos para propostas de construção de schematics; permanece o limite do parser de 1.000.000 posições.
- A proposta exibe a quantidade total e requer confirmação numérica explícita do operador no chat. Sem confirmação ou com valor divergente, nenhuma escrita começa.
- Construção e undo continuam limitados por tick. Não há volume máximo fixo, portanto revise a contagem exibida antes de aprovar.
- Incluídos GameTests sintéticos para propostas grandes, confirmação, bloqueios e undo; esses testes não validam comportamento ao vivo em um mundo real.

## Versões e instalação

- Minecraft 1.21.1, NeoForge 21.1.215 e Java 21.
- Mod: copie `minecraftaibridge-0.1.0-alpha.1.jar` para `mods` de uma instalação NeoForge com Minecraft 1.21.1 e reinicie. Esta alpha foi validada somente em servidor NeoForge limpo, não no ATM10. As opções de escrita permanecem desativadas por padrão.
- MCP: extraia `minecraft-ai-bridge-mcp-0.1.0-alpha.1.zip`, entre na pasta `mcp-server`, execute `npm install --omit=dev` e configure o cliente MCP para executar `node dist/index.js`. Defina o mesmo `MINECRAFT_BRIDGE_TOKEN` (segredo aleatório de pelo menos 32 caracteres) no processo MCP e no mod. Veja `mcp-server/INSTALL.md` no pacote.
- O arquivo MCP não inclui `node_modules` nem arquivos de teste compilados; as dependências de produção estão declaradas no manifesto.

## Artefatos e SHA-256

Localizados em `..\release-0.1.0-alpha.1\` (fora do repositório):

| Arquivo | SHA-256 |
|---|---|
| `minecraftaibridge-0.1.0-alpha.1.jar` | `FD79EAC45CAC06739531F81BE6B8DC1E5F4470E70DE5456DBCE1915DCDF1CC3E` |
| `minecraft-ai-bridge-mcp-0.1.0-alpha.1.zip` | `ACA38C583DE6F2EEA1FE4584443406D81CB74C378C683B5846D32C49C0C06328` |

## Validação e limites

- `.\gradlew.bat clean test runGameTestServer build --no-daemon`: passou; JUnit 10 testes (0 falhas, 1 ignorado) e 18/18 GameTests sintéticos.
- `npm test`: passou, 33/33; `npm run build`: passou; `npm run smoke:mcp`: passou.
- Os testes e a verificação de runtime cobrem somente um servidor NeoForge limpo, não ATM10. Quests e receitas do ATM10 não foram validadas.
- `break_block`, construção de schematic e undo não foram testados ao vivo nesta etapa. Os GameTests sintéticos não substituem validação no jogo.
- O limite de parser continua em 1.000.000 posições; não há teto fixo para volume de construção, mas a aprovação exige confirmação explícita da quantidade e a execução/undo são limitados por tick.
- Não foi possível consultar tags/releases remotas por erro de quota/API GitHub (402); não é possível verificar colisão remota nem afirmar que esta versão esteja inédita. Esta alpha é provisória.
- Commit e tag anotada são locais; nenhum push ou publicação foi autorizado ou realizado.
- Estado: Implementado (aguardando teste). Validação em jogo real e compatibilidade com modpacks continuam pendentes.
