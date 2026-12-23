package com.quickshift;

import net.minecraftforge.common.ForgeConfigSpec;

/** Settings (config/dmzquickshift-common.toml; also editable in Mods > DMZ: Quick Shift > Config). */
public final class QSConfig {
    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.IntValue MAX_FAVORITES;
    public static final ForgeConfigSpec.IntValue MIN_MASTERY_PERCENT;

    static {
        ForgeConfigSpec.Builder b = new ForgeConfigSpec.Builder();
        b.push("quickshift");
        MAX_FAVORITES = b.comment("Maximum number of favorite forms (1 to 8).")
                .defineInRange("maxFavorites", 4, 1, 8);
        MIN_MASTERY_PERCENT = b.comment("Minimum mastery (as a % of the form's maximum mastery) needed to favorite a form. 0 = no requirement.")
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
