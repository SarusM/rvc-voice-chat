package com.rvcvc.client;

import com.rvcvc.RvcVoiceChat;
import com.rvcvc.voice.PresetRegistry;
import com.rvcvc.voice.Voice;
import com.rvcvc.voice.VoiceRegistry;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

/**
 * Keybinds: toggle the changer, cycle voices, reload, open the menu. Loader-agnostic —
 * each loader registers the mappings and calls {@link #tick()} at the end of the client tick.
 */
public final class RvcKeyBindings {

    /**
     * 1.21.9+: categories are registered objects, not raw translation-key strings.
     * Only constructed here — each loader registers it its own way (NeoForge via
     * {@code RegisterKeyMappingsEvent#registerCategory}, Fabric via the vanilla
     * {@code KeyMapping.Category.register}). Label key: {@code key.category.rvcvc.main}.
     */
    public static final KeyMapping.Category CATEGORY =
            new KeyMapping.Category(Identifier.fromNamespaceAndPath(RvcVoiceChat.MODID, "main"));

    // Default ] to avoid clashing with Simple Voice Chat's own V keybind (voice chat menu).
    public static final KeyMapping TOGGLE = new KeyMapping(
            "key.rvcvc.toggle", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_BRACKET, CATEGORY);
    public static final KeyMapping CYCLE = new KeyMapping(
            "key.rvcvc.cycle", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_LEFT_BRACKET, CATEGORY);
    public static final KeyMapping RELOAD = new KeyMapping(
            "key.rvcvc.reload", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_N, CATEGORY);
    public static final KeyMapping MENU = new KeyMapping(
            "key.rvcvc.menu", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_H, CATEGORY);

    private RvcKeyBindings() {}

    /** Called by the loader glue at the end of every client tick. */
    public static void tick() {
        while (TOGGLE.consumeClick()) {
            RvcClientState.toggle();
            Voice v = RvcClientState.getActiveVoice();
            RvcVoiceChat.LOGGER.info("[RVC] toggle -> enabled={}, voice={}",
                    RvcClientState.isEnabled(), v == null ? "none" : v.displayName());
            actionBar("RVC: " + (RvcClientState.isEnabled()
                    ? "ON (" + (v == null ? "no voice" : v.displayName()) + ")"
                    : "OFF"));
        }
        while (CYCLE.consumeClick()) {
            RvcClientState.cycleVoice();
            Voice v = RvcClientState.getActiveVoice();
            RvcVoiceChat.LOGGER.info("[RVC] cycle -> voice={}", v == null ? "none" : v.displayName());
            actionBar("RVC voice: " + (v == null ? "none installed" : v.displayName()));
        }
        while (RELOAD.consumeClick()) {
            VoiceRegistry.reload();
            PresetRegistry.reload();
            actionBar("RVC: reloaded " + VoiceRegistry.voices().size() + " voice(s), "
                    + PresetRegistry.presets().size() + " preset(s)");
        }
        while (MENU.consumeClick()) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.screen == null) {
                mc.setScreen(new com.rvcvc.client.gui.RvcVoiceScreen(null));
            }
        }
    }

    private static void actionBar(String msg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.displayClientMessage(Component.literal(msg), true);
        }
    }
}
