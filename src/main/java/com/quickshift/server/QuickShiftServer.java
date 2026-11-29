package com.quickshift.server;

import com.dragonminez.common.config.ConfigManager;
import com.dragonminez.common.config.FormConfig;
import com.dragonminez.common.init.MainEffects;
import com.dragonminez.common.init.MainSounds;
import com.dragonminez.common.network.S2C.StatsSyncS2C;
import com.dragonminez.common.stats.StatsCapability;
import com.dragonminez.common.stats.StatsData;
import com.dragonminez.common.stats.StatsProvider;
import com.dragonminez.common.stats.character.Status;
import com.dragonminez.common.stats.extras.ActionMode;
import com.dragonminez.common.util.TransformationItemCostHelper;
import com.dragonminez.common.util.TransformationsHelper;
import com.quickshift.FavRules;
import com.quickshift.Fav;
import com.quickshift.QSConfig;
import com.quickshift.Net;
import com.quickshift.QuickShiftMod;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;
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
 * A cada instante o addon sabe qual e o PROXIMO favorito (o "alvo"). Ele aponta o seletor do DMZ para o alvo
 * e pergunta ao proprio DMZ se a transformacao nativa (G lento / instantanea) chega naquela forma:
 *  - chega  -> o DMZ cuida (animacao, carga lenta, etc.) e o addon so acompanha o resultado;
 *  - nao chega (ex.: voltar do SSJ Blue para o SSJ God, mesmo grupo) -> o addon assume a tecla e troca direto.
 * A destransformacao e sempre do addon, com historico proprio (o DMZ guarda so 1 forma anterior).
 * Depois do ultimo favorito (3+ favoritos) o DMZ volta ao normal (seletor de formas dele).
 */
@Mod.EventBusSubscriber(modid = QuickShiftMod.MODID)
public final class QuickShiftServer {
    private static final int MAX_HISTORY = 32;
    private static final String HISTORY_KEY = "dmzquickshift_history";
    private static final Map<UUID, State> STATES = new HashMap<>();

    private record Snap(String fg, String fn, String sg, String sn) {
        boolean hasForm() { return !fn.isEmpty(); }
        boolean hasStack() { return !sn.isEmpty(); }
        boolean empty() { return !hasForm() && !hasStack(); }
    }

    private static final class State {
        List<Fav> favs = List.of();
        int next = 0;
        Snap last = null;                 // ultimo estado visto (para detectar transformacao nativa)
        boolean owns = false;             // o addon cuida da tecla de transformar?
        boolean ownsSent = false;
        long lastActionTick = -100;       // evita 2 trocas do addon coladas
        final Deque<Snap> history = new ArrayDeque<>();
    }

    private QuickShiftServer() {}

    public static void setMode(ServerPlayer p, boolean on, List<Fav> favs) {
        if (!on || favs.isEmpty() || favs.size() > QuickShiftMod.HARD_MAX_FAVORITES) {
            STATES.remove(p.getUUID());
            return;
        }
        StatsProvider.get(StatsCapability.INSTANCE, p).ifPresent(stats -> {
            // O servidor revalida: limite de favoritos e maestria minima (config do servidor).
            List<Fav> ok = new java.util.ArrayList<>();
            for (Fav f : favs) {
                if (ok.size() >= QSConfig.maxFavorites()) break;
                if (FavRules.masteryError(stats, f) == null) ok.add(f);
            }
            if (ok.isEmpty()) {
                STATES.remove(p.getUUID());
                return;
            }
            State old = STATES.get(p.getUUID());
            State s = new State();
            s.favs = List.copyOf(ok);
            if (old != null) s.history.addAll(old.history);
            else loadHistory(p, s);          // o historico sobrevive a sair e entrar no jogo
            STATES.put(p.getUUID(), s);
            s.last = snap(stats.getCharacter());
            if (s.last.empty()) s.history.clear();
            saveHistory(p, s);
            resync(stats.getCharacter(), s);
        });
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        STATES.remove(e.getEntity().getUUID());
    }

    // ------------------------------------------------------------------ tick: acompanha o DMZ nativo e aponta o alvo

