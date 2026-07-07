package com.rvcvc.fabric;

import com.rvcvc.RvcVoiceChat;
import com.rvcvc.client.RvcHudOverlay;
import com.rvcvc.client.RvcKeyBindings;
import com.rvcvc.client.RvcScreenHooks;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.components.Button;
import net.minecraft.resources.Identifier;

/**
 * Fabric entry point: bootstraps the loader-agnostic mod core and wires the client
 * events (keybinds, HUD element, tick handler, SVC screen button) to it.
 *
 * <p>The Simple Voice Chat plugin is registered separately via the {@code voicechat}
 * entrypoint in fabric.mod.json.
 */
public final class RvcVoiceChatFabric implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        RvcVoiceChat.init(FabricLoader.getInstance().getConfigDir());

        // Vanilla category registration (on NeoForge this happens via RegisterKeyMappingsEvent).
        KeyMapping.Category.register(RvcKeyBindings.CATEGORY.id());
        KeyBindingHelper.registerKeyBinding(RvcKeyBindings.TOGGLE);
        KeyBindingHelper.registerKeyBinding(RvcKeyBindings.CYCLE);
        KeyBindingHelper.registerKeyBinding(RvcKeyBindings.RELOAD);
        KeyBindingHelper.registerKeyBinding(RvcKeyBindings.MENU);

        ClientTickEvents.END_CLIENT_TICK.register(client -> RvcKeyBindings.tick());

        HudElementRegistry.addLast(
                Identifier.fromNamespaceAndPath(RvcVoiceChat.MODID, "changer_indicator"),
                RvcHudOverlay::render);

        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            Button button = RvcScreenHooks.createRvcButton(screen);
            if (button != null) {
                Screens.getButtons(screen).add(button);
            }
        });
    }
}
