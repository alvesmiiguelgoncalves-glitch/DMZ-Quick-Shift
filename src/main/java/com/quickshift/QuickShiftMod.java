package com.quickshift;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;

@Mod(QuickShiftMod.MODID)
public class QuickShiftMod {
    public static final String MODID = "dmzquickshift";
    /** Teto tecnico (pacote/servidor). O limite real vem do config: QSConfig.maxFavorites(). */
    public static final int HARD_MAX_FAVORITES = 8;

    public QuickShiftMod() {
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, QSConfig.SPEC);
        Net.register();
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> com.quickshift.client.QuickShiftConfigScreen.register());
    }
}