    @SubscribeEvent
    public static void onTick(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || !(e.player instanceof ServerPlayer p)) return;
        State s = STATES.get(p.getUUID());
        if (s == null) return;
        StatsProvider.get(StatsCapability.INSTANCE, p).ifPresent(stats -> tick(p, stats, s));
    }

    private static void tick(ServerPlayer p, StatsData stats, State s) {
        var ch = stats.getCharacter();
        Snap cur = snap(ch);
        if (s.last == null) s.last = cur;

        if (!cur.equals(s.last)) {
            Snap before = s.last;
            s.last = cur;
            if (cur.empty()) {
                s.history.clear();
                s.next = 0;
            } else {
                afterNativeChange(p, stats, s, before, cur);
            }
            saveHistory(p, s);
        }
        steerAndFlag(p, stats, s);
    }

    /** O DMZ transformou o jogador sozinho (G lento / instantanea): guarda historico e avanca o ponteiro. */
    private static void afterNativeChange(ServerPlayer p, StatsData stats, State s, Snap before, Snap cur) {
        var ch = stats.getCharacter();
        List<Fav> f = s.favs;
        pushSnap(s, before);
        s.lastActionTick = p.level().getGameTime();

        // Resultado nativo inesperado (ex.: SSJ2 no meio do caminho porque a tecla foi apertada antes do aviso
        // chegar ao cliente): corrige direto para o alvo, sem guardar a forma intermediaria no historico.
        if (s.next < f.size()) {
            Fav target = f.get(s.next);
            boolean hit = target.stack
                    ? target.group.equals(cur.sg()) && target.name.equals(cur.sn())
                    : target.group.equals(cur.fg()) && target.name.equals(cur.fn());
            if (!hit) {
                int idx = s.next;
                if (applyFav(p, stats, s, f, target, false)) {
                    s.next = nextAfter(ch, f, idx);
                    s.last = snap(ch);
                    return;
                }
            }
        }

        boolean baseChanged = !(before.fg().equals(cur.fg()) && before.fn().equals(cur.fn()));
        boolean stackChanged = !(before.sg().equals(cur.sg()) && before.sn().equals(cur.sn()));
        int j = -1;
        if (baseChanged) j = indexOf(f, false, cur.fg(), cur.fn());
        else if (stackChanged) j = indexOf(f, true, cur.sg(), cur.sn());
        if (j < 0) return;   // forma fora dos favoritos (ex.: SSJ4 depois do ultimo): ponteiro fica como esta

        if (baseChanged && favoriteStackActive(ch, f)) {
            // Chegou numa forma base favorita: o stack favorito (Kaio-ken) perde a forma.
            clearStack(p, ch);
            StatsSyncS2C.sendRequested(p);
            s.last = snap(ch);
        }
        s.next = nextAfter(ch, f, j);
    }

    private static void steerAndFlag(ServerPlayer p, StatsData stats, State s) {
        var ch = stats.getCharacter();
        List<Fav> f = s.favs;
        int n = f.size();
        boolean owns;

        if (s.next >= n) {
            owns = false;                       // depois do ultimo favorito: DMZ normal
        } else {
            Fav d = f.get(s.next);
            if (sat(ch, d)) {
                owns = true;                    // ja esta nela: so o addon sabe tirar o stack (Kaio-ken <-> SSJ)
            } else if (!selectable(stats, d)) {
                owns = false;
            } else {
                steer(p, stats, d);
                // Base favorita com stack favorito (Kaio-ken) por cima: o addon troca E tira o stack no MESMO tick.
                // Se o DMZ nativo fizesse a troca e o addon tirasse o stack depois, o cliente veria 2 mudancas
                // coladas e a transicao suave do DMZ (que parte da forma anterior) se perderia.
                owns = !nativeReaches(stats, ch, d) || (!d.stack && favoriteStackActive(ch, f));
            }
        }

        if (owns != s.owns || !s.ownsSent) {
            s.owns = owns;
            s.ownsSent = true;
            Net.CHANNEL.send(PacketDistributor.PLAYER.with(() -> p), new Net.OwnsPacket(owns));
        }
    }

    /** Aponta o seletor de formas do DMZ para o alvo (o seletor do jogador e ignorado no modo rapido). */
    private static void steer(ServerPlayer p, StatsData stats, Fav fav) {
        var ch = stats.getCharacter();
        Status st = stats.getStatus();
        boolean dirty = false;
        if (fav.stack) {
            if (!(fav.group.equals(ch.getSelectedStackFormGroup()) && fav.name.equals(ch.getSelectedStackForm()))) {
                ch.setSelectedStackFormGroup(fav.group);
                ch.setSelectedStackForm(fav.name);
                dirty = true;
            }
            if (st.getSelectedAction() != ActionMode.STACK) {
                st.setSelectedAction(ActionMode.STACK);
                dirty = true;
            }
        } else {
            if (!(fav.group.equals(ch.getSelectedFormGroup()) && fav.name.equals(ch.getSelectedForm()))) {
                ch.setSelectedFormGroup(fav.group);
                ch.setSelectedForm(fav.name);
                dirty = true;
            }
            if (st.getSelectedAction() != ActionMode.FORM) {
                st.setSelectedAction(ActionMode.FORM);
                dirty = true;
            }
        }
        if (dirty) StatsSyncS2C.sendRequested(p);
    }

    /** O DMZ, do jeito dele, transformaria exatamente no alvo? */
    private static boolean nativeReaches(StatsData stats, com.dragonminez.common.stats.character.Character ch, Fav d) {
        if (d.stack) {
            FormConfig.FormData nf = TransformationsHelper.getNextAvailableStackForm(stats);
            return nf != null && d.name.equals(nf.getName()) && d.group.equals(ch.getSelectedStackFormGroup());
        }
        FormConfig.FormData nf = TransformationsHelper.getNextAvailableForm(stats);
        String g = TransformationsHelper.getTransformTargetGroup(stats);
        return nf != null && g != null && g.equals(d.group) && d.name.equals(nf.getName());
    }

    private static boolean selectable(StatsData stats, Fav d) {
        return d.stack
                ? TransformationsHelper.isSelectableStackForm(stats, d.group, d.name)
                : TransformationsHelper.isSelectableForm(stats, d.group, d.name);
    }

    // ------------------------------------------------------------------ transformar (so quando o DMZ nativo nao alcanca)

    public static void ascend(ServerPlayer p) {
        State s = STATES.get(p.getUUID());
        if (s == null || !s.owns) return;
        if (p.level().getGameTime() - s.lastActionTick < 3) return;
        StatsProvider.get(StatsCapability.INSTANCE, p).ifPresent(stats -> doAscend(p, stats, s));
        saveHistory(p, s);
    }

    private static void doAscend(ServerPlayer p, StatsData stats, State s) {
        var ch = stats.getCharacter();
        List<Fav> f = s.favs;
        if (s.next >= f.size()) return;

        int idx = s.next;
        if (applyFav(p, stats, s, f, f.get(idx), true)) s.next = nextAfter(ch, f, idx);
        s.last = snap(ch);
        s.lastActionTick = p.level().getGameTime();
        steerAndFlag(p, stats, s);   // avisa o cliente NA HORA (reduz a janela de corrida)
    }

    private static boolean applyFav(ServerPlayer p, StatsData stats, State s, List<Fav> f, Fav t, boolean record) {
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
            if (record) pushSnap(s, snap(ch));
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
                if (record) pushSnap(s, snap(ch));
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
        if (record) pushSnap(s, snap(ch));
        float[] snap = stats.snapshotMultiplierResources();
        ch.recordPreviousForm();
        ch.setActiveForm(t.group, t.name);
        TransformationItemCostHelper.clearFormDurationSecondsRemaining(p);
        if (!ch.getFormsUsedBefore().getFormGroup(t.group).contains(t.name)) {
            ch.getFormsUsedBefore().putForm(t.group, t.name);
        }
        stats.restoreMultiplierGains(p, snap);
        if (dropStack) clearStack(p, ch);
        sound(p, MainSounds.INSTA_FORM_ON);
        StatsSyncS2C.sendRequested(p);
        return true;
    }

    // ------------------------------------------------------------------ destransformar (sempre do addon)

    public static void descend(ServerPlayer p) {
        State s = STATES.get(p.getUUID());
        if (s == null) return;
        StatsProvider.get(StatsCapability.INSTANCE, p).ifPresent(stats -> doDescend(p, stats, s));
        saveHistory(p, s);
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
            // Sem historico: tira o stack; depois volta ao base.
            if (ch.hasActiveStackForm()) clearStack(p, ch);
            else TransformationsHelper.revertToBaseForm(p, stats);
        } else {
            // Forma base primeiro (revertToBase pode limpar o stack), depois o stack.
            if (!sn.hasForm()) {
                if (ch.hasActiveForm()) TransformationsHelper.revertToBaseForm(p, stats);
            } else if (!(ch.hasActiveForm() && sn.fg().equals(ch.getActiveFormGroup())
                    && sn.fn().equals(ch.getActiveForm()))) {
                ch.setActiveForm(sn.fg(), sn.fn());
            }
            if (!sn.hasStack()) {
                if (ch.hasActiveStackForm()) clearStack(p, ch);
            } else if (!(ch.hasActiveStackForm() && sn.sg().equals(ch.getActiveStackFormGroup())
                    && sn.sn().equals(ch.getActiveStackForm()))) {
                ch.setActiveStackForm(sn.sg(), sn.sn());
            }
        }
        sound(p, MainSounds.INSTA_FORM_OFF);
        StatsSyncS2C.sendRequested(p);
        s.last = snap(ch);
        if (s.last.empty()) {
            s.history.clear();
            s.next = 0;
        } else {
            resync(ch, s);
        }
        s.lastActionTick = p.level().getGameTime();
        steerAndFlag(p, stats, s);
    }

    // ------------------------------------------------------------------ utilitarios

    /** O historico fica nos dados do jogador (NBT), entao continua la depois de sair e entrar no jogo. */
    private static void saveHistory(ServerPlayer p, State s) {
        ListTag list = new ListTag();
        for (Snap sn : s.history) {
            CompoundTag c = new CompoundTag();
            c.putString("fg", sn.fg());
            c.putString("fn", sn.fn());
            c.putString("sg", sn.sg());
            c.putString("sn", sn.sn());
            list.add(c);
        }
        if (list.isEmpty()) p.getPersistentData().remove(HISTORY_KEY);
        else p.getPersistentData().put(HISTORY_KEY, list);
    }

    private static void loadHistory(ServerPlayer p, State s) {
        ListTag list = p.getPersistentData().getList(HISTORY_KEY, Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size() && s.history.size() < MAX_HISTORY; i++) {
            CompoundTag c = list.getCompound(i);
            s.history.addLast(new Snap(c.getString("fg"), c.getString("fn"), c.getString("sg"), c.getString("sn")));
        }
    }

    private static Snap snap(com.dragonminez.common.stats.character.Character ch) {
        String fg = ch.hasActiveForm() ? ch.getActiveFormGroup() : "";
        String fn = ch.hasActiveForm() ? ch.getActiveForm() : "";
        String sg = ch.hasActiveStackForm() ? ch.getActiveStackFormGroup() : "";
        String sn = ch.hasActiveStackForm() ? ch.getActiveStackForm() : "";
        return new Snap(nz(fg), nz(fn), nz(sg), nz(sn));
    }

    private static String nz(String v) {
        return v == null ? "" : v;
    }

    private static void pushSnap(State s, Snap snap) {
        s.history.addFirst(snap);
        while (s.history.size() > MAX_HISTORY) s.history.removeLast();
    }

    /** Aponta o ponteiro para o favorito seguinte ao mais alto que o jogador ja esta usando. */
    private static void resync(com.dragonminez.common.stats.character.Character ch, State s) {
        List<Fav> f = s.favs;
        if (!ch.hasActiveForm() && !ch.hasActiveStackForm()) {
            s.next = 0;
            return;
        }
        int j = -1;
        for (int i = 0; i < f.size(); i++) if (sat(ch, f.get(i))) j = i;
        if (j >= 0) s.next = nextAfter(ch, f, j);
    }

    private static int indexOf(List<Fav> f, boolean stack, String group, String name) {
        for (int i = 0; i < f.size(); i++) {
            Fav x = f.get(i);
            if (x.stack == stack && x.group.equals(group) && x.name.equals(name)) return i;
        }
        return -1;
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
