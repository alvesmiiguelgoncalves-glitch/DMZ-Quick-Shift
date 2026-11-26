package com.quickshift.server;

import com.dragonminez.common.config.ConfigManager;
import com.dragonminez.common.config.FormConfig;
import com.dragonminez.common.init.MainEffects;
import com.dragonminez.common.init.MainSounds;
import com.dragonminez.common.network.S2C.StatsSyncS2C;
import com.dragonminez.common.stats.StatsCapability;
import com.dragonminez.common.stats.StatsData;
import com.dragonminez.common.stats.StatsProvider;
import com.dragonminez.common.util.TransformationItemCostHelper;
import com.dragonminez.common.util.TransformationsHelper;
import com.quickshift.Fav;
import com.quickshift.QuickShiftMod;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.RegistryObject;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Modo rapido (servidor).
 *
 * No modo rapido o addon assume a tecla de transformar e a de destransformar do DMZ (o cliente "silencia"
 * essas teclas e manda pacotes para ca). Assim:
 *  - a troca vai DIRETO para a forma favorita (inclusive entre formas do mesmo grupo, ex.: SSJ God -> SSJ Blue);
 *  - cada troca guarda um historico proprio, e a destransformacao volta passo a passo por ele
 *    (o DMZ guarda so UMA forma anterior);
 *  - depois do ultimo favorito (3+ favoritos) segue a proxima forma normal do DMZ (SSJ3 -> SSJ4).
 */
@Mod.EventBusSubscriber(modid = QuickShiftMod.MODID)
public final class QuickShiftServer {
    private static final int MAX_HISTORY = 32;
    private static final Map<UUID, State> STATES = new HashMap<>();

    private record Snap(String fg, String fn, String sg, String sn) {}

    private static final class State {
        List<Fav> favs = List.of();
        int next = 0;
        final Deque<Snap> history = new ArrayDeque<>();
    }

    private QuickShiftServer() {}

    public static void setMode(ServerPlayer p, boolean on, List<Fav> favs) {
        if (!on || favs.isEmpty() || favs.size() > QuickShiftMod.MAX_FAVORITES) {
            STATES.remove(p.getUUID());
            return;
        }
        State old = STATES.get(p.getUUID());
        State s = new State();
        s.favs = List.copyOf(favs);
        if (old != null) {            // lista de favoritos mudou com o modo ligado: mantem o historico
            s.history.addAll(old.history);
        }
        STATES.put(p.getUUID(), s);
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        STATES.remove(e.getEntity().getUUID());
    }

    // ------------------------------------------------------------------ transformar

    public static void ascend(ServerPlayer p) {
        State s = STATES.get(p.getUUID());
        if (s == null) return;
        StatsProvider.get(StatsCapability.INSTANCE, p).ifPresent(stats -> doAscend(p, stats, s));
    }

    private static void doAscend(ServerPlayer p, StatsData stats, State s) {
        var ch = stats.getCharacter();
        List<Fav> f = s.favs;
        int n = f.size();

        // Ressincroniza o ponteiro com o estado real do jogador.
        if (!ch.hasActiveForm() && !ch.hasActiveStackForm()) {
            s.next = 0;
            s.history.clear();
        } else {
            int j = -1;
            for (int i = 0; i < n; i++) if (sat(ch, f.get(i))) j = i;
            if (j >= 0) s.next = nextAfter(ch, f, j);
        }

        if (s.next < n) {
            int idx = s.next;
            if (applyFav(p, stats, s, f, f.get(idx))) s.next = nextAfter(ch, f, idx);
        } else if (n > 2) {
            // Depois do ultimo favorito: proxima forma normal do DMZ (ex.: SSJ3 -> SSJ4).
            FormConfig.FormData nf = TransformationsHelper.getNextAvailableForm(stats);
            String g = TransformationsHelper.getTransformTargetGroup(stats);
            if (nf == null || g == null || g.isEmpty()) {
                msg(p, "§7Quick Shift: não há próxima forma");
            } else {
                applyBase(p, stats, s, g, nf.getName());
            }
        }
    }

