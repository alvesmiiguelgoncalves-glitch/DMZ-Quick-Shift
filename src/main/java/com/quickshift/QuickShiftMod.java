package com.quickshift;

import net.minecraftforge.fml.common.Mod;

@Mod(QuickShiftMod.MODID)
public class QuickShiftMod {
    public static final String MODID = "dmzquickshift";
    public static final int MAX_FAVORITES = 4;

    public QuickShiftMod() {
        Net.register();
    }
}
