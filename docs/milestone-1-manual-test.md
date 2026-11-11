# Fase D — teste manual do HUD

Execute somente em um cliente descartável NeoForge 1.21.1 conectado ao servidor
de `test-environment`; não use ATM10 nem mundos pessoais. Mantenha
`allowSchematicBuild=false` para que a proposta não escreva blocos.

1. Use uma conta operadora. Coloque o mesmo arquivo Sponge `.schem` de teste na pasta
   `schematics` do cliente e do servidor e confirme que os SHA-256 são iguais.
   Entre no servidor e abra **Options > Controls > Key Binds > Minecraft AI
   Bridge** para conferir ou ajustar os atalhos. Pressione **B** para abrir o
   HUD e **N** para selecionar a schematic desejada.
2. Mire na face superior de um bloco. O fantasma deve surgir no bloco
   adjacente, com origem, rotação, espelho, política, contadores e o SHA-256
   completo no HUD.
3. Use **KP4/KP6** para X, **KP8/KP2** para Z e **Page Up/Page Down** para Y.
   Pressione **R** para girar, **M** para alternar espelho e **T** para alternar
   entre construir sobre ar e `--replace`. O fantasma e o hash devem acompanhar
   cada mudança; conflitos e substituições aparecem em vermelho.
4. Mire em uma posição livre e pressione **Enter**. O HUD deve indicar que a
   proposta foi enviada; confira no chat o hash/ID retornado pelo servidor. Com
   a configuração padrão, o servidor deve recusar com
   `schematic_build_disabled`, sem alterar blocos. O HUD não aprova a operação.
5. Em **Mods > Minecraft AI Bridge > Config**, desative o HUD e ajuste a
   opacidade; confirme o efeito e reative-o. Pressione **B** para fechar o
   preview.

Em servidor remoto, o servidor precisa ter uma cópia com o mesmo nome e
conteúdo: o HUD calcula a prévia localmente, enquanto a proposta e seu hash
autoritativo são recalculados no servidor. Sempre confira a resposta do servidor
no chat antes de aprovar.
