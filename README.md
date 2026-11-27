# DMZ: Quick Shift

Addon para o **DragonMine Z 2.2.1** (Forge 1.20.1).

## Como usar
1. Clique com o **botão direito** numa forma para favoritar (máx. 4), no menu de **Habilidades > Formas** ou no
   **Seletor de Formas** (menu radial).
   Um número + ★ dourado aparece ao lado da forma, na ordem em que foi favoritada. Clique de novo para remover.
2. Aperte **U** para entrar no modo rápido (aperte U de novo para voltar ao normal). Uma ★ dourada aparece ao lado
   direito da hotbar enquanto ele estiver ligado.
3. No modo rápido, o addon aponta o seletor do DMZ para o **próximo favorito** (o seletor de formas do jogador é ignorado):
   - **G (Ação) lento, Transformação Instantânea:** o DMZ cuida normalmente (carga, animação...) quando consegue chegar
     na forma favorita. Quando não consegue (ex.: voltar do SSJ Blue para o SSJ God, mesmo grupo), o addon assume a
     tecla e faz a troca direta e instantânea.
   - **Destransformar:** sempre do addon, voltando passo a passo pelo histórico
     (SSJ4 → SSJ3 → SSJ Blue → SSJ God → SSJ → base).
   - Stack favoritado (Kaio-ken) vai por cima da forma atual; ao chegar numa forma base favorita ele é removido.
   - Com 2 favoritos, alterna entre eles (God ⇄ Blue, Kaio-ken ⇄ SSJ).
   - Com 3+ favoritos, depois do último o DMZ volta ao normal (SSJ3 → SSJ4...), com o seletor de formas dele.
   - As teclas que o addon assume ficam "sem tecla" para o DMZ só enquanto ele é quem cuida delas, e voltam ao normal
     ao sair do modo rápido, ao deslogar ou ao abrir a tela de Controles. Trocas do addon não gastam ki.

Favoritos ficam em `config/dmzquickshift_favorites.json`.

## Compilar
Este projeto é um addon separado: ele **não contém** o DragonMine Z, só depende dele (`mods.toml`).

**Pelo GitHub:** a cada push na `main`, o workflow `.github/workflows/build.yml` baixa o DMZ do Modrinth e compila.
Baixe o jar em **Actions > (último build) > Artifacts > dmz-quickshift**.

**Na sua máquina:** baixe o DMZ 2.2.1 (Modrinth/CurseForge), coloque em `libs/dragonminez-2.2.1.jar`
e rode `gradle build` (Java 17, Gradle 8.8 ou o `gradlew` de outro mod Forge). O jar sai em `build/libs/`.

Instale o jar no cliente **e** no servidor, junto com o DMZ.

## Aviso
Código escrito sem compilar nem testar no jogo. Usa campos/métodos privados do `SkillsMenuScreen` por reflexão
(se o DMZ mudar, a estrelinha/clique pode parar de funcionar, sem crashar o menu).
