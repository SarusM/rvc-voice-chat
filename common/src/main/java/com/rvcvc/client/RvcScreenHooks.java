package com.rvcvc.client;

import com.rvcvc.client.gui.RvcVoiceScreen;
import de.maxhenkel.voicechat.gui.VoiceChatScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Builds the "RVC" button shown next to Simple Voice Chat's main menu (the V screen)
 * that opens the voice picker. The loader glue injects it on screen init, so no SVC
 * code is modified.
 */
public final class RvcScreenHooks {

    private RvcScreenHooks() {}

    /** Returns the button for SVC's main screen, or null if this isn't that screen. */
    public static Button createRvcButton(Screen screen) {
        if (!(screen instanceof VoiceChatScreen svc)) {
            return null;
        }
        // The SVC panel is centered, so its width is (screen - 2*guiLeft). Anchor our
        // button just outside the top-right corner; fall back inward on narrow screens.
        int guiLeft = svc.getGuiLeft();
        int guiTop = svc.getGuiTop();
        int panelRight = screen.width - guiLeft;
        int x = Math.min(panelRight + 4, screen.width - 44);
        return Button.builder(Component.literal("RVC"), b ->
                        Minecraft.getInstance().setScreen(new RvcVoiceScreen(screen)))
                .bounds(x, guiTop, 40, 20)
                .tooltip(Tooltip.create(Component.translatable("gui.rvcvc.button_tooltip")))
                .build();
    }
}
