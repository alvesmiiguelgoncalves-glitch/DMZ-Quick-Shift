package com.quickshift.client;

import com.dragonminez.client.gui.UtilityMenuScreen;
import com.dragonminez.client.gui.hud.HudStyle;
import com.dragonminez.client.gui.hud.layout.HudElement;
import com.dragonminez.client.gui.hud.layout.HudLayout;
import com.dragonminez.client.gui.character.SkillsMenuScreen;
import com.dragonminez.client.util.KeyBinds;
import com.dragonminez.common.config.ConfigManager;
import com.dragonminez.common.config.FormConfig;
import com.dragonminez.common.stats.StatsCapability;
import com.dragonminez.common.stats.StatsData;
import com.dragonminez.common.stats.StatsProvider;
import com.dragonminez.common.util.TransformationsHelper;
import com.mojang.blaze3d.platform.InputConstants;
import com.quickshift.Fav;
import com.quickshift.FavRules;
import com.quickshift.QSConfig;
import com.quickshift.Net;
import com.quickshift.QuickShiftMod;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

import net.minecraft.client.gui.screens.controls.KeyBindsScreen;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;

@Mod.EventBusSubscriber(modid = QuickShiftMod.MODID, value = Dist.CLIENT)
public final class ClientEvents {
    private static final int GOLD = 0xFFD700;
    private static boolean quickMode = false;
    private static boolean ascendWasDown = false;
    private static boolean descendWasDown = false;
    private static boolean backupChecked = false;
    private static boolean ownsAscend = false;

    /** DMZ keys that are "turned off" while quick mode is on -> their original key. */
    private static final Map<KeyMapping, InputConstants.Key> SAVED = new LinkedHashMap<>();

    private ClientEvents() {}

    // ------------------------------------------------------------------ keys

    /**
     * Runs BEFORE DMZ (highest priority). In quick mode it reads the PHYSICAL state of the transform / descend
     * keys, tells the server, and turns those keys off for DMZ so it does not act at the same time.
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onClientTick(TickEvent.ClientTickEvent e) {
        Minecraft mc = Minecraft.getInstance();
        if (!backupChecked && mc.options != null) {
            backupChecked = true;
            restoreFromBackup(mc);   // in case the game was closed with quick mode on
        }
        if (mc.player == null) {
            if (quickMode) exitQuickMode(false);
            return;
        }
        if (e.phase != TickEvent.Phase.START) return;

        while (ClientModEvents.TOGGLE_KEY.consumeClick()) toggleMode(mc);
        if (quickMode && FavoriteStore.get().isEmpty()) exitQuickMode(true);   // e.g. other race / deleted forms
        while (ClientModEvents.RETURN_BASE_KEY.consumeClick()) {
            Net.CHANNEL.sendToServer(new Net.ActionPacket(Net.ActionPacket.BASE));
        }

        boolean free = mc.screen == null && !physicalDown(mc, KeyBinds.SECOND_FUNCTION_KEY);
        // The PHYSICAL key state is ALWAYS tracked (even while native DMZ handles the keys): holding G during a
        // native transformation then does not count as a new press when the addon takes the key over.
        boolean ascRaw = quickMode && free
                && (physicalDown(mc, KeyBinds.ACTION_KEY) || physicalDown(mc, KeyBinds.INSTANT_TRANSFORM));
        boolean desRaw = quickMode && free && physicalDown(mc, KeyBinds.DESCEND);

        // Only sends the switch when the addon owns the key (native DMZ cannot reach the form).
        if (ascRaw && !ascendWasDown && ownsAscend) {
            Net.CHANNEL.sendToServer(new Net.ActionPacket(Net.ActionPacket.ASCEND));
        }
        if (desRaw && !descendWasDown) {
            Net.CHANNEL.sendToServer(new Net.ActionPacket(Net.ActionPacket.DESCEND));
        }
        ascendWasDown = ascRaw;
        descendWasDown = desRaw;
        if (quickMode) updateDmzKeys();   // re-binds DMZ's keys only after the physical key was released
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) {
        if (quickMode) exitQuickMode(false);
    }

    /** Opening the Controls screen in quick mode would show the turned-off keys, so leave quick mode first. */
    @SubscribeEvent
    public static void onScreenOpening(ScreenEvent.Opening e) {
        if (quickMode && e.getNewScreen() instanceof KeyBindsScreen) exitQuickMode(true);
    }

