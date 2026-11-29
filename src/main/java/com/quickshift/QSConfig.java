package com.quickshift;

import net.minecraftforge.common.ForgeConfigSpec;

/** Configuracoes (config/dmzquickshift-common.toml; tambem editaveis em Mods > DMZ: Quick Shift > Config). */
public final class QSConfig {
    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.IntValue MAX_FAVORITES;
    public static final ForgeConfigSpec.IntValue MIN_MASTERY_PERCENT;

    static {
        ForgeConfigSpec.Builder b = new ForgeConfigSpec.Builder();
        b.push("quickshift");
        MAX_FAVORITES = b.comment("Quantidade maxima de formas favoritas (1 a 8).")
                .defineInRange("maxFavorites", 4, 1, 8);
        MIN_MASTERY_PERCENT = b.comment("Maestria minima (em % da maestria maxima da forma) para poder favoritar uma forma. 0 = sem requisito.")
                .defineInRange("minMasteryPercent", 0, 0, 100);
        b.pop();
        SPEC = b.build();
    }

    private QSConfig() {}

    public static int maxFavorites() {
        try {
            return MAX_FAVORITES.get();
        } catch (IllegalStateException e) {
            return 4;
        }
    }

    public static int minMasteryPercent() {
        try {
            return MIN_MASTERY_PERCENT.get();
        } catch (IllegalStateException e) {
            return 0;
        }
    }
}
