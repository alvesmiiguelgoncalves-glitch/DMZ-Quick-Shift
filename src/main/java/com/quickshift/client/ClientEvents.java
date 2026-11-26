package com.quickshift.client;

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
import com.quickshift.Net;
import com.quickshift.QuickShiftMod;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.ScreenEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

@Mod.EventBusSubscriber(modid = QuickShiftMod.MODID, value = Dist.CLIENT)
public final class ClientEvents {
    private static final int GOLD = 0xFFD700;
    private static boolean quickMode = false;
    private static boolean ascendWasDown = false;
    private static boolean descendWasDown = false;

    private ClientEvents() {}

    // ------------------------------------------------------------------ teclas

    /**
     * Roda ANTES do DMZ (prioridade maxima). No modo rapido, le o estado FISICO das teclas de transformar /
     * destransformar, manda para o servidor e "silencia" essas teclas para o DMZ nao agir junto.
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onClientTick(TickEvent.ClientTickEvent e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) {
            quickMode = false;
            return;
        }

        if (e.phase == TickEvent.Phase.START) {
            while (ClientModEvents.TOGGLE_KEY.consumeClick()) toggleMode(mc);

            boolean free = mc.screen == null && !physicalDown(mc, KeyBinds.SECOND_FUNCTION_KEY);
            boolean ascDown = quickMode && free
                    && (physicalDown(mc, KeyBinds.ACTION_KEY) || physicalDown(mc, KeyBinds.INSTANT_TRANSFORM));
            boolean desDown = quickMode && free && physicalDown(mc, KeyBinds.DESCEND);

            if (ascDown && !ascendWasDown) {
                Net.CHANNEL.sendToServer(new Net.ActionPacket(Net.ActionPacket.ASCEND));
            }
            if (desDown && !descendWasDown) {
                Net.CHANNEL.sendToServer(new Net.ActionPacket(Net.ActionPacket.DESCEND));
            }
            ascendWasDown = ascDown;
            descendWasDown = desDown;
        }

        if (quickMode && mc.screen == null) {
            silence(KeyBinds.ACTION_KEY);
            silence(KeyBinds.INSTANT_TRANSFORM);
            silence(KeyBinds.DESCEND);
        }
    }

    private static void toggleMode(Minecraft mc) {
        if (!quickMode) {
            if (FavoriteStore.get().isEmpty()) {
                msg(mc, "§cQuick Shift: favorite formas no menu de Habilidades (botão direito).");
                return;
            }
            quickMode = true;
            Net.CHANNEL.sendToServer(new Net.ModePacket(true, new ArrayList<>(FavoriteStore.get())));
            msg(mc, "§6Quick Shift: modo rápido ATIVADO");
        } else {
            quickMode = false;
            ascendWasDown = false;
            descendWasDown = false;
            Net.CHANNEL.sendToServer(new Net.ModePacket(false, List.of()));
            msg(mc, "§7Quick Shift: modo normal");
        }
    }

    private static void silence(KeyMapping km) {
        km.setDown(false);
        while (km.consumeClick()) {
            // descarta cliques acumulados
        }
    }

    private static boolean physicalDown(Minecraft mc, KeyMapping km) {
        InputConstants.Key k = km.getKey();
        long window = mc.getWindow().getWindow();
        if (k.getType() == InputConstants.Type.MOUSE) {
            return GLFW.glfwGetMouseButton(window, k.getValue()) == GLFW.GLFW_PRESS;
        }
        if (k.getType() == InputConstants.Type.KEYSYM) {
            return InputConstants.isKeyDown(window, k.getValue());
        }
        return false;
    }

    private static void msg(Minecraft mc, String text) {
        if (mc.player != null) mc.player.displayClientMessage(Component.literal(text), true);
    }

    @SubscribeEvent
    public static void onHud(RenderGuiEvent.Post e) {
        if (!quickMode) return;
        GuiGraphics g = e.getGuiGraphics();
        Minecraft mc = Minecraft.getInstance();
        String text = "★ Quick Shift";
        int w = mc.font.width(text);
        g.drawString(mc.font, text, (g.guiWidth() - w) / 2, 4, GOLD, true);
    }

    // ------------------------------------------------------------------ menu de Habilidades

    /** Clique direito numa forma = favoritar / desfavoritar. */
    @SubscribeEvent
    public static void onMouseClick(ScreenEvent.MouseButtonPressed.Pre e) {
        if (!(e.getScreen() instanceof SkillsMenuScreen screen) || e.getButton() != 1) return;
        try {
            if (!"FORMS".equals(String.valueOf(field(screen, "currentCategory")))) return;

            // O menu desenha tudo numa escala propria: o mouse precisa ser convertido para as
            // coordenadas dele (toUiX/toUiY), igual ao clique esquerdo nativo faz.
            double ux = ((Number) invoke(screen, "toUiX", e.getMouseX())).doubleValue();
            double uy = ((Number) invoke(screen, "toUiY", e.getMouseY())).doubleValue();
            Object node = invoke(screen, "getHoveredFormNode", ux, uy);
            if (node == null) return;

            String group = (String) field(node, "group");
            FormConfig.FormData data = (FormConfig.FormData) field(node, "data");
            if (group == null || data == null) return;
            String name = data.getName();
            boolean stack = ConfigManager.getStackFormGroup(group) != null;

            Minecraft mc = Minecraft.getInstance();
            List<Fav> favs = FavoriteStore.get();
            Fav fav = new Fav(group, name, stack);

            if (favs.contains(fav)) {
                favs.remove(fav);
                msg(mc, "§7Quick Shift: forma removida dos favoritos");
            } else {
                if (favs.size() >= QuickShiftMod.MAX_FAVORITES) {
                    msg(mc, "§cQuick Shift: máximo de " + QuickShiftMod.MAX_FAVORITES + " favoritos");
                    e.setCanceled(true);
                    return;
                }
                StatsData stats = StatsProvider.get(StatsCapability.INSTANCE, mc.player).orElse(null);
                boolean ok = stats != null && (stack
                        ? TransformationsHelper.isSelectableStackForm(stats, group, name)
                        : TransformationsHelper.isSelectableForm(stats, group, name));
                if (!ok) {
                    msg(mc, "§cQuick Shift: essa forma ainda não está liberada");
                    e.setCanceled(true);
                    return;
                }
                favs.add(fav);
                msg(mc, "§6Quick Shift: favorito #" + favs.size());
            }
            FavoriteStore.save();
            if (quickMode) {
                if (favs.isEmpty()) {
                    quickMode = false;
                    Net.CHANNEL.sendToServer(new Net.ModePacket(false, List.of()));
                } else {
                    Net.CHANNEL.sendToServer(new Net.ModePacket(true, new ArrayList<>(favs)));
                }
            }
            e.setCanceled(true);
        } catch (Throwable t) {
            // Nunca derrubar o menu do DMZ por causa do addon.
        }
    }

    /** Desenha "1★", "2★"... em dourado no canto de cada forma favorita. */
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
                    // nodeScreenX/Y = centro da forma, em coordenadas do menu (que usa escala propria).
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
            // ignora: so deixa de desenhar a estrelinha
        }
    }

    // ------------------------------------------------------------------ reflexao (campos/metodos privados do DMZ)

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