    private static boolean applyFav(ServerPlayer p, StatsData stats, State s, List<Fav> f, Fav t) {
        var ch = stats.getCharacter();
        if (t.stack) {
            if (sat(ch, t)) return true;
            if (!TransformationsHelper.isSelectableStackForm(stats, t.group, t.name)) {
                msg(p, "§cQuick Shift: stack indisponível agora");
                return false;
            }
            if (ch.hasActiveForm()) {
                FormConfig fc = ConfigManager.getStackFormGroup(t.group);
                FormConfig.FormData sd = fc == null ? null : fc.getForm(t.name);
                FormConfig.FormData bd = ch.getActiveFormData();
                if (sd != null && bd != null
                        && !TransformationsHelper.areFormsCompatible(bd, ch.getActiveFormGroup(), sd, t.group)) {
                    msg(p, "§cQuick Shift: stack incompatível com a forma atual");
                    return false;
                }
            }
            push(s, ch);
            float[] snap = stats.snapshotMultiplierResources();
            ch.recordPreviousStackForm();
            ch.setActiveStackForm(t.group, t.name);
            TransformationItemCostHelper.clearStackFormDurationSecondsRemaining(p);
            if (!ch.getStackFormsUsedBefore().getFormGroup(t.group).contains(t.name)) {
                ch.getStackFormsUsedBefore().putForm(t.group, t.name);
            }
            stats.restoreMultiplierGains(p, snap);
            sound(p, MainSounds.INSTA_FORM_ON);
            StatsSyncS2C.sendRequested(p);
            return true;
        }

        // forma base
        if (sat(ch, t)) {
            // Ja esta nela: so tira o stack favorito que estiver por cima (Kaio-ken <-> SSJ).
            if (favoriteStackActive(ch, f)) {
                push(s, ch);
                clearStack(p, ch);
                sound(p, MainSounds.INSTA_FORM_OFF);
                StatsSyncS2C.sendRequested(p);
            }
            return true;
        }
        if (!TransformationsHelper.isSelectableForm(stats, t.group, t.name)) {
            msg(p, "§cQuick Shift: forma indisponível agora");
            return false;
        }
        boolean dropStack = favoriteStackActive(ch, f);
        applyBase(p, stats, s, t.group, t.name);
        if (dropStack) {
            clearStack(p, ch);
            StatsSyncS2C.sendRequested(p);
        }
        return true;
    }

    /** Define a forma base DIRETO (sem passar pela fila sequencial do DMZ). */
    private static void applyBase(ServerPlayer p, StatsData stats, State s, String group, String name) {
        var ch = stats.getCharacter();
        push(s, ch);
        float[] snap = stats.snapshotMultiplierResources();
        ch.recordPreviousForm();
        ch.setActiveForm(group, name);
        TransformationItemCostHelper.clearFormDurationSecondsRemaining(p);
        if (!ch.getFormsUsedBefore().getFormGroup(group).contains(name)) {
            ch.getFormsUsedBefore().putForm(group, name);
        }
        stats.restoreMultiplierGains(p, snap);
        sound(p, MainSounds.INSTA_FORM_ON);
        StatsSyncS2C.sendRequested(p);
    }

    // ------------------------------------------------------------------ destransformar

    public static void descend(ServerPlayer p) {
        State s = STATES.get(p.getUUID());
        if (s == null) return;
        StatsProvider.get(StatsCapability.INSTANCE, p).ifPresent(stats -> doDescend(p, stats, s));
    }

