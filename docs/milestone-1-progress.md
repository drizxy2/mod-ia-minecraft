# Milestone 1 — acompanhamento

Cada fase só começa depois de `npm test`, `npm run build` e
`.\gradlew.bat build` passarem na fase anterior. O alvo desta tarefa é somente
o servidor isolado em `test-environment/neoforge-1.21.1-21.1.215`; ATM10 e
mundos/instâncias fora de `test-environment` estão fora do escopo.

| Fase | Estado | Evidência / o que falta |
|---|---|---|
| A — validar catálogo e transformações | FEITA | `list`, `search`, `info`, `materials` e `materials page` executados no servidor isolado com fixtures Sponge v2, v3 e bloco desconhecido; saída literal em `docs/clean-server-test.md`. Três GameTests cobrem `facing`, `axis` e meia-altura. `npm test`, `npm run build`, `.\gradlew.bat build` e `.\gradlew.bat runGameTestServer` passaram. JAR instalado e de build: `E179B6CB09665AD296A2C6385110A559AD8E71B45A815E89FD2AFD56B3FC1452`. |
| B — plano sem escrita | FEITA | `build plan` implementado como prévia read-only, com hash SHA-256 de conteúdo/nome/dimensão/origem/rotação/espelho/política, diff por tipo e quantidade, `--replace`, Needs attention e checagens de volume (máximo 4096), altura, borda e chunks carregados. Cinco GameTests cobrem hash, diff, política, limites e conteúdo recusado; runtime no servidor isolado com `--replace` está em `docs/clean-server-test.md`. Nenhum bloco foi escrito. |
| C — execução server-side | FEITA | `allowSchematicBuild=false`, volume máximo configurável (até 4096), blocos/tick (padrão 16, até 128), proposta/aprovação/cancelamento/status/undo, aprovação de operador no jogo ligada ao hash e expiração de 5 minutos. Revalida todos os destinos e proteções por fatia, nunca força chunks, persiste diário no SavedData e desfaz somente estados ainda esperados. Proteção padrão verifica altura/borda/spawn/permissão; sem claims, recusa por padrão, com opção explícita e aviso. 13 GameTests passaram: cancelamento pendente/ativo, falha parcial, undo, proteção e fases A/B. Gates `npm test` (22/22), `npm run build`, `.\gradlew.bat build` e `.\gradlew.bat runGameTestServer` passaram. No servidor dedicado, com RCON desativado, `schem list`, plano sem escrita e proposta recusada por `schematic_build_disabled` foram registrados em `docs/clean-server-test.md`; o executor foi exercitado no GameTest isolado, sem habilitar escrita dedicada. SHA-256 build/instalado após a última revisão: `519B52583C2BF2D4FFFA757255B35208DF9E2A6F689BD9C9213EFAE96C24E74B`. |
| D — HUD cliente | FEITA | APIs NeoForge 21.1.215 de renderização, GUI, key mappings e config CLIENT confirmadas. HUD compartilha planejador/transformação/hash com o servidor; origem na face apontada, fantasma translúcido, conflitos/substituições em vermelho, atalhos configuráveis, config de ativação/opacidade e Enter envia somente `build propose`. `npm test` (22/22), `npm run build`, `.\gradlew.bat test runGameTestServer build` (13/13 GameTests) passaram. Compilação reporta uso de `LevelReader.hasChunkAt` deprecated, também usado pelo planejador e executor; sem falhas. Roteiro manual em `docs/milestone-1-manual-test.md`; inspeção visual continua pendente do usuário. |
| E — ferramentas MCP | FEITA | `list_schematics`, `search_schematics`, `get_schematic_info`, `get_schematic_materials`, `propose_schematic_build` e `get_schematic_build_status` implementadas; protocolo v2, JSON Schema, Zod e Java atualizados. `npm test` passou (26/26), `npm run build`, `npm run smoke:mcp` (17 ferramentas) e `.\gradlew.bat test runGameTestServer build` (14/14 GameTests) passaram. Runtime dedicado confirmou leituras v2/v3/desconhecido e recusa da proposta com `schematic_build_disabled`; status de ID inexistente retornou `build_not_found`. Um status MCP positivo de proposta pendente não foi exercitado, pois a configuração permaneceu desativada. Nenhuma escrita no mundo; MCP não aprova, cancela nem desfaz. |

## Detalhes da validação da Fase A

- NeoForge `21.1.215`, Minecraft `1.21.1`, Java `21.0.12.1`.
- O servidor foi iniciado como processo filho com stdin/stdout/stderr
  redirecionados; `enable-rcon=false` permaneceu inalterado.
- Uma primeira rajada de comandos ultrapassou a fila de I/O e recebeu
  “Schematic worker is busy”; todos os comandos foram repetidos em sequência,
  esperando cada resposta, e concluíram sem esse erro.
- Os comandos de materiais foram executados pelo console; por isso o inventário
  aparece como `unavailable`, sem estimativa de itens faltantes.
- A validação não alterou blocos do mundo.

## Detalhes da validação da Fase C

- NeoForge GameTest Server isolado: 13/13 passaram. Os testes de execução
  escrevem somente no mundo efêmero `run/gameTestServer` com documento sintético.
- No servidor dedicado em `test-environment`, o smoke test foi somente leitura:
  a fixture sintética de uma pedra passou no plano e `build propose` foi
  recusado com `schematic_build_disabled`. Nenhuma escrita dedicada foi
  habilitada ou realizada.
- `allowSchematicBuild=false`, `allowSchematicBuildWithoutClaims=false`,
  `maxSchematicBuildVolume=4096` e `schematicBuildBlocksPerTick=16` foram
  observados na configuração server-side. `enable-rcon=false`.
- Servidor filho PID 26568 terminou normalmente (exit code 0). JAR instalado
  corresponde ao build pelo hash listado acima.
- Não há integração de claims conhecida nem foi validado um provider de claims.
  Também não foram testados ATM10 ou qualquer mundo fora de `test-environment`.

## Detalhes da Fase D

- O HUD usa `SchematicPlacementState`, `SchematicTransform` e
  `SchematicBuildPlanner`; Enter envia apenas uma proposta. `allowSchematicBuild`
  permanece `false` por padrão.
- `npm test` passou com 22 testes, `npm run build` passou e
  `.\gradlew.bat test runGameTestServer build` passou com 13 GameTests.
- O compilador avisou sobre `LevelReader.hasChunkAt` deprecated, usado também
  pelo planejador e executor. Isso não impediu a compilação.
- O cliente não foi iniciado para inspeção visual; execute o roteiro em
  `docs/milestone-1-manual-test.md`. Em multiplayer, a cópia da schematic no
  cliente deve corresponder à cópia do servidor.

Próximo passo: executar o roteiro de inspeção visual do HUD em
`docs/milestone-1-manual-test.md`. A validação runtime não cobriu uma proposta
pendente/status positivo porque a escrita permaneceu desativada. O MCP não deve
aprovar, cancelar ou desfazer operações.
