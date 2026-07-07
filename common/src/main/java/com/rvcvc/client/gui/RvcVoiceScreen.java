package com.rvcvc.client.gui;

import com.rvcvc.RvcConfig;
import com.rvcvc.RvcVoiceChat;
import com.rvcvc.client.RvcClientState;
import com.rvcvc.engine.SelfMonitor;
import com.rvcvc.library.RemoteVoice;
import com.rvcvc.library.VoiceInstaller;
import com.rvcvc.library.VoiceLibrary;
import com.rvcvc.setup.RuntimeSetup;
import com.rvcvc.voice.PresetRegistry;
import com.rvcvc.voice.Voice;
import com.rvcvc.voice.VoicePreset;
import com.rvcvc.voice.VoiceRegistry;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Voice picker. Two clearly separated sections — neural AI voices and plain DSP presets —
 * each row shows an icon, the name and an AI/FX badge. Left-click activates; right-click on
 * a preset opens the in-game editor. Bottom bar: changer toggle, self-monitor, create
 * preset, open folder, reload, done.
 */
public class RvcVoiceScreen extends Screen {

    private static final int PANEL_WIDTH = 240;
    private static final int ROW_HEIGHT = 26;
    private static final int ICON_SIZE = 20;

    private static final int COLOR_PANEL = 0xE0101014;
    private static final int COLOR_BORDER = 0xFF3A3A44;
    private static final int COLOR_ROW = 0x28FFFFFF;
    private static final int COLOR_ROW_HOVER = 0x48FFFFFF;
    private static final int COLOR_ROW_ACTIVE = 0x6030A030;
    private static final int COLOR_ACTIVE_TEXT = 0xFF80FF80;
    private static final int COLOR_AI = 0xFFC77DFF;   // violet — neural voices
    private static final int COLOR_FX = 0xFF5FD9E7;   // cyan  — non-AI presets

    private sealed interface Row permits HeaderRow, VoiceRow, RemoteRow {}
    private record HeaderRow(Component text, int color) implements Row {}
    private record VoiceRow(Voice voice) implements Row {}
    /** A catalog voice that is not installed yet — rendered with a download button. */
    private record RemoteRow(RemoteVoice voice) implements Row {}

    private final Screen parent;
    private List<Row> rows = List.of();
    /** Catalog list identity captured at row-build time; a change means a fetch finished. */
    private List<RemoteVoice> remoteSnapshot = List.of();

    private int panelLeft;
    private int panelTop;
    private int panelHeight;
    private int listTop;
    private int listBottom;
    private double scroll;
    private Button toggleButton;
    private Button previewButton;
    private Button hudButton;

    public RvcVoiceScreen(Screen parent) {
        super(Component.translatable("gui.rvcvc.title"));
        this.parent = parent;
        VoiceLibrary.refresh(); // catalog voices appear in the AI section as rows rebuild
    }

