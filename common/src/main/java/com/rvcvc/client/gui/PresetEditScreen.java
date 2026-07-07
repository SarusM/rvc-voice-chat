package com.rvcvc.client.gui;

import com.rvcvc.RvcVoiceChat;
import com.rvcvc.client.RvcClientState;
import com.rvcvc.engine.SelfMonitor;
import com.rvcvc.voice.PresetConfig;
import com.rvcvc.voice.PresetRegistry;
import com.rvcvc.voice.Voice;
import com.rvcvc.voice.VoicePreset;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;

/**
 * In-game DSP preset editor. Sliders write straight into a working config that the
 * {@code FxEngine} reads live, so with "Test" enabled every tweak is audible immediately.
 * Saving writes {@code config/rvcvc/presets/<id>/preset.json} and activates the preset.
 */
public class PresetEditScreen extends Screen {

    private static final int PANEL_WIDTH = 320;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final Screen parent;
    private final VoicePreset existing;   // null = creating a new preset
    private final PresetConfig cfg;
    private final VoicePreset draft;

    private int panelLeft;
    private int panelTop;
    private int panelHeight;

    private EditBox nameBox;
    private Button testButton;

    // State to restore after a live test.
    private boolean testing;
    private Voice prevVoice;
    private boolean prevEnabled;
    private boolean prevMonitor;

    public PresetEditScreen(Screen parent, VoicePreset existing) {
        super(Component.translatable(existing == null
                ? "gui.rvcvc.preset.title_new" : "gui.rvcvc.preset.title_edit"));
        this.parent = parent;
        this.existing = existing;
        this.cfg = existing != null ? copyOf(existing.config) : new PresetConfig();
        this.draft = new VoicePreset(existing != null ? existing.id : "_draft",
                RvcVoiceChat.configDir().resolve("presets"), cfg);
    }

    private static PresetConfig copyOf(PresetConfig src) {
        PresetConfig c = new PresetConfig();
        c.name = src.name;
        c.pitch = src.pitch;
        c.robotHz = src.robotHz;
        c.distortion = src.distortion;
        c.echoDelayMs = src.echoDelayMs;
        c.echoFeedback = src.echoFeedback;
        c.echoMix = src.echoMix;
        c.highpassHz = src.highpassHz;
        c.lowpassHz = src.lowpassHz;
        c.gain = src.gain;
        return c;
    }

