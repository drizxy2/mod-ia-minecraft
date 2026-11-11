# Milestone 1 — acompanhamento

Cada fase só começa depois de `npm test`, `npm run build` e
`.\gradlew.bat build` passarem na fase anterior. O alvo desta tarefa é somente
o servidor isolado em `test-environment/neoforge-1.21.1-21.1.215`; ATM10 e
mundos/instâncias fora de `test-environment` estão fora do escopo.

| Fase | Estado | Evidência / o que falta |
|---|---|---|
| A — validar catálogo e transformações | FEITA | `list`, `search`, `info`, `materials` e `materials page` executados no servidor isolado com fixtures Sponge v2, v3 e bloco desconhecido; saída literal em `docs/clean-server-test.md`. Três GameTests cobrem `facing`, `axis` e meia-altura. `npm test`, `npm run build`, `.\gradlew.bat build` e `.\gradlew.bat runGameTestServer` passaram. JAR instalado e de build: `E179B6CB09665AD296A2C6385110A559AD8E71B45A815E89FD2AFD56B3FC1452`. |
| B — plano sem escrita | FEITA | `build plan` implementado como prévia read-only, com hash SHA-256 de conteúdo/nome/dimensão/origem/rotação/espelho/política, diff por tipo e quantidade, `--replace`, Needs attention e checagens de volume (máximo 4096), altura, borda e chunks carregados. Cinco GameTests cobrem hash, diff, política, limites e conteúdo recusado; runtime no servidor isolado com `--replace` está em `docs/clean-server-test.md`. Nenhum bloco foi escrito. |
| C — execução server-side | PENDENTE | Implementar configuração server-side desativada por padrão e limites, proposta/aprovação/cancelamento no jogo vinculados ao hash e expiração, revalidação por fatia, execução somente em chunks carregados, diário de estado anterior e undo sem sobrescrever alterações alheias. Incluir interface de proteção; sem claims conhecidos, recusar por padrão ou permitir somente com aviso conforme configuração. Validar em mundo descartável do `test-environment`, incluindo cancelamento, falha parcial e undo. |
| D — HUD cliente | PENDENTE | Confirmar APIs NeoForge 21.1.215 de renderização/configuração antes de usar; implementar fantasma com mover/girar/espelhar, hash, conflitos em vermelho, atalhos/configuração e documento de teste manual. Compilar e testar lógica pura; inspeção visual fica para execução manual. |
| E — ferramentas MCP | PENDENTE | Adicionar list/search/info/materials e depois `propose_schematic_build` e `get_schematic_build_status`, atualizando JSON Schema, Zod, Java, documentação e testes em conjunto. MCP não aprova, cancela nem desfaz. Escrita continua desativada por padrão. |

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

Próximo passo: iniciar C, pois `npm test`, `npm run build` e
`.\gradlew.bat build` passaram após B. A execução real com escrita ainda não foi
validada; B não implementa nem habilita escrita no mundo.
