# DMZ: Quick Shift

Addon para o **DragonMine Z 2.2.1** (Forge 1.20.1).

## Como usar
1. No menu de **Habilidades > Formas**, clique com o **botão direito** numa forma para favoritar (máx. 4).
   Um número + ★ dourado aparece ao lado da forma, na ordem em que foi favoritada. Clique de novo para remover.
2. Aperte **U** para entrar no modo rápido (aperte U de novo para voltar ao normal).
3. No modo rápido, a tecla de transformar (G) e a de destransformar do DMZ passam a ser controladas pelo addon:
   - **G** vai direto para o próximo favorito, na ordem (inclusive entre formas do mesmo grupo, ex.: SSJ God → SSJ Blue).
   - Stack favoritado (Kaio-ken) vai por cima da forma atual; se o próximo favorito é uma forma base, o stack é removido.
   - Com 2 favoritos, alterna entre eles (God ⇄ Blue, Kaio-ken ⇄ SSJ).
   - Com 3+ favoritos, depois do último o G segue a próxima forma normal do DMZ (SSJ3 → SSJ4...).
   - **Destransformar** volta passo a passo pelo histórico (SSJ4 → SSJ3 → SSJ Blue → SSJ God → SSJ → base).
   - Nada de segurar G para carregar: a troca é instantânea, sem custo de ki.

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
