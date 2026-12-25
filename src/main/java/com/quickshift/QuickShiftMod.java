package com.quickshift;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;

/** DMZ: Quick Shift - an addon for DragonMine Z by Kittiwakey. */
@Mod(QuickShiftMod.MODID)
public class QuickShiftMod {
    public static final String MODID = "dmzquickshift";
    /** Technical ceiling (packet/server). The real limit comes from the config: QSConfig.maxFavorites(). */
    public static final int HARD_MAX_FAVORITES = 8;

    public QuickShiftMod() {
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, QSConfig.SPEC);
        ModLoadingContext.get().registerConfig(ModConfig.Type.CLIENT, QSConfig.CLIENT_SPEC);
        Net.register();
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> com.quickshift.client.QuickShiftConfigScreen.register());
    }
}