    private static void doDescend(ServerPlayer p, StatsData stats, State s) {
        var ch = stats.getCharacter();
        if (!ch.hasActiveForm() && !ch.hasActiveStackForm()) {
            s.history.clear();
            s.next = 0;
            return;
        }
        Snap sn = s.history.pollFirst();
        if (sn == null) {
            // Sem historico: comportamento simples (tira o stack, depois volta ao base).
            if (ch.hasActiveStackForm()) clearStack(p, ch);
            else TransformationsHelper.revertToBaseForm(p, stats);
        } else {
            // Forma base primeiro (revertToBase pode limpar o stack), depois o stack.
            if (sn.fn().isEmpty()) {
                if (ch.hasActiveForm()) TransformationsHelper.revertToBaseForm(p, stats);
            } else if (!(ch.hasActiveForm() && sn.fg().equals(ch.getActiveFormGroup())
                    && sn.fn().equals(ch.getActiveForm()))) {
                ch.setActiveForm(sn.fg(), sn.fn());
            }
            if (sn.sn().isEmpty()) {
                if (ch.hasActiveStackForm()) clearStack(p, ch);
            } else if (!(ch.hasActiveStackForm() && sn.sg().equals(ch.getActiveStackFormGroup())
                    && sn.sn().equals(ch.getActiveStackForm()))) {
                ch.setActiveStackForm(sn.sg(), sn.sn());
            }
        }
        sound(p, MainSounds.INSTA_FORM_OFF);
        StatsSyncS2C.sendRequested(p);
    }

    // ------------------------------------------------------------------ utilitarios

    private static void push(State s, com.dragonminez.common.stats.character.Character ch) {
        String fg = ch.hasActiveForm() ? ch.getActiveFormGroup() : "";
        String fn = ch.hasActiveForm() ? ch.getActiveForm() : "";
        String sg = ch.hasActiveStackForm() ? ch.getActiveStackFormGroup() : "";
        String sn = ch.hasActiveStackForm() ? ch.getActiveStackForm() : "";
        s.history.addFirst(new Snap(fg == null ? "" : fg, fn == null ? "" : fn, sg == null ? "" : sg, sn == null ? "" : sn));
        while (s.history.size() > MAX_HISTORY) s.history.removeLast();
    }

    private static void clearStack(ServerPlayer p, com.dragonminez.common.stats.character.Character ch) {
        ch.clearActiveStackForm(p);
        p.removeEffect(MainEffects.STACK_TRANSFORMED.get());
    }

    private static int nextAfter(com.dragonminez.common.stats.character.Character ch, List<Fav> f, int j) {
        int n = f.size();
        if (n == 1) return 1;
        if (n > 2) return j + 1;
        // Exatamente 2 favoritos: alterna entre eles.
        Fav a = f.get(0), b = f.get(1);
        if (a.stack != b.stack) {
            int stackIdx = a.stack ? 0 : 1;
            int baseIdx = 1 - stackIdx;
            return sat(ch, f.get(stackIdx)) ? baseIdx : stackIdx;
        }
        return 1 - j;
    }

    private static boolean favoriteStackActive(com.dragonminez.common.stats.character.Character ch, List<Fav> favs) {
        for (Fav f : favs) if (f.stack && sat(ch, f)) return true;
        return false;
    }

    private static boolean sat(com.dragonminez.common.stats.character.Character ch, Fav f) {
        if (f.stack) {
            return ch.hasActiveStackForm()
                    && f.group.equals(ch.getActiveStackFormGroup())
                    && f.name.equals(ch.getActiveStackForm());
        }
        return ch.hasActiveForm()
                && f.group.equals(ch.getActiveFormGroup())
                && f.name.equals(ch.getActiveForm());
    }

    private static void sound(ServerPlayer p, RegistryObject<SoundEvent> ev) {
        p.level().playSound(null, p.getX(), p.getY(), p.getZ(), ev.get(), SoundSource.PLAYERS, 1.0f, 1.0f);
    }

    private static void msg(ServerPlayer p, String text) {
        p.displayClientMessage(Component.literal(text), true);
    }
}
