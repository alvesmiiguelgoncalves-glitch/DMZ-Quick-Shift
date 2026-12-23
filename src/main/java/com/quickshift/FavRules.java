package com.quickshift;

import com.dragonminez.common.config.ConfigManager;
import com.dragonminez.common.config.FormConfig;
import com.dragonminez.common.stats.StatsData;
import net.minecraft.network.chat.Component;

/** Rules for a form to be favoritable (used on the client and validated again on the server). */
public final class FavRules {
    private FavRules() {}

    /** null if the mastery is enough; otherwise a message explaining why not. */
    public static Component masteryError(StatsData stats, Fav fav) {
        int need = QSConfig.minMasteryPercent();
        if (need <= 0) return null;
        var ch = stats.getCharacter();
        FormConfig.FormData data = lookup(ch, fav);
        if (data == null) return null;
        Double max = data.getMaxMastery();
        if (max == null || max <= 0) return null;
        double cur = fav.stack
                ? ch.getStackFormMasteries().getMastery(fav.group, fav.name)
                : ch.getFormMasteries().getMastery(fav.group, fav.name);
        double pct = cur / max * 100.0;
        if (pct + 1e-9 >= need) return null;
        return Component.translatable("msg.dmzquickshift.mastery", String.format("%.0f", pct), need);
    }

    private static FormConfig.FormData lookup(com.dragonminez.common.stats.character.Character ch, Fav fav) {
        if (fav.stack) {
            FormConfig fc = ConfigManager.getStackFormGroup(fav.group);
            return fc == null ? null : fc.getForm(fav.name);
        }
        String[] races = {ch.getRaceName(), ch.getRace()};
        for (String race : races) {
            if (race == null) continue;
            FormConfig fc = ConfigManager.getFormGroup(race, fav.group);
            if (fc == null) continue;
            FormConfig.FormData d = fc.getForm(fav.name);
            if (d != null) return d;
        }
        return null;
    }
}