    @Override
    protected void init() {
        panelHeight = 34 + 24 + 5 * 24 + 4 + 20 + 10;
        panelLeft = (width - PANEL_WIDTH) / 2;
        panelTop = (height - panelHeight) / 2;

        int x0 = panelLeft + 10;
        int nameY = panelTop + 30;
        String oldName = nameBox != null ? nameBox.getValue()
                : (cfg.name != null ? cfg.name : "");
        nameBox = addRenderableWidget(new EditBox(font, panelLeft + 80, nameY, 230, 18,
                Component.translatable("gui.rvcvc.preset.name")));
        nameBox.setMaxLength(32);
        nameBox.setValue(oldName);

        int colW = 146;
        int col2 = x0 + colW + 8;
        int sy = nameY + 24;
        String off = I18n.get("gui.rvcvc.off");

        addRenderableWidget(slider(x0, sy, colW, "gui.rvcvc.preset.pitch",
                -12, 12, 0.5, cfg.pitch,
                v -> String.format("%+.1f", v), v -> cfg.pitch = v));
        addRenderableWidget(slider(col2, sy, colW, "gui.rvcvc.preset.robot",
                0, 200, 5, cfg.robotHz,
                v -> v <= 0 ? off : String.format("%.0f Hz", v), v -> cfg.robotHz = v));

        addRenderableWidget(slider(x0, sy + 24, colW, "gui.rvcvc.preset.distortion",
                0, 1, 0.05, cfg.distortion,
                v -> v <= 0 ? off : String.format("%.0f%%", v * 100), v -> cfg.distortion = v));
        addRenderableWidget(slider(col2, sy + 24, colW, "gui.rvcvc.preset.gain",
                0.5, 2, 0.05, cfg.gain,
                v -> String.format("x%.2f", v), v -> cfg.gain = v));

        addRenderableWidget(slider(x0, sy + 48, colW, "gui.rvcvc.preset.echo_delay",
                0, 500, 10, cfg.echoDelayMs,
                v -> v <= 0 ? off : String.format("%.0f ms", v), v -> cfg.echoDelayMs = (int) v));
        addRenderableWidget(slider(col2, sy + 48, colW, "gui.rvcvc.preset.echo_feedback",
                0, 0.9, 0.05, cfg.echoFeedback,
                v -> String.format("%.0f%%", v * 100), v -> cfg.echoFeedback = v));

        addRenderableWidget(slider(x0, sy + 72, colW, "gui.rvcvc.preset.echo_mix",
                0, 1, 0.05, cfg.echoMix,
                v -> String.format("%.0f%%", v * 100), v -> cfg.echoMix = v));
        addRenderableWidget(slider(col2, sy + 72, colW, "gui.rvcvc.preset.highpass",
                0, 1000, 25, cfg.highpassHz,
                v -> v <= 0 ? off : String.format("%.0f Hz", v), v -> cfg.highpassHz = (int) v));

        addRenderableWidget(slider(x0, sy + 96, colW, "gui.rvcvc.preset.lowpass",
                0, 8000, 100, cfg.lowpassHz,
                v -> v <= 0 ? off : String.format("%.0f Hz", v), v -> cfg.lowpassHz = (int) v));

        int by = sy + 96 + 28;
        int third = (PANEL_WIDTH - 20 - 8) / 3;
        testButton = addRenderableWidget(Button.builder(testLabel(), b -> {
            if (testing) {
                stopTest();
            } else {
                startTest();
            }
            testButton.setMessage(testLabel());
        }).bounds(x0, by, third, 20)
                .tooltip(Tooltip.create(Component.translatable("gui.rvcvc.preset.test_tooltip")))
                .build());
        addRenderableWidget(Button.builder(Component.translatable("gui.rvcvc.preset.save"), b -> save())
                .bounds(x0 + third + 4, by, third, 20).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, b -> onClose())
                .bounds(x0 + 2 * (third + 4), by, third, 20).build());
    }

    private Component testLabel() {
        return Component.translatable(testing ? "gui.rvcvc.preset.test_stop" : "gui.rvcvc.preset.test");
    }

    private void startTest() {
        prevVoice = RvcClientState.getActiveVoice();
        prevEnabled = RvcClientState.isEnabled();
        prevMonitor = SelfMonitor.isEnabled();
        RvcClientState.setActiveVoice(draft);
        RvcClientState.setEnabled(true);
        SelfMonitor.setEnabled(true);
        testing = true;
    }

    private void stopTest() {
        RvcClientState.setActiveVoice(prevVoice);
        RvcClientState.setEnabled(prevEnabled);
        SelfMonitor.setEnabled(prevMonitor);
        testing = false;
    }

    private void save() {
        String name = nameBox.getValue().trim();
        if (!name.isEmpty()) {
            cfg.name = name;
        }
        String id = existing != null ? existing.id : uniqueId(makeId(name));
        if (testing) {
            stopTest();
        }
        try {
            Path dir = RvcVoiceChat.configDir().resolve("presets").resolve(id);
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("preset.json"), GSON.toJson(cfg));
        } catch (Exception e) {
            RvcVoiceChat.LOGGER.error("[RVC] Failed to save preset '{}'", id, e);
            return;
        }
        PresetRegistry.reload();
        VoiceIcons.refresh();
        PresetRegistry.presets().stream()
                .filter(p -> p.id.equals(id))
                .findFirst()
                .ifPresent(p -> {
                    RvcClientState.setActiveVoice(p);
                    RvcClientState.setEnabled(true);
                });
        minecraft.setScreen(parent);
    }

    /** ru->en transliteration + sanitize, so "Мой голос" becomes "moy_golos". */
    private static final Map<Character, String> TRANSLIT = Map.ofEntries(
            Map.entry('а', "a"), Map.entry('б', "b"), Map.entry('в', "v"), Map.entry('г', "g"),
            Map.entry('д', "d"), Map.entry('е', "e"), Map.entry('ё', "e"), Map.entry('ж', "zh"),
            Map.entry('з', "z"), Map.entry('и', "i"), Map.entry('й', "y"), Map.entry('к', "k"),
            Map.entry('л', "l"), Map.entry('м', "m"), Map.entry('н', "n"), Map.entry('о', "o"),
            Map.entry('п', "p"), Map.entry('р', "r"), Map.entry('с', "s"), Map.entry('т', "t"),
            Map.entry('у', "u"), Map.entry('ф', "f"), Map.entry('х', "h"), Map.entry('ц', "ts"),
            Map.entry('ч', "ch"), Map.entry('ш', "sh"), Map.entry('щ', "sch"), Map.entry('ы', "y"),
            Map.entry('э', "e"), Map.entry('ю', "yu"), Map.entry('я', "ya"));

    private static String makeId(String name) {
        StringBuilder sb = new StringBuilder();
        for (char c : name.toLowerCase().toCharArray()) {
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                sb.append(c);
            } else if (TRANSLIT.containsKey(c)) {
                sb.append(TRANSLIT.get(c));
            } else if (!sb.isEmpty() && sb.charAt(sb.length() - 1) != '_') {
                sb.append('_');
            }
        }
        String id = sb.toString().replaceAll("^_+|_+$", "");
        return id.isEmpty() ? "preset" : id;
    }

    private static String uniqueId(String base) {
        Path presets = RvcVoiceChat.configDir().resolve("presets");
        String id = base;
        for (int n = 2; Files.exists(presets.resolve(id)); n++) {
            id = base + "_" + n;
        }
        return id;
    }

    private AbstractSliderButton slider(int x, int y, int w, String labelKey,
                                        double min, double max, double step, double value,
                                        DoubleFunction<String> fmt, DoubleConsumer setter) {
        return new AbstractSliderButton(x, y, w, 20, Component.empty(),
                (clampVal(value, min, max) - min) / (max - min)) {
            {
                updateMessage();
            }

            private double current() {
                double v = min + value * (max - min);
                return Math.round(v / step) * step;
            }

            @Override
            protected void updateMessage() {
                setMessage(Component.translatable(labelKey)
                        .append(": " + fmt.apply(current())));
            }

            @Override
            protected void applyValue() {
                setter.accept(current());
            }
        };
    }

    private static double clampVal(double v, double min, double max) {
        return v < min ? min : Math.min(v, max);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(g, mouseX, mouseY, partialTick);
        int right = panelLeft + PANEL_WIDTH;
        int bottom = panelTop + panelHeight;
        g.fill(panelLeft - 1, panelTop - 1, right + 1, bottom + 1, 0xFF3A3A44);
        g.fill(panelLeft, panelTop, right, bottom, 0xE0101014);
        g.drawCenteredString(font, title, panelLeft + PANEL_WIDTH / 2, panelTop + 7, 0xFFFFFFFF);
        g.drawString(font, Component.translatable("gui.rvcvc.preset.name"),
                panelLeft + 10, panelTop + 35, 0xFFAAAAAA);
    }

    @Override
    public void onClose() {
        if (testing) {
            stopTest();
        }
        minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