    @Override
    protected void init() {
        rows = buildRows();

        // AI voices need the one-time runtime download; show a setup entry until it's done.
        boolean needSetup = !RuntimeSetup.isReady();

        int listHeight = Math.min(rows.size() * ROW_HEIGHT, Math.max(ROW_HEIGHT, height - 214));
        panelHeight = 34 + listHeight + (needSetup ? 156 : 132);
        panelLeft = (width - PANEL_WIDTH) / 2;
        panelTop = (height - panelHeight) / 2;
        listTop = panelTop + 34;
        listBottom = listTop + listHeight;
        scroll = Math.min(scroll, maxScroll());

        int x = panelLeft + 8;
        int inner = PANEL_WIDTH - 16;
        int y = listBottom + 8;
        if (needSetup) {
            addRenderableWidget(Button.builder(Component.translatable("gui.rvcvc.setup.open"), b ->
                    minecraft.setScreen(new AiSetupScreen(this)))
                    .bounds(x, y, inner, 20)
                    .tooltip(Tooltip.create(Component.translatable("gui.rvcvc.setup.open_tooltip")))
                    .build());
            y += 24;
        }
        toggleButton = addRenderableWidget(Button.builder(toggleLabel(), b -> {
            if (RvcClientState.isEnabled()) {
                RvcClientState.setEnabled(false);
            } else {
                if (RvcClientState.getActiveVoice() == null) {
                    List<Voice> all = RvcClientState.allVoices();
                    if (!all.isEmpty()) {
                        RvcClientState.setActiveVoice(all.get(0));
                    }
                }
                RvcClientState.setEnabled(true);
            }
            toggleButton.setMessage(toggleLabel());
        }).bounds(x, y, inner, 20).build());
        y += 24;

        int half = (inner - 4) / 2;
        previewButton = addRenderableWidget(Button.builder(previewLabel(), b -> {
            SelfMonitor.setEnabled(!SelfMonitor.isEnabled());
            previewButton.setMessage(previewLabel());
        }).bounds(x, y, half, 20)
                .tooltip(Tooltip.create(Component.translatable("gui.rvcvc.preview_tooltip")))
                .build());
        hudButton = addRenderableWidget(Button.builder(hudLabel(), b -> {
            RvcConfig.setHudEnabled(!RvcConfig.isHudEnabled());
            hudButton.setMessage(hudLabel());
        }).bounds(x + half + 4, y, inner - half - 4, 20)
                .tooltip(Tooltip.create(Component.translatable("gui.rvcvc.hud_tooltip")))
                .build());
        y += 24;

        addRenderableWidget(Button.builder(Component.translatable("gui.rvcvc.create_preset"), b ->
                minecraft.setScreen(new PresetEditScreen(this, null)))
                .bounds(x, y, inner, 20)
                .tooltip(Tooltip.create(Component.translatable("gui.rvcvc.edit_hint")))
                .build());
        y += 24;

        addRenderableWidget(Button.builder(Component.translatable("gui.rvcvc.library.open"), b ->
                minecraft.setScreen(new VoiceLibraryScreen(this)))
                .bounds(x, y, inner, 20)
                .tooltip(Tooltip.create(Component.translatable("gui.rvcvc.library.open_tooltip")))
                .build());
        y += 24;

        int third = (inner - 8) / 3;
        addRenderableWidget(Button.builder(Component.translatable("gui.rvcvc.open_folder"), b ->
                Util.getPlatform().openFile(RvcVoiceChat.configDir().toFile()))
                .bounds(x, y, third, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.rvcvc.reload"), b -> {
            VoiceRegistry.reload();
            PresetRegistry.reload();
            VoiceIcons.refresh();
            rebuildWidgets();
        }).bounds(x + third + 4, y, third, 20).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose())
                .bounds(x + 2 * (third + 4), y, third, 20).build());
    }

    private List<Row> buildRows() {
        List<Row> out = new ArrayList<>();
        var models = VoiceRegistry.voices();
        var presets = PresetRegistry.presets();

        // Installed AI voices first, then not-yet-installed catalog voices with a download
        // button. Once an install finishes the registry reloads and the row flips over.
        remoteSnapshot = VoiceLibrary.voices();
        Set<String> shown = new HashSet<>();
        models.forEach(m -> shown.add(m.id()));
        List<RemoteVoice> remote = new ArrayList<>();
        for (RemoteVoice rv : remoteSnapshot) {
            if (shown.add(rv.id())) {
                remote.add(rv);
            }
        }
        if (!models.isEmpty() || !remote.isEmpty()) {
            out.add(new HeaderRow(Component.translatable("gui.rvcvc.section_ai"), COLOR_AI));
            models.forEach(m -> out.add(new VoiceRow(m)));
            remote.forEach(r -> out.add(new RemoteRow(r)));
        }
        if (!presets.isEmpty()) {
            out.add(new HeaderRow(Component.translatable("gui.rvcvc.section_fx"), COLOR_FX));
            presets.forEach(p -> out.add(new VoiceRow(p)));
        }
        return out;
    }

    private Component toggleLabel() {
        return Component.translatable(RvcClientState.isEnabled()
                ? "gui.rvcvc.turn_off" : "gui.rvcvc.turn_on");
    }

    private Component previewLabel() {
        return Component.translatable("gui.rvcvc.monitor", onOff(SelfMonitor.isEnabled()));
    }

    private Component hudLabel() {
        return Component.translatable("gui.rvcvc.hud", onOff(RvcConfig.isHudEnabled()));
    }

    private static Component onOff(boolean value) {
        return Component.translatable(value ? "gui.rvcvc.on" : "gui.rvcvc.off");
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(g, mouseX, mouseY, partialTick);

        // A finished install puts new files on disk; a finished catalog fetch changes the
        // remote list identity. Either way the rows are stale — rebuild before drawing.
        if (VoiceInstaller.consumeVoicesChanged()) {
            VoiceRegistry.reload();
            VoiceIcons.refresh();
            rebuildWidgets();
        } else if (remoteSnapshot != VoiceLibrary.voices()) {
            rebuildWidgets();
        }

        int right = panelLeft + PANEL_WIDTH;
        int bottom = panelTop + panelHeight;
        g.fill(panelLeft - 1, panelTop - 1, right + 1, bottom + 1, COLOR_BORDER);
        g.fill(panelLeft, panelTop, right, bottom, COLOR_PANEL);

        g.drawCenteredString(font, title, panelLeft + PANEL_WIDTH / 2, panelTop + 7, 0xFFFFFFFF);

        Voice active = RvcClientState.getActiveVoice();
        Component status;
        int statusColor;
        if (RvcClientState.isEnabled() && active != null) {
            status = Component.translatable("gui.rvcvc.status_on",
                    active.displayName() + (active.isAi() ? " [AI]" : " [FX]"));
            statusColor = COLOR_ACTIVE_TEXT;
        } else {
            status = Component.translatable("gui.rvcvc.status_off");
            statusColor = 0xFFAAAAAA;
        }
        g.drawCenteredString(font, status, panelLeft + PANEL_WIDTH / 2, panelTop + 21, statusColor);

        renderList(g, mouseX, mouseY);
    }

    private void renderList(GuiGraphics g, int mouseX, int mouseY) {
        if (rows.isEmpty()) {
            g.drawCenteredString(font, Component.translatable("gui.rvcvc.no_voices"),
                    panelLeft + PANEL_WIDTH / 2, (listTop + listBottom) / 2 - 4, 0xFF888888);
            return;
        }

        g.enableScissor(panelLeft, listTop, panelLeft + PANEL_WIDTH, listBottom);
        Voice active = RvcClientState.getActiveVoice();
        int y = listTop - (int) scroll;
        for (Row row : rows) {
            if (y + ROW_HEIGHT >= listTop && y <= listBottom) {
                if (row instanceof HeaderRow header) {
                    g.drawString(font, header.text(), panelLeft + 8, y + (ROW_HEIGHT - 8) / 2, header.color());
                    int lineY = y + ROW_HEIGHT / 2 + 1;
                    int textEnd = panelLeft + 12 + font.width(header.text());
                    g.fill(textEnd + 4, lineY, panelLeft + PANEL_WIDTH - 8, lineY + 1,
                            (header.color() & 0xFFFFFF) | 0x50000000);
                } else if (row instanceof VoiceRow vr) {
                    renderVoiceRow(g, vr.voice(), y, mouseX, mouseY, active);
                } else if (row instanceof RemoteRow rr) {
                    renderRemoteRow(g, rr.voice(), y, mouseX, mouseY);
                }
            }
            y += ROW_HEIGHT;
        }
        g.disableScissor();

        int contentHeight = rows.size() * ROW_HEIGHT;
        int viewHeight = listBottom - listTop;
        if (contentHeight > viewHeight) {
            int barHeight = Math.max(12, viewHeight * viewHeight / contentHeight);
            int barY = listTop + (int) ((viewHeight - barHeight) * (scroll / maxScroll()));
            g.fill(panelLeft + PANEL_WIDTH - 3, listTop, panelLeft + PANEL_WIDTH - 1, listBottom, 0x40FFFFFF);
            g.fill(panelLeft + PANEL_WIDTH - 3, barY, panelLeft + PANEL_WIDTH - 1, barY + barHeight, 0xC0FFFFFF);
        }
    }

    private void renderVoiceRow(GuiGraphics g, Voice voice, int y, int mouseX, int mouseY, Voice active) {
        boolean isActive = active != null && active.id().equals(voice.id()) && active.isAi() == voice.isAi();
        boolean hover = mouseX >= panelLeft + 4 && mouseX < panelLeft + PANEL_WIDTH - 4
                && mouseY >= Math.max(y, listTop) && mouseY < Math.min(y + ROW_HEIGHT, listBottom);
        int bg = isActive ? COLOR_ROW_ACTIVE : hover ? COLOR_ROW_HOVER : COLOR_ROW;
        g.fill(panelLeft + 4, y + 1, panelLeft + PANEL_WIDTH - 4, y + ROW_HEIGHT - 1, bg);

        int ix = panelLeft + 8;
        int iy = y + (ROW_HEIGHT - ICON_SIZE) / 2;
        VoiceIcons.Icon icon = VoiceIcons.get(voice);
        if (icon != null) {
            g.blit(RenderPipelines.GUI_TEXTURED, icon.location(), ix, iy, 0f, 0f,
                    ICON_SIZE, ICON_SIZE, icon.width(), icon.height(),
                    icon.width(), icon.height());
        } else {
            g.fill(ix, iy, ix + ICON_SIZE, iy + ICON_SIZE, letterColor(voice.id()));
            String letter = voice.displayName().isBlank()
                    ? "?" : voice.displayName().substring(0, 1).toUpperCase();
            g.drawCenteredString(font, letter, ix + ICON_SIZE / 2, iy + (ICON_SIZE - 8) / 2, 0xFFFFFFFF);
        }

        int textColor = isActive ? COLOR_ACTIVE_TEXT : 0xFFFFFFFF;
        g.drawString(font, voice.displayName(), ix + ICON_SIZE + 6, y + (ROW_HEIGHT - 8) / 2, textColor);

        // Kind badge, right-aligned: violet AI for neural voices, cyan FX for DSP presets.
        String badge = voice.isAi() ? "AI" : "FX";
        int badgeColor = voice.isAi() ? COLOR_AI : COLOR_FX;
        int bw = font.width(badge) + 6;
        int bx = panelLeft + PANEL_WIDTH - 8 - bw;
        g.fill(bx, y + 7, bx + bw, y + ROW_HEIGHT - 7, (badgeColor & 0xFFFFFF) | 0x30000000);
        g.drawString(font, badge, bx + 3, y + (ROW_HEIGHT - 8) / 2, badgeColor);

        if (isActive) {
            int mx = bx - 10;
            int my = y + ROW_HEIGHT / 2;
            g.fill(mx - 3, my - 3, mx + 3, my + 3, 0xFF4FCB4F);
        }
    }

    /** A not-yet-installed catalog voice: dimmed name + a violet download button. */
    private void renderRemoteRow(GuiGraphics g, RemoteVoice voice, int y, int mouseX, int mouseY) {
        g.fill(panelLeft + 4, y + 1, panelLeft + PANEL_WIDTH - 4, y + ROW_HEIGHT - 1, COLOR_ROW);

        int ix = panelLeft + 8;
        int iy = y + (ROW_HEIGHT - ICON_SIZE) / 2;
        g.fill(ix, iy, ix + ICON_SIZE, iy + ICON_SIZE, letterColor(voice.id()));
        String letter = voice.displayName().isBlank()
                ? "?" : voice.displayName().substring(0, 1).toUpperCase();
        g.drawCenteredString(font, letter, ix + ICON_SIZE / 2, iy + (ICON_SIZE - 8) / 2, 0xFFFFFFFF);

        g.drawString(font, voice.displayName(), ix + ICON_SIZE + 6, y + (ROW_HEIGHT - 8) / 2, 0xFF9FA3B0);

        Component label = downloadLabel(voice);
        int bw = font.width(label) + 8;
        int bx = panelLeft + PANEL_WIDTH - 8 - bw;
        VoiceInstaller.Job job = VoiceInstaller.job(voice.id());
        boolean clickable = job == null || job.status() == VoiceInstaller.Status.ERROR;
        boolean hover = clickable && mouseX >= bx && mouseX < bx + bw
                && mouseY >= Math.max(y + 4, listTop) && mouseY < Math.min(y + ROW_HEIGHT - 4, listBottom);
        g.fill(bx, y + 4, bx + bw, y + ROW_HEIGHT - 4,
                clickable ? (hover ? 0x60C77DFF : 0x38C77DFF) : 0x28FFFFFF);
        int color = job != null && job.status() == VoiceInstaller.Status.ERROR ? 0xFFFF6060 : COLOR_AI;
        g.drawString(font, label, bx + 4, y + (ROW_HEIGHT - 8) / 2, color);
    }

    private Component downloadLabel(RemoteVoice voice) {
        VoiceInstaller.Job job = VoiceInstaller.job(voice.id());
        if (job != null) {
            switch (job.status()) {
                case WAITING -> {
                    return Component.literal("…");
                }
                case DOWNLOADING -> {
                    return Component.literal(
                            (int) (100 * Math.min(1.0, (double) job.bytesDone() / voice.size())) + "%");
                }
                case VERIFYING, EXTRACTING -> {
                    return Component.translatable("gui.rvcvc.row.installing");
                }
                case ERROR -> {
                    return Component.translatable("gui.rvcvc.row.retry");
                }
                case DONE -> { /* registry reload replaces this row momentarily */ }
            }
        }
        return Component.translatable("gui.rvcvc.row.download", fmtBytes(voice.size()));
    }

    private static String fmtBytes(long bytes) {
        if (bytes >= 1_000_000_000L) {
            return String.format(java.util.Locale.ROOT, "%.1f GB", bytes / 1e9);
        }
        return String.format(java.util.Locale.ROOT, "%.0f MB", bytes / 1e6);
    }

    private static int letterColor(String id) {
        int h = id.hashCode();
        int r = 0x50 + ((h >>> 16) & 0x5F);
        int gr = 0x50 + ((h >>> 8) & 0x5F);
        int b = 0x50 + (h & 0x5F);
        return 0xFF000000 | (r << 16) | (gr << 8) | b;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }
        double mouseX = event.x();
        double mouseY = event.y();
        int button = event.button();
        if (mouseX >= panelLeft + 4 && mouseX < panelLeft + PANEL_WIDTH - 4
                && mouseY >= listTop && mouseY < listBottom) {
            int idx = (int) ((mouseY - listTop + scroll) / ROW_HEIGHT);
            if (idx >= 0 && idx < rows.size() && rows.get(idx) instanceof RemoteRow rr && button == 0) {
                RemoteVoice voice = rr.voice();
                int bw = font.width(downloadLabel(voice)) + 8;
                int bx = panelLeft + PANEL_WIDTH - 8 - bw;
                if (mouseX >= bx && mouseX < bx + bw) {
                    VoiceInstaller.install(voice);
                }
                return true;
            }
            if (idx >= 0 && idx < rows.size() && rows.get(idx) instanceof VoiceRow vr) {
                if (button == 0) {
                    // AI voices are unusable until the runtime is downloaded — route the
                    // click to the setup screen instead of silently activating nothing.
                    if (vr.voice().isAi() && !RuntimeSetup.isReady()) {
                        minecraft.setScreen(new AiSetupScreen(this));
                        return true;
                    }
                    RvcClientState.setActiveVoice(vr.voice());
                    RvcClientState.setEnabled(true);
                    toggleButton.setMessage(toggleLabel());
                    return true;
                }
                if (button == 1 && vr.voice() instanceof VoicePreset preset) {
                    minecraft.setScreen(new PresetEditScreen(this, preset));
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (mouseX >= panelLeft && mouseX < panelLeft + PANEL_WIDTH
                && mouseY >= listTop && mouseY < listBottom) {
            scroll = Math.max(0, Math.min(scroll - scrollY * ROW_HEIGHT, maxScroll()));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    private double maxScroll() {
        return Math.max(0, rows.size() * ROW_HEIGHT - (listBottom - listTop));
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