    private static void toggleMode(Minecraft mc) {
        if (!quickMode) {
            if (FavoriteStore.get().isEmpty()) {
                msg(mc, tr(ChatFormatting.RED, "no_favorites"));
                return;
            }
            quickMode = true;
            Net.CHANNEL.sendToServer(new Net.ModePacket(true, new ArrayList<>(FavoriteStore.get())));
            ownsAscend = false;
            updateDmzKeys();
            caption(mc, "on");
        } else {
            exitQuickMode(true);
            caption(mc, "off");
        }
    }

    private static void exitQuickMode(boolean tellServer) {
        quickMode = false;
        ownsAscend = false;
        ascendWasDown = false;
        descendWasDown = false;
        updateDmzKeys();
        if (tellServer && Minecraft.getInstance().getConnection() != null) {
            Net.CHANNEL.sendToServer(new Net.ModePacket(false, List.of()));
        }
    }

    // ------------------------------------------------------------------ turning DMZ keys off / on

    /** Called when the server sends an OwnsPacket. */
    public static void setOwnsAscend(boolean owns) {
        if (ownsAscend == owns) return;
        ownsAscend = owns;
        if (quickMode) updateDmzKeys();
    }

    /**
     * Descend: ALWAYS handled by the addon in quick mode (DMZ only remembers 1 previous form).
     * Action (G) and Instant Transform: handled by the addon only when native DMZ cannot reach the favorite form;
     * otherwise DMZ handles them (slow transformation, animation, etc.).
     */
    private static void updateDmzKeys() {
        boolean takeDescend = quickMode;
        // If the addon just took over the key and the player is still holding it, keep it unbound until it is
        // released: otherwise DMZ would see the held key (key repeat) and transform AGAIN, skipping a form.
        boolean heldWhileTaken = ascendWasDown
                && (SAVED.containsKey(KeyBinds.ACTION_KEY) || SAVED.containsKey(KeyBinds.INSTANT_TRANSFORM));
        boolean takeAscend = quickMode && (ownsAscend || heldWhileTaken);
        boolean changed = false;
        changed |= setTaken(KeyBinds.DESCEND, takeDescend);
        changed |= setTaken(KeyBinds.ACTION_KEY, takeAscend);
        changed |= setTaken(KeyBinds.INSTANT_TRANSFORM, takeAscend);
        if (changed) {
            KeyMapping.resetMapping();
            if (SAVED.isEmpty()) deleteBackup();
            else writeBackup();
        }
    }

    private static boolean setTaken(KeyMapping km, boolean taken) {
        boolean isTaken = SAVED.containsKey(km);
        if (taken && !isTaken) {
            SAVED.put(km, km.getKey());
            km.setKey(InputConstants.UNKNOWN);
            return true;
        }
        if (!taken && isTaken) {
            km.setKey(SAVED.remove(km));
            return true;
        }
        return false;
    }

    private static Path backupFile() {
        return FMLPaths.CONFIGDIR.get().resolve("dmzquickshift_keys_backup.txt");
    }

