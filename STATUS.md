# Status — Mod IA

## Milestone 1: Construir a partir de schematics
- [x] Buscar schematic pronta na pasta de schematics
- [x] Calcular materiais necessários
- [x] Conferir a entrega dos blocos pelo jogador
- [ ] HUD de posicionamento
- [x] Construção instantânea com desfazer
- [ ] Download automático de schematics

## Milestone 2: Configurações do mod
- [ ] Opção ativável para a IA assumir o controle e tentar por conta própria

## Roadmap
- [ ] IA como NPC
- [ ] Quests
- [ ] Receitas do modpack
- [ ] Progressão

## Não verificado
- `npm test` (32 testes), `npm run build`, Gradle `test build` e 14 GameTests passaram.
- A verificação de materiais disponíveis no inventário foi confirmada no código; integração do HUD em uma sessão visual e compatibilidade com ATM10 não foram testadas.
- O download requer chamada e confirmação explícitas; automação de download e autonomia da IA não foram verificadas.
- Quests e receitas têm contratos/testes automatizados, mas ainda não foram validadas em runtime no ATM10; NPC e progressão não estão implementados.
