package com.quickshift.server;

import com.dragonminez.common.network.S2C.StatsSyncS2C;
import com.dragonminez.common.stats.StatsCapability;
import com.dragonminez.common.stats.StatsData;
import com.dragonminez.common.stats.StatsProvider;
import com.dragonminez.common.stats.character.Status;
import com.dragonminez.common.stats.extras.ActionMode;
import com.dragonminez.common.util.TransformationsHelper;
import com.quickshift.Fav;
import com.quickshift.QuickShiftMod;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Logica do modo rapido (lado servidor).
 *
 * Ideia: o DMZ ja transforma o jogador na forma "selecionada" quando ele aperta a tecla de transformar.
 * Aqui so controlamos QUAL forma esta selecionada, seguindo a ordem dos favoritos.
 * Depois do ultimo favorito (com 3+ favoritos) paramos de mexer e o DMZ volta ao comportamento normal
 * (ex.: SSJ3 -> SSJ4). A destransformacao e a nativa do DMZ (SSJ4 -> SSJ3 -> SSJ -> ...).
 */
@Mod.EventBusSubscriber(modid = QuickShiftMod.MODID)
public final class QuickShiftServer {
    private static final Map<UUID, State> STATES = new HashMap<>();

    private static final class State {
        List<Fav> favs = List.of();
        int next = 0;       // indice do proximo favorito a ser selecionado
        String sig = "";    // assinatura do estado atual de formas (para detectar mudancas)
    }

    private QuickShiftServer() {}

    public static void setMode(ServerPlayer p, boolean on, List<Fav> favs) {
        if (!on || favs.isEmpty() || favs.size() > QuickShiftMod.MAX_FAVORITES) {
            STATES.remove(p.getUUID());
            return;
        }
        State s = new State();
        s.favs = List.copyOf(favs);
        STATES.put(p.getUUID(), s);
    }

    /** Jogador apertou a tecla de transformar: resolve o caso "stack sai, base permanece". */
    public static void advance(ServerPlayer p) {
        State s = STATES.get(p.getUUID());
        if (s == null) return;
        StatsProvider.get(StatsCapability.INSTANCE, p).ifPresent(stats -> {
            var ch = stats.getCharacter();
            if (s.next >= s.favs.size()) return;
            Fav target = s.favs.get(s.next);
            if (!target.stack && sat(ch, target) && favoriteStackActive(ch, s.favs)) {
                ch.clearActiveStackForm(p);
                StatsSyncS2C.sendRequested(p);
            }
        });
    }

    @SubscribeEvent
    public static void onTick(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || !(e.player instanceof ServerPlayer p)) return;
        if (p.tickCount % 4 != 0) return;
        State s = STATES.get(p.getUUID());
        if (s == null) return;
        StatsProvider.get(StatsCapability.INSTANCE, p).ifPresent(stats -> update(p, stats, s));
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        STATES.remove(e.getEntity().getUUID());
    }

    private static void update(ServerPlayer p, StatsData stats, State s) {
        var ch = stats.getCharacter();
        List<Fav> f = s.favs;
        int n = f.size();

        String sig = (ch.hasActiveForm() ? ch.getActiveFormGroup() + "/" + ch.getActiveForm() : "-")
                + "|" + (ch.hasActiveStackForm() ? ch.getActiveStackFormGroup() + "/" + ch.getActiveStackForm() : "-");

        if (!sig.equals(s.sig)) {
            s.sig = sig;
            if (!ch.hasActiveForm() && !ch.hasActiveStackForm()) {
                s.next = 0;
            } else {
                int j = -1;
                for (int i = 0; i < n; i++) if (sat(ch, f.get(i))) j = i;
                if (j >= 0) {
                    // Forma base favorita alcancada com Kaio-ken (favorito anterior) ativo: ele "perde a forma".
                    if (n > 2 && !f.get(j).stack) {
                        for (int i = 0; i < j; i++) {
                            if (f.get(i).stack && sat(ch, f.get(i))) {
                                ch.clearActiveStackForm(p);
                                StatsSyncS2C.sendRequested(p);
                                break;
                            }
                        }
                    }
                    s.next = nextAfter(ch, f, j);
                }
            }
        }

        if (s.next < n) select(p, stats, f.get(s.next));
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

    private static void select(ServerPlayer p, StatsData stats, Fav fav) {
        var ch = stats.getCharacter();
        Status st = stats.getStatus();
        if (fav.stack) {
            if (!TransformationsHelper.isSelectableStackForm(stats, fav.group, fav.name)) return;
            if (fav.group.equals(ch.getSelectedStackFormGroup()) && fav.name.equals(ch.getSelectedStackForm())) return;
            st.setSelectedAction(ActionMode.STACK);
            ch.setSelectedStackFormGroup(fav.group);
            ch.setSelectedStackForm(fav.name);
        } else {
            if (!TransformationsHelper.isSelectableForm(stats, fav.group, fav.name)) return;
            if (fav.group.equals(ch.getSelectedFormGroup()) && fav.name.equals(ch.getSelectedForm())) return;
            st.setSelectedAction(ActionMode.FORM);
            ch.setSelectedFormGroup(fav.group);
            ch.setSelectedForm(fav.name);
        }
        StatsSyncS2C.sendRequested(p);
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
}
