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
import net.minecraft.ChatFormatting;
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
 * Quick mode (server side).
 *
 * At every moment the addon knows which favorite is NEXT (the "target"). It points the DMZ form selector at the
 * target and asks DMZ itself whether its native transformation (slow G / instant) reaches that form:
 *  - it does     -> DMZ handles it (animation, slow charge, etc.) and the addon only follows the result;
 *  - it does not (e.g. going back from SSJ Blue to SSJ God, same group) -> the addon takes the key and switches directly.
 * Descending is always handled by the addon, with its own history (DMZ only keeps 1 previous form).
 * After the last favorite (3+ favorites) DMZ goes back to normal (its own form selector).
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
        Snap last = null;                 // last seen state (to detect a native transformation)
        boolean owns = false;             // does the addon own the transform key?
        boolean ownsSent = false;
        long lastActionTick = -100;       // avoids two addon switches back to back
        final Deque<Snap> history = new ArrayDeque<>();
    }

    private QuickShiftServer() {}

    public static void setMode(ServerPlayer p, boolean on, List<Fav> favs) {
        if (!on || favs.isEmpty() || favs.size() > QuickShiftMod.HARD_MAX_FAVORITES) {
            STATES.remove(p.getUUID());
            return;
        }
        StatsProvider.get(StatsCapability.INSTANCE, p).ifPresent(stats -> {
            // The server validates again: favorites limit and minimum mastery (server config).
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
            else loadHistory(p, s);          // the history survives leaving and re-entering the game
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

    // ------------------------------------------------------------------ tick: follows native DMZ and points at the target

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

    /** DMZ transformed the player by itself (slow G / instant): stores history and advances the pointer. */
    private static void afterNativeChange(ServerPlayer p, StatsData stats, State s, Snap before, Snap cur) {
        var ch = stats.getCharacter();
        List<Fav> f = s.favs;
        pushSnap(s, before);
        s.lastActionTick = p.level().getGameTime();

        // Unexpected native result (e.g. SSJ2 in the middle because the key was pressed before the notice reached
        // the client): fix it straight to the target, without storing the intermediate form in the history.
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
        if (j < 0) return;   // form outside the favorites (e.g. SSJ4 after the last one): the pointer stays as it is

        if (baseChanged && favoriteStackActive(ch, f)) {
            // Reached a favorite base form: the favorite stack (Kaio-ken) is dropped.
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
            owns = false;                       // after the last favorite: normal DMZ
        } else {
            Fav d = f.get(s.next);
            if (sat(ch, d)) {
                owns = true;                    // already there: only the addon can remove the stack (Kaio-ken <-> SSJ)
            } else if (!selectable(stats, d)) {
                owns = false;
            } else {
                steer(p, stats, d);
                // Favorite base form with a favorite stack (Kaio-ken) on top: the addon switches AND removes the
                // stack in the SAME tick. If native DMZ switched and the addon removed the stack later, the client
                // would see 2 changes back to back and DMZ's smooth transition (from the previous look) would be lost.
                owns = !nativeReaches(stats, ch, d) || (!d.stack && favoriteStackActive(ch, f));
            }
        }

        if (owns != s.owns || !s.ownsSent) {
            s.owns = owns;
            s.ownsSent = true;
            Net.CHANNEL.send(PacketDistributor.PLAYER.with(() -> p), new Net.OwnsPacket(owns));
        }
    }

    /** Points the DMZ form selector at the target (the player's own selection is ignored in quick mode). */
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

    /** Would DMZ, in its own way, transform exactly into the target? */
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

    // ------------------------------------------------------------------ return to base form

    /** "Return to Base Form" key: drops every form and stack at once. Works in and out of quick mode. */
    public static void returnToBase(ServerPlayer p) {
        StatsProvider.get(StatsCapability.INSTANCE, p).ifPresent(stats -> {
            var ch = stats.getCharacter();
            boolean any = ch.hasActiveForm() || ch.hasActiveStackForm();
            if (ch.hasActiveStackForm()) clearStack(p, ch);
            if (ch.hasActiveForm()) TransformationsHelper.revertToBaseForm(p, stats);
            if (any) {
                sound(p, MainSounds.INSTA_FORM_OFF);
                StatsSyncS2C.sendRequested(p);
            }
            State s = STATES.get(p.getUUID());
            if (s != null) {
                s.history.clear();
                s.next = 0;
                s.last = snap(ch);
                saveHistory(p, s);
            } else {
                p.getPersistentData().remove(HISTORY_KEY);
            }
        });
    }

    // ------------------------------------------------------------------ transform (only when native DMZ cannot reach it)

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
        steerAndFlag(p, stats, s);   // tell the client RIGHT NOW (shrinks the race window)
    }

    private static boolean applyFav(ServerPlayer p, StatsData stats, State s, List<Fav> f, Fav t, boolean record) {
        var ch = stats.getCharacter();
        if (t.stack) {
            if (sat(ch, t)) return true;
            if (!TransformationsHelper.isSelectableStackForm(stats, t.group, t.name)) {
                msg(p, "stack_unavailable");
                return false;
            }
            if (ch.hasActiveForm()) {
                FormConfig fc = ConfigManager.getStackFormGroup(t.group);
                FormConfig.FormData sd = fc == null ? null : fc.getForm(t.name);
                FormConfig.FormData bd = ch.getActiveFormData();
                if (sd != null && bd != null
                        && !TransformationsHelper.areFormsCompatible(bd, ch.getActiveFormGroup(), sd, t.group)) {
                    msg(p, "stack_incompatible");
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

        // base form
        if (sat(ch, t)) {
            // Already in it: just removes the favorite stack on top (Kaio-ken <-> SSJ).
            if (favoriteStackActive(ch, f)) {
                if (record) pushSnap(s, snap(ch));
                clearStack(p, ch);
                sound(p, MainSounds.INSTA_FORM_OFF);
                StatsSyncS2C.sendRequested(p);
            }
            return true;
        }
        if (!TransformationsHelper.isSelectableForm(stats, t.group, t.name)) {
            msg(p, "form_unavailable");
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

    // ------------------------------------------------------------------ descend (always the addon)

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
            // No history: removes the stack; then goes back to base.
            if (ch.hasActiveStackForm()) clearStack(p, ch);
            else TransformationsHelper.revertToBaseForm(p, stats);
        } else {
            // Base form first (revertToBase may clear the stack), then the stack.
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

    // ------------------------------------------------------------------ helpers

    /** The history is stored in the player's data (NBT), so it is still there after leaving and re-entering the game. */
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

    /** Points the pointer at the favorite after the highest one the player is already using. */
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
        // Exactly 2 favorites: alternate between them.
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

    /** Translatable action-bar message (keys live in assets/dmzquickshift/lang). */
    private static void msg(ServerPlayer p, String key) {
        p.displayClientMessage(Component.translatable("msg.dmzquickshift." + key).withStyle(ChatFormatting.RED), true);
    }
}
