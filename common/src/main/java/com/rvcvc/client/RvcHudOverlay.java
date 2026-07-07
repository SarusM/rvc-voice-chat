package com.rvcvc.client;

import com.rvcvc.RvcConfig;
import com.rvcvc.client.gui.VoiceIcons;
import com.rvcvc.voice.Voice;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.util.Util;

/**
 * Bottom-right HUD indicator: visible whenever the voice changer is ON, so the player
 * always knows their outgoing voice is being replaced. Shows a pulsing dot, the active
 * voice's icon + name and the AI/FX kind badge. Can be turned off in the mod config.
 *
 * <p>Loader-agnostic render body — registered as a GUI layer (NeoForge) or HUD element
 * (Fabric) by the loader glue.
 */
public final class RvcHudOverlay {

    private static final int COLOR_AI = 0xFFC77DFF;
    private static final int COLOR_FX = 0xFF5FD9E7;

    private RvcHudOverlay() {}

    public static void render(GuiGraphics g, DeltaTracker deltaTracker) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options.hideGui || !RvcConfig.isHudEnabled() || !RvcClientState.isEnabled()) {
            return;
        }
        Voice voice = RvcClientState.getActiveVoice();
        if (voice == null) {
            return;
        }
        Font font = mc.font;

        String name = voice.displayName();
        String badge = voice.isAi() ? "AI" : "FX";
        int badgeColor = voice.isAi() ? COLOR_AI : COLOR_FX;
        VoiceIcons.Icon icon = VoiceIcons.get(voice);
        int iconW = icon != null ? 15 : 0; // 12 px icon + 3 px gap

        int w = 5 + 6 + 4 + iconW + font.width(name) + 4 + font.width(badge) + 5;
        int h = 18;
        int x = g.guiWidth() - w - 4;
        int y = g.guiHeight() - h - 4;
        if (mc.screen instanceof ChatScreen) {
            y -= 14; // keep clear of the chat input line
        }

        g.fill(x, y, x + w, y + h, 0x90101014);

        // Pulsing "transmitting" dot.
        float pulse = 0.7f + 0.3f * (float) Math.sin(Util.getMillis() / 400.0);
        g.fill(x + 5, y + 6, x + 11, y + 12, ((int) (pulse * 255) << 24) | 0x4FCB4F);

        int tx = x + 5 + 6 + 4;
        if (icon != null) {
            g.blit(RenderPipelines.GUI_TEXTURED, icon.location(), tx, y + 3, 0f, 0f,
                    12, 12, icon.width(), icon.height(), icon.width(), icon.height());
            tx += 15;
        }
        g.drawString(font, name, tx, y + 5, 0xFFFFFFFF);
        g.drawString(font, badge, tx + font.width(name) + 4, y + 5, badgeColor);
    }
}
