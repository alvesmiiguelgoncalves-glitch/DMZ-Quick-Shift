package com.quickshift;

import net.minecraftforge.common.ForgeConfigSpec;

/** Settings (config/dmzquickshift-common.toml; also editable in Mods > DMZ: Quick Shift > Config). */
public final class QSConfig {
    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.IntValue MAX_FAVORITES;
    public static final ForgeConfigSpec.IntValue MIN_MASTERY_PERCENT;

    /** Client-only visual options (config/dmzquickshift-client.toml). */
    public static final ForgeConfigSpec CLIENT_SPEC;
    public static final ForgeConfigSpec.BooleanValue SHOW_CAPTION;
    public static final ForgeConfigSpec.BooleanValue SHOW_INDICATOR;

    static {
        ForgeConfigSpec.Builder b = new ForgeConfigSpec.Builder();
        b.push("quickshift");
        MAX_FAVORITES = b.comment("Maximum number of favorite forms (1 to 8).")
                .defineInRange("maxFavorites", 4, 1, 8);
        MIN_MASTERY_PERCENT = b.comment("Minimum mastery (as a % of the form's maximum mastery) needed to favorite a form. 0 = no requirement.")
                .defineInRange("minMasteryPercent", 0, 0, 100);
        b.pop();
        SPEC = b.build();

        ForgeConfigSpec.Builder c = new ForgeConfigSpec.Builder();
        c.push("visual");
        SHOW_CAPTION = c.comment("Show the on-screen caption when quick mode is turned on or off.")
                .define("showCaption", true);
        SHOW_INDICATOR = c.comment("Show the golden star indicator next to the HUD while quick mode is on.")
                .define("showIndicator", true);
        c.pop();
        CLIENT_SPEC = c.build();
    }

    private QSConfig() {}

    public static int maxFavorites() {
        try {
            return MAX_FAVORITES.get();
        } catch (IllegalStateException e) {
            return 4;
        }
    }

    public static boolean showCaption() {
        try {
            return SHOW_CAPTION.get();
        } catch (IllegalStateException e) {
            return true;
        }
    }

    public static boolean showIndicator() {
        try {
            return SHOW_INDICATOR.get();
        } catch (IllegalStateException e) {
            return true;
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
