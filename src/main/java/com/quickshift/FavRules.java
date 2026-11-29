package com.quickshift;

import com.dragonminez.common.config.ConfigManager;
import com.dragonminez.common.config.FormConfig;
import com.dragonminez.common.stats.StatsData;

/** Regras para uma forma poder ser favoritada (usadas no cliente e validadas de novo no servidor). */
public final class FavRules {
    private FavRules() {}

    /** null se a maestria for suficiente; senao, uma mensagem explicando. */
    public static String masteryError(StatsData stats, Fav fav) {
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
        return String.format("maestria %.0f%% (precisa de %d%%)", pct, need);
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
