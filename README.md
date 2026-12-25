# DMZ: Quick Shift

An addon for **DragonMine Z 2.2.1** (Forge 1.20.1) by **Kittiwakey**.

Favorite up to 4 forms and switch between them with one key in "quick transformation mode".

## How to use
1. Right-click a form to favorite it (max 4 by default), either in **Skills > Forms** or in the **Form Selector**
   (the radial menu). A golden number + ★ shows next to each favorite, in the order you favorited them.
   Right-click again to remove it.
2. Press **U** to enter quick mode (press U again to go back to normal). A golden ★ shows next to the DMZ HUD
   (its position follows the HUD style and wherever you moved the HUD) while quick mode is on.
3. In quick mode the addon points the DMZ form selector at your **next favorite** (your own selection in the
   selector is ignored):
   - **Action (G) slow transformation and Instant Transformation:** DMZ handles them normally (charge,
     animation...) whenever it can reach the favorite form. When it cannot (for example going back from SSJ Blue
     to SSJ God, same group), the addon takes the key and switches directly and instantly.
   - **Descend:** always handled by the addon, walking back through your own history
     (SSJ4 -> SSJ3 -> SSJ Blue -> SSJ God -> SSJ -> base). The history is saved with the player, so it survives
     leaving and re-entering the game.
   - A favorited stack (Kaio-ken) goes on top of the current form; when you reach a favorite base form it is removed.
   - With 2 favorites it simply alternates between them (God <-> Blue, Kaio-ken <-> SSJ).
   - With 3+ favorites, after the last one DMZ goes back to normal (SSJ3 -> SSJ4...), using its own selector.
   - The keys the addon takes over are turned off for DMZ only while the addon owns them, and are restored when you
     leave quick mode, log out or open the Controls screen. Addon switches cost no ki.

### Return to Base Form key
A separate key (**Return to Base Form**, unbound by default: set it in Controls) drops every form and stack at
once. It works in and out of quick mode and also clears the quick-mode history.

Favorites are stored in `config/dmzquickshift_favorites.json`, one list per world (save name or server address)
and per race. Favorites whose form no longer exists in the DMZ configuration are removed automatically.

## Configuration
In **Mods > DMZ: Quick Shift > Config** (or `config/dmzquickshift-common.toml`):
- **Max favorites** (1 to 8, default 4).
- **Minimum mastery (%)** needed to favorite a form (0 to 100, default 0 = no requirement), as a % of the form's
  maximum mastery.

- **Quick Mode Caption** (on/off): the caption shown when quick mode is turned on or off.
- **Visual Indicator** (on/off): the golden star shown next to the HUD while quick mode is on.
  (These two are client-side: `config/dmzquickshift-client.toml`.)

The server validates the first two values with its own config, so on a server the server's config applies.

## Building
This is a separate addon: it does **not** contain DragonMine Z, it only depends on it (see `mods.toml`).

**On GitHub:** on every push to `main`, the workflow in `.github/workflows/build.yml` downloads DMZ from Modrinth
and builds. Get the jar from **Actions > (latest build) > Artifacts > dmz-quickshift**.

**Locally:** download DMZ 2.2.1 (Modrinth/CurseForge), put it in `libs/dragonminez-2.2.1.jar`, and run
`gradle build` (Java 17, Gradle 8.8, or the `gradlew` of any Forge mod). The jar ends up in `build/libs/`.

Install the jar on the client **and** the server, together with DMZ.

## Warning
Written without being compiled or fully tested in game. It uses private fields/methods of DMZ's `SkillsMenuScreen`
and `UtilityMenuScreen` through reflection (if DMZ changes them, the stars/clicks may stop working, without
crashing the menus).

## License
GPL-3.0. Author: Kittiwakey.
