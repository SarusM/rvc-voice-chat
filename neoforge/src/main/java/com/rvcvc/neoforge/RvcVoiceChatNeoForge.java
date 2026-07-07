package com.rvcvc.neoforge;

import com.rvcvc.RvcVoiceChat;
import com.rvcvc.client.RvcHudOverlay;
import com.rvcvc.client.RvcKeyBindings;
import com.rvcvc.client.RvcScreenHooks;
import net.minecraft.client.gui.components.Button;
import net.minecraft.resources.Identifier;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;

/**
 * NeoForge entry point: bootstraps the loader-agnostic mod core and wires the client
 * events (keybinds, HUD layer, tick handler, SVC screen button) to it.
 */
@Mod(value = RvcVoiceChat.MODID, dist = Dist.CLIENT)
public final class RvcVoiceChatNeoForge {

    public RvcVoiceChatNeoForge(IEventBus modBus) {
        RvcVoiceChat.init(FMLPaths.CONFIGDIR.get());

        modBus.addListener(RvcVoiceChatNeoForge::onRegisterKeyMappings);
        modBus.addListener(RvcVoiceChatNeoForge::onRegisterGuiLayers);
        NeoForge.EVENT_BUS.addListener(RvcVoiceChatNeoForge::onClientTick);
        NeoForge.EVENT_BUS.addListener(RvcVoiceChatNeoForge::onScreenInit);
    }

    private static void onRegisterKeyMappings(RegisterKeyMappingsEvent event) {
        event.registerCategory(RvcKeyBindings.CATEGORY);
        event.register(RvcKeyBindings.TOGGLE);
        event.register(RvcKeyBindings.CYCLE);
        event.register(RvcKeyBindings.RELOAD);
        event.register(RvcKeyBindings.MENU);
    }

    private static void onRegisterGuiLayers(RegisterGuiLayersEvent event) {
        event.registerAboveAll(
                Identifier.fromNamespaceAndPath(RvcVoiceChat.MODID, "changer_indicator"),
                RvcHudOverlay::render);
    }

    private static void onClientTick(ClientTickEvent.Post event) {
        RvcKeyBindings.tick();
    }

    private static void onScreenInit(ScreenEvent.Init.Post event) {
        Button button = RvcScreenHooks.createRvcButton(event.getScreen());
        if (button != null) {
            event.addListener(button);
        }
    }
}
