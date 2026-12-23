package com.quickshift.client;

import com.quickshift.QSConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraftforge.client.ConfigScreenHandler;
import net.minecraftforge.fml.ModLoadingContext;

import java.util.function.IntConsumer;

/** Simple config screen (Mods > DMZ: Quick Shift > Config). */
public final class QuickShiftConfigScreen extends Screen {
    private final Screen parent;

    public QuickShiftConfigScreen(Screen parent) {
        super(Component.literal("DMZ: Quick Shift"));
        this.parent = parent;
    }

    public static void register() {
        ModLoadingContext.get().registerExtensionPoint(ConfigScreenHandler.ConfigScreenFactory.class,
                () -> new ConfigScreenHandler.ConfigScreenFactory((mc, parent) -> new QuickShiftConfigScreen(parent)));
    }

    @Override
    protected void init() {
        int w = 220;
        int x = (width - w) / 2;
        int y = height / 2 - 40;
        addRenderableWidget(new IntSlider(x, y, w, 20, Component.translatable("config.dmzquickshift.max_favorites"),
                1, 8, QSConfig.maxFavorites(), v -> {
                    QSConfig.MAX_FAVORITES.set(v);
                    QSConfig.MAX_FAVORITES.save();
                }));
        addRenderableWidget(new IntSlider(x, y + 28, w, 20, Component.translatable("config.dmzquickshift.min_mastery"),
                0, 100, QSConfig.minMasteryPercent(), v -> {
                    QSConfig.MIN_MASTERY_PERCENT.set(v);
                    QSConfig.MIN_MASTERY_PERCENT.save();
                }));
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose())
                .bounds(x, y + 64, w, 20).build());
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        renderBackground(g);
        g.drawCenteredString(font, title, width / 2, height / 2 - 70, 0xFFFFFF);
        g.drawCenteredString(font, Component.translatable("config.dmzquickshift.note"),
                width / 2, height / 2 + 52, 0xAAAAAA);
        super.render(g, mouseX, mouseY, partial);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().setScreen(parent);
    }

    private static final class IntSlider extends AbstractSliderButton {
        private final Component label;
        private final int min;
        private final int max;
        private final IntConsumer onChange;

        IntSlider(int x, int y, int w, int h, Component label, int min, int max, int current, IntConsumer onChange) {
            super(x, y, w, h, Component.empty(), (current - min) / (double) (max - min));
            this.label = label;
            this.min = min;
            this.max = max;
            this.onChange = onChange;
            updateMessage();
        }

        private int current() {
            return min + (int) Math.round(value * (max - min));
        }

        @Override
        protected void updateMessage() {
            setMessage(label.copy().append(Component.literal(": " + current())));
        }

        @Override
        protected void applyValue() {
            onChange.accept(current());
        }
    }
}
