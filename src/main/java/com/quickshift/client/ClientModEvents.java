package com.quickshift.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.quickshift.QuickShiftMod;
import net.minecraft.client.KeyMapping;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = QuickShiftMod.MODID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ClientModEvents {
    public static final KeyMapping TOGGLE_KEY = new KeyMapping(
            "key.dmzquickshift.toggle", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, InputConstants.KEY_U, "key.categories.dmzquickshift");

    /** Returns the player to the base form (works in and out of quick mode). Unbound by default. */
    public static final KeyMapping RETURN_BASE_KEY = new KeyMapping(
            "key.dmzquickshift.return_base", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), "key.categories.dmzquickshift");

    private ClientModEvents() {}

    @SubscribeEvent
    public static void onRegisterKeys(RegisterKeyMappingsEvent e) {
        e.register(TOGGLE_KEY);
        e.register(RETURN_BASE_KEY);
    }
}