    private static void writeBackup() {
        try {
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<KeyMapping, InputConstants.Key> en : SAVED.entrySet()) {
                sb.append(en.getKey().getName()).append('=').append(en.getValue().getName()).append('\n');
            }
            Files.writeString(backupFile(), sb.toString());
        } catch (IOException ignored) {
        }
    }

    private static void deleteBackup() {
        try {
            Files.deleteIfExists(backupFile());
        } catch (IOException ignored) {
        }
    }

    private static void restoreFromBackup(Minecraft mc) {
        try {
            Path f = backupFile();
            if (!Files.exists(f)) return;
            for (String line : Files.readAllLines(f)) {
                int i = line.indexOf('=');
                if (i <= 0) continue;
                String name = line.substring(0, i);
                InputConstants.Key key = InputConstants.getKey(line.substring(i + 1));
                for (KeyMapping km : mc.options.keyMappings) {
                    if (km.getName().equals(name)) km.setKey(key);
                }
            }
            KeyMapping.resetMapping();
            Files.deleteIfExists(f);
        } catch (Exception ignored) {
        }
    }

    private static boolean physicalDown(Minecraft mc, KeyMapping km) {
        InputConstants.Key k = SAVED.getOrDefault(km, km.getKey());
        long window = mc.getWindow().getWindow();
        if (k.getType() == InputConstants.Type.MOUSE) {
            return GLFW.glfwGetMouseButton(window, k.getValue()) == GLFW.GLFW_PRESS;
        }
        if (k.getType() == InputConstants.Type.KEYSYM) {
            return InputConstants.isKeyDown(window, k.getValue());
        }
        return false;
    }

    private static void msg(Minecraft mc, Component text) {
        if (mc.player != null) mc.player.displayClientMessage(text, true);
    }

    /** Quick mode on/off caption (same color for both; can be turned off in the config). */
    private static void caption(Minecraft mc, String key) {
        if (QSConfig.showCaption()) msg(mc, tr(ChatFormatting.WHITE, key));
    }

    /** Translatable action-bar message (keys live in assets/dmzquickshift/lang). */
    private static Component tr(ChatFormatting color, String key, Object... args) {
        return Component.translatable("msg.dmzquickshift." + key, args).withStyle(color);
    }

    /**
     * Quick mode on: a small golden star attached to the DMZ HUD. Its position follows the chosen HUD style
     * (Xenoverse, Compact, Modern, Vanilla) and wherever the player moved the HUD in the HUD editor.
     */
    @SubscribeEvent
    public static void onHud(RenderGuiEvent.Post e) {
        if (!quickMode || !QSConfig.showIndicator()) return;
        GuiGraphics g = e.getGuiGraphics();
        Minecraft mc = Minecraft.getInstance();
        float x = g.guiWidth() / 2f + 91 + 26;   // fallback: right of the hotbar
        float y = g.guiHeight() - 15f;
        float starScale = 1f;
        float dx = 0f;
        try {
            int w = g.guiWidth();
            int h = g.guiHeight();
            HudStyle style = HudStyle.current();
            if (style == HudStyle.COMPACT) {
                // Compact does not use the MAIN block: DMZ uses 3 bar elements (L2_*) and the circle sits in the
                // bottom-left corner of the group. The star goes in that corner.
                float minX = Float.MAX_VALUE;
                float maxR = -Float.MAX_VALUE;
                float maxB = -Float.MAX_VALUE;
                boolean any = false;
                boolean mirrored = false;
                for (HudElement el : new HudElement[]{HudElement.L2_HEALTH, HudElement.L2_KI, HudElement.L2_STAMINA}) {
                    HudLayout.Box b = HudLayout.resolve(el, w, h);
                    if (b == null || !b.visible()) continue;
                    any = true;
                    mirrored |= b.mirrored();
                    minX = Math.min(minX, b.x());
                    maxR = Math.max(maxR, b.x() + b.width());
                    maxB = Math.max(maxB, b.y() + b.height());
                }
                if (any) {
                    x = mirrored ? maxR : minX;
                    y = maxB - 3.5f;
                    starScale = 1.25f;   // Compact style: star 2 px bigger...
                    dx = 1f;             // ...and 1 px to the right
                }
            } else {
                HudElement element = style == HudStyle.VANILLA ? HudElement.MC_RIGHT : HudElement.MAIN;
                HudLayout.Box box = HudLayout.resolve(element, w, h);
                if (box != null && box.visible()) {
                    float fx;
                    float fy;
                    switch (style) {
                        case XENOVERSE -> { fx = 0.866f; fy = 0.715f; }  // next to the end of the bars, lower part
                        case MODERN -> { fx = 1.046f; fy = 0.12f; }      // right of the health bar
                        default -> { fx = 1.078f; fy = 0.65f; }          // right of the bars (Vanilla)
                    }
                    if (box.mirrored()) fx = 1f - fx;
                    x = box.x() + box.width() * fx;
                    y = box.y() + box.height() * fy;
                }
            }
        } catch (Throwable t) {
            // use the fallback position
        }
        g.pose().pushPose();
        g.pose().translate(x + dx, y, 0);
        g.pose().scale(starScale, starScale, 1f);
        g.drawString(mc.font, "★", -Math.round(mc.font.width("★") / 2f), -4, GOLD, true);
        g.pose().popPose();
    }

    /** Favorites / unfavorites a form (used by the Skills menu and by the Form Selector). */
    private static void toggleFavorite(Minecraft mc, Fav fav) {
        List<Fav> favs = FavoriteStore.get();
        if (favs.contains(fav)) {
            favs.remove(fav);
            msg(mc, tr(ChatFormatting.GRAY, "removed"));
        } else {
            if (favs.size() >= QSConfig.maxFavorites()) {
                msg(mc, tr(ChatFormatting.RED, "max", QSConfig.maxFavorites()));
                return;
            }
            StatsData stats = StatsProvider.get(StatsCapability.INSTANCE, mc.player).orElse(null);
            boolean ok = stats != null && (fav.stack
                    ? TransformationsHelper.isSelectableStackForm(stats, fav.group, fav.name)
                    : TransformationsHelper.isSelectableForm(stats, fav.group, fav.name));
            if (!ok) {
                msg(mc, tr(ChatFormatting.RED, "locked"));
                return;
            }
            Component masteryError = FavRules.masteryError(stats, fav);
            if (masteryError != null) {
                msg(mc, masteryError.copy().withStyle(ChatFormatting.RED));
                return;
            }
            favs.add(fav);
            msg(mc, tr(ChatFormatting.GOLD, "favorite_n", favs.size()));
        }
        FavoriteStore.save();
        if (quickMode) {
            if (favs.isEmpty()) {
                exitQuickMode(true);
            } else {
                Net.CHANNEL.sendToServer(new Net.ModePacket(true, new ArrayList<>(favs)));
            }
        }
    }

    // ------------------------------------------------------------------ Form Selector (radial menu)

    /** Right click on a form in the Form Selector = favorite / unfavorite (the native click selects the form). */
    @SubscribeEvent
    public static void onRadialClick(ScreenEvent.MouseButtonPressed.Pre e) {
        if (!(e.getScreen() instanceof UtilityMenuScreen screen) || e.getButton() != 1) return;
        try {
            Fav fav = hoveredRadialForm(screen, e.getMouseX(), e.getMouseY());
            if (fav == null) return;
            toggleFavorite(Minecraft.getInstance(), fav);
            e.setCanceled(true);
        } catch (Throwable t) {
            // Never break the DMZ menu because of the addon.
        }
    }

    /** Small numbered stars on the favorite forms + a hint in the bottom-right corner. */
    @SubscribeEvent
    public static void onRadialRender(ScreenEvent.Render.Post e) {
        if (!(e.getScreen() instanceof UtilityMenuScreen screen)) return;
        GuiGraphics g = e.getGuiGraphics();
        Minecraft mc = Minecraft.getInstance();
        try {
            drawRadialFavorites(screen, g, mc);
        } catch (Throwable t) {
            // just stops drawing the stars
        }
        try {
            if (hoveringFormCategory(screen, e.getMouseX(), e.getMouseY())) {
                drawRightClickHint(g, mc, screen.width, screen.height);
            }
        } catch (Throwable t) {
            // no hint
        }
    }

    /**
     * Is the mouse over "Superforms", "Extra Forms", "Stackable Abilities" or over a form inside them?
     * (These 3 groups are the nodes whose children are forms.)
     */
    private static boolean hoveringFormCategory(UtilityMenuScreen screen, double mouseX, double mouseY) throws Exception {
        float cx = ((Number) invoke(screen, "getUiWidth")).floatValue() / 2f;
        float cy = ((Number) invoke(screen, "getUiHeight")).floatValue() / 2f;
        double ux = ((Number) invoke(screen, "toUiX", mouseX)).doubleValue();
        double uy = ((Number) invoke(screen, "toUiY", mouseY)).doubleValue();
        float scale = ((Number) invoke(screen, "computeOpenScale")).floatValue();
        Object hover = invoke(screen, "resolveHover", cx, cy, ux, uy, scale);
        if (hover == null) return false;
        Object node = field(hover, "deepest");
        if (node == null) return false;
        if (formOfNode(node) != null) return true;
        for (Object child : (List<?>) invoke(screen, "visibleChildren", node)) {
            if (formOfNode(child) != null) return true;
        }
        return false;
    }

    /** "press [mouse with right button] to favorite", in the bottom-right corner. */
    private static void drawRightClickHint(GuiGraphics g, Minecraft mc, int w, int h) {
        String before = Component.translatable("hint.dmzquickshift.before").getString();
        String after = Component.translatable("hint.dmzquickshift.after").getString();
        int iconW = 9;
        int total = mc.font.width(before) + iconW + 2 + mc.font.width(after);
        int x = w - total - 8;
        int y = h - 16;
        g.pose().pushPose();
        g.pose().translate(0, 0, 400);
        g.drawString(mc.font, before, x, y, 0xDDDDDD, true);
        int ix = x + mc.font.width(before) + 1;
        int iy = y - 2;
        // mouse icon: light outline, dark body, right button highlighted in gold
        g.fill(ix, iy, ix + 9, iy + 12, 0xFFCCCCCC);
        g.fill(ix + 1, iy + 1, ix + 8, iy + 11, 0xFF2B2B2B);
        g.fill(ix + 5, iy + 1, ix + 8, iy + 5, GOLD | 0xFF000000);
        g.fill(ix + 4, iy + 1, ix + 5, iy + 5, 0xFFCCCCCC);
        g.fill(ix + 1, iy + 5, ix + 8, iy + 6, 0xFFCCCCCC);
        g.drawString(mc.font, after, ix + 11, y, 0xDDDDDD, true);
        g.pose().popPose();
    }

    /**
     * Draws small "1★", "2★"... in the corner of the favorite forms of the radial menu.
     * It repeats the geometry DMZ uses to place the slices: each ring (level) has its own radius and the
     * children are spread around the parent's angle.
     */
    private static void drawRadialFavorites(UtilityMenuScreen screen, GuiGraphics g, Minecraft mc) throws Exception {
        List<Fav> favs = FavoriteStore.get();
        if (favs.isEmpty()) return;
        List<?> chain = (List<?>) field(screen, "chain");
        List<?> base = (List<?>) field(screen, "baseNodes");
        if (chain.isEmpty()) return;
        int baseIdx = base.indexOf(chain.get(0));
        if (baseIdx < 0) return;

        float uiScale = ((Number) invoke(screen, "getUiScale")).floatValue();
        float scale = ((Number) invoke(screen, "computeOpenScale")).floatValue();
        float cx = ((Number) invoke(screen, "getUiWidth")).floatValue() / 2f;
        float cy = ((Number) invoke(screen, "getUiHeight")).floatValue() / 2f;

        float parentAngle = ((Number) invoke(screen, "baseCenter", baseIdx)).floatValue();
        for (int level = 1; level <= chain.size(); level++) {
            Object parent = chain.get(level - 1);
            List<?> kids = (List<?>) invoke(screen, "visibleChildren", parent);
            int n = kids.size();
            if (n == 0) break;
            float arc = ((Number) invoke(screen, "childArcDeg", level)).floatValue();
            float mid = (86f + (level - 1) * 42f + 21f) * scale;
            Object next = level < chain.size() ? chain.get(level) : null;
            float nextAngle = parentAngle;

            for (int i = 0; i < n; i++) {
                float a = parentAngle + (i - (n - 1) / 2f) * arc;
                Object kid = kids.get(i);
                if (kid == next) nextAngle = a;
                Fav f = formOfNode(kid);
                int idx = f == null ? -1 : favs.indexOf(f);
                if (idx < 0) continue;

                double rad = Math.toRadians(a);
                float px = cx + (float) (mid * Math.cos(rad));
                float py = cy + (float) (mid * Math.sin(rad));
                g.pose().pushPose();
                g.pose().scale(uiScale, uiScale, 1f);
                g.pose().translate(px + 9 * scale, py - 13 * scale, 400);
                g.pose().scale(0.65f, 0.65f, 1f);
                g.drawString(mc.font, (idx + 1) + "★", 0, 0, GOLD, true);
                g.pose().popPose();
            }
            parentAngle = nextAngle;
        }
    }

    /** Form (group/name/stack) of a radial menu node; null if the node is not a form. */
    private static Fav formOfNode(Object node) throws Exception {
        if (node == null) return null;
        Class<?> c = node.getClass();
        while (c != null && !c.getSimpleName().equals("FormSelectNode")) c = c.getSuperclass();
        if (c == null) return null;
        String group = (String) readDeclared(c, node, "group");
        String form = (String) readDeclared(c, node, "form");
        boolean stack = (Boolean) readDeclared(c, node, "stack");
        if (group == null || form == null) return null;
        return new Fav(group, form, stack);
    }

    /** Form under the mouse in the Form Selector (null if it is not a form). */
    private static Fav hoveredRadialForm(UtilityMenuScreen screen, double mouseX, double mouseY) throws Exception {
        float cx = ((Number) invoke(screen, "getUiWidth")).floatValue() / 2f;
        float cy = ((Number) invoke(screen, "getUiHeight")).floatValue() / 2f;
        double ux = ((Number) invoke(screen, "toUiX", mouseX)).doubleValue();
        double uy = ((Number) invoke(screen, "toUiY", mouseY)).doubleValue();
        float scale = ((Number) invoke(screen, "computeOpenScale")).floatValue();
        Object hover = invoke(screen, "resolveHover", cx, cy, ux, uy, scale);
        if (hover == null) return null;
        Object node = field(hover, "deepest");
        if (node == null) return null;

        return formOfNode(node);
    }

    private static Object readDeclared(Class<?> c, Object o, String name) throws Exception {
        Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }

    // ------------------------------------------------------------------ Skills menu

    /** Right click on a form = favorite / unfavorite. */
    @SubscribeEvent
    public static void onMouseClick(ScreenEvent.MouseButtonPressed.Pre e) {
        if (!(e.getScreen() instanceof SkillsMenuScreen screen) || e.getButton() != 1) return;
        try {
            if (!"FORMS".equals(String.valueOf(field(screen, "currentCategory")))) return;

            // The menu draws everything in its own scale: the mouse must be converted to its coordinates
            // (toUiX/toUiY), exactly like the native left click does.
            double ux = ((Number) invoke(screen, "toUiX", e.getMouseX())).doubleValue();
            double uy = ((Number) invoke(screen, "toUiY", e.getMouseY())).doubleValue();
            Object node = invoke(screen, "getHoveredFormNode", ux, uy);
            if (node == null) return;

            String group = (String) field(node, "group");
            FormConfig.FormData data = (FormConfig.FormData) field(node, "data");
            if (group == null || data == null) return;
            String name = data.getName();
            boolean stack = ConfigManager.getStackFormGroup(group) != null;

            toggleFavorite(Minecraft.getInstance(), new Fav(group, name, stack));
            e.setCanceled(true);
        } catch (Throwable t) {
            // Nunca derrubar o menu do DMZ por causa do addon.
        }
    }

    /** Draws golden "1★", "2★"... in the corner of each favorite form. */
    @SubscribeEvent
    public static void onScreenRender(ScreenEvent.Render.Post e) {
        if (!(e.getScreen() instanceof SkillsMenuScreen screen)) return;
        try {
            if (!"FORMS".equals(String.valueOf(field(screen, "currentCategory")))) return;
            List<Fav> favs = FavoriteStore.get();
            if (favs.isEmpty()) return;
            List<?> nodes = (List<?>) field(screen, "formNodes");
            float zoom = ((Number) field(screen, "formsZoom")).floatValue();
            float uiScale = ((Number) invoke(screen, "getUiScale")).floatValue();
            GuiGraphics g = e.getGuiGraphics();
            Minecraft mc = Minecraft.getInstance();

            for (int i = 0; i < favs.size(); i++) {
                Fav fav = favs.get(i);
                for (Object node : nodes) {
                    String group = (String) field(node, "group");
                    FormConfig.FormData data = (FormConfig.FormData) field(node, "data");
                    if (!fav.group.equals(group) || data == null || !fav.name.equals(data.getName())) continue;
                    // nodeScreenX/Y = center of the form, in menu coordinates (the menu uses its own scale).
                    float x = ((Number) invoke(screen, "nodeScreenX", node)).floatValue();
                    float y = ((Number) invoke(screen, "nodeScreenY", node)).floatValue();
                    g.pose().pushPose();
                    g.pose().scale(uiScale, uiScale, 1f);
                    g.pose().translate(x + 18 * zoom, y - 30 * zoom, 400);
                    g.pose().scale(zoom, zoom, 1f);
                    g.drawString(mc.font, (i + 1) + "★", 0, 0, GOLD, true);
                    g.pose().popPose();
                }
            }
        } catch (Throwable t) {
            // ignore: the star just is not drawn
        }
    }

    // ------------------------------------------------------------------ reflection (private DMZ fields/methods)

    private static Object field(Object o, String name) throws Exception {
        Class<?> c = o.getClass();
        while (c != null) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(o);
            } catch (NoSuchFieldException ex) {
                c = c.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static Object invoke(Object o, String name, Object... args) throws Exception {
        Class<?> c = o.getClass();
        while (c != null) {
            for (Method m : c.getDeclaredMethods()) {
                if (!m.getName().equals(name) || m.getParameterCount() != args.length) continue;
                m.setAccessible(true);
                return m.invoke(o, args);
            }
            c = c.getSuperclass();
        }
        throw new NoSuchMethodException(name);
    }
}
