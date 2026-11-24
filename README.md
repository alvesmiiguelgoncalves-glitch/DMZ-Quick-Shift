# DMZ: Quick Shift

Addon para o **DragonMine Z 2.2.1** (Forge 1.20.1).

## Como usar
1. No menu de **Habilidades > Formas**, clique com o **botão direito** numa forma para favoritar (máx. 4).
   Um número + ★ dourado aparece ao lado da forma, na ordem em que foi favoritada. Clique de novo para remover.
2. Aperte **U** para entrar no modo rápido (aperte U de novo para voltar ao normal).
3. No modo rápido, a tecla de transformar do DMZ (G) segue a ordem dos favoritos.
   - Stack favoritado (Kaio-ken) vai por cima da forma anterior; se depois dele vier uma forma base, o stack é removido.
   - Com 2 favoritos, alterna entre eles (God ⇄ Blue, Kaio-ken ⇄ SSJ).
   - Com 3+ favoritos, depois do último o DMZ volta ao normal (SSJ3 → SSJ4...). A destransformação é a nativa do DMZ
     (SSJ4 → SSJ3 → SSJ → ...).

Favoritos ficam em `config/dmzquickshift_favorites.json`.

## Compilar
1. Copie o jar do DMZ para `libs/dragonminez-2.2.1.jar` (renomeie).
2. Copie `gradlew`, `gradlew.bat` e a pasta `gradle/` do repositório do DMZ (ou de outro mod Forge 1.20.1).
3. `./gradlew build` (Java 17). O jar sai em `build/libs/`.

Instale o jar no cliente **e** no servidor, junto com o DMZ.

## Aviso
Código escrito sem compilar nem testar no jogo. Usa campos/métodos privados do `SkillsMenuScreen` por reflexão
(se o DMZ mudar, a estrelinha/clique pode parar de funcionar, sem crashar o menu).
