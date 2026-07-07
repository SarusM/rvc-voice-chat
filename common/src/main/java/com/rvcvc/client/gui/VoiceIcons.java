package com.rvcvc.client.gui;

import com.rvcvc.RvcVoiceChat;
import com.rvcvc.voice.Voice;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Loads {@code voices/<id>/icon.png} files into GPU textures, cached per voice id.
 * Icons are optional — {@link #get} returns null and the screen draws a letter avatar instead.
 */
public final class VoiceIcons {

    /** A registered icon texture and its pixel size (needed to scale the blit). */
    public record Icon(Identifier location, int width, int height) {}

    private static final Map<String, Icon> LOADED = new HashMap<>();
    private static final Set<String> MISSING = new HashSet<>();

    private VoiceIcons() {}

    public static Icon get(Voice voice) {
        // Prefix by kind: an AI voice and a preset may share the same folder name.
        String key = (voice.isAi() ? "ai/" : "fx/") + sanitize(voice.id());
        Icon icon = LOADED.get(key);
        if (icon != null) {
            return icon;
        }
        if (MISSING.contains(key)) {
            return null;
        }

        Path png = voice.directory().resolve("icon.png");
        if (!Files.isRegularFile(png)) {
            MISSING.add(key);
            return null;
        }
        try (InputStream in = Files.newInputStream(png)) {
            NativeImage image = NativeImage.read(in);
            Identifier rl = Identifier.fromNamespaceAndPath(
                    RvcVoiceChat.MODID, "voice_icon/" + key);
            // register() replaces (and closes) any texture previously bound to this id.
            Minecraft.getInstance().getTextureManager().register(rl,
                    new DynamicTexture(rl::toString, image));
            icon = new Icon(rl, image.getWidth(), image.getHeight());
            LOADED.put(key, icon);
            return icon;
        } catch (Exception e) {
            RvcVoiceChat.LOGGER.warn("[RVC] Failed to load icon for voice '{}'", voice.id(), e);
            MISSING.add(key);
            return null;
        }
    }

    /** Drop the cache so added/changed icon.png files are picked up. */
    public static void refresh() {
        LOADED.clear();
        MISSING.clear();
    }

    private static String sanitize(String id) {
        StringBuilder sb = new StringBuilder(id.length());
        for (char c : id.toLowerCase().toCharArray()) {
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '-' || c == '.';
            sb.append(ok ? c : '_');
        }
        return sb.toString();
    }
}
