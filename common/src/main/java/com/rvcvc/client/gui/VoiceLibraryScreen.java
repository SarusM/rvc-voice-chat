package com.rvcvc.client.gui;

import com.rvcvc.library.RemoteVoice;
import com.rvcvc.library.VoiceInstaller;
import com.rvcvc.library.VoiceLibrary;
import com.rvcvc.voice.PresetRegistry;
import com.rvcvc.voice.VoiceRegistry;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;

/**
 * Online voice catalog browser. Voices come from {@link VoiceLibrary} (baked-in catalogs
 * plus player-added index URLs); clicking a row downloads and installs the voice via
 * {@link VoiceInstaller}, after which the registry reloads and it appears in the picker.
 */
public class VoiceLibraryScreen extends Screen {

    private static final int PANEL_WIDTH = 260;
    private static final int ROW_HEIGHT = 26;

    private static final int COLOR_PANEL = 0xE0101014;
    private static final int COLOR_BORDER = 0xFF3A3A44;
    private static final int COLOR_ROW = 0x28FFFFFF;
    private static final int COLOR_ROW_HOVER = 0x48FFFFFF;
    private static final int COLOR_OK = 0xFF80FF80;
    private static final int COLOR_ERR = 0xFFFF6060;
    private static final int COLOR_DIM = 0xFFAAAAAA;

    private final Screen parent;

    private int panelLeft;
    private int panelTop;
    private int panelHeight;
    private int listTop;
    private int listBottom;
    private double scroll;
    private EditBox urlBox;

    public VoiceLibraryScreen(Screen parent) {
        super(Component.translatable("gui.rvcvc.library.title"));
        this.parent = parent;
        VoiceLibrary.refresh();
    }

    @Override
    protected void init() {
        int rows = Math.max(1, VoiceLibrary.voices().size());
        int listHeight = Math.min(rows * ROW_HEIGHT, Math.max(ROW_HEIGHT, height - 180));
        panelHeight = 34 + listHeight + 64;
        panelLeft = (width - PANEL_WIDTH) / 2;
        panelTop = (height - panelHeight) / 2;
        listTop = panelTop + 34;
        listBottom = listTop + listHeight;
        scroll = Math.min(scroll, maxScroll());

        int x = panelLeft + 8;
        int inner = PANEL_WIDTH - 16;

        urlBox = addRenderableWidget(new EditBox(font, x, listBottom + 8, inner - 48, 18,
                Component.translatable("gui.rvcvc.library.add_hint")));
        urlBox.setMaxLength(400);
        urlBox.setHint(Component.translatable("gui.rvcvc.library.add_hint"));
        addRenderableWidget(Button.builder(Component.translatable("gui.rvcvc.library.add"), b -> {
            if (VoiceLibrary.addSource(urlBox.getValue())) {
                urlBox.setValue("");
                VoiceLibrary.refresh();
            }
        }).bounds(x + inner - 44, listBottom + 7, 44, 20).build());

        int half = (inner - 4) / 2;
        addRenderableWidget(Button.builder(Component.translatable("gui.rvcvc.library.refresh"), b -> {
            VoiceLibrary.refresh();
            rebuildWidgets();
        }).bounds(x, listBottom + 32, half, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.rvcvc.library.back"), b -> onClose())
                .bounds(x + half + 4, listBottom + 32, inner - half - 4, 20).build());
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(g, mouseX, mouseY, partialTick);

        // A finished install means new files on disk — pick them up once, on the render thread.
        if (VoiceInstaller.consumeVoicesChanged()) {
            VoiceRegistry.reload();
            PresetRegistry.reload();
            VoiceIcons.refresh();
        }

        int right = panelLeft + PANEL_WIDTH;
        int bottom = panelTop + panelHeight;
        g.fill(panelLeft - 1, panelTop - 1, right + 1, bottom + 1, COLOR_BORDER);
        g.fill(panelLeft, panelTop, right, bottom, COLOR_PANEL);

        g.drawCenteredString(font, title, panelLeft + PANEL_WIDTH / 2, panelTop + 7, 0xFFFFFFFF);
        g.drawCenteredString(font, statusLine(), panelLeft + PANEL_WIDTH / 2, panelTop + 21, statusColor());

        renderList(g, mouseX, mouseY);
    }

    private Component statusLine() {
        if (VoiceLibrary.isLoading()) {
            return Component.translatable("gui.rvcvc.library.loading");
        }
        if (VoiceLibrary.sources().isEmpty()) {
            return Component.translatable("gui.rvcvc.library.no_sources");
        }
        if (VoiceLibrary.failedSources() > 0) {
            return Component.translatable("gui.rvcvc.library.errors", VoiceLibrary.failedSources());
        }
        return Component.translatable("gui.rvcvc.library.status",
                VoiceLibrary.voices().size(), VoiceLibrary.okSources());
    }

    private int statusColor() {
        return VoiceLibrary.failedSources() > 0 ? COLOR_ERR : COLOR_DIM;
    }

    private void renderList(GuiGraphics g, int mouseX, int mouseY) {
        List<RemoteVoice> voices = VoiceLibrary.voices();
        if (voices.isEmpty()) {
            g.drawCenteredString(font, Component.translatable("gui.rvcvc.library.empty"),
                    panelLeft + PANEL_WIDTH / 2, (listTop + listBottom) / 2 - 4, 0xFF888888);
            return;
        }

        g.enableScissor(panelLeft, listTop, panelLeft + PANEL_WIDTH, listBottom);
        int y = listTop - (int) scroll;
        for (RemoteVoice voice : voices) {
            if (y + ROW_HEIGHT >= listTop && y <= listBottom) {
                renderRow(g, voice, y, mouseX, mouseY);
            }
            y += ROW_HEIGHT;
        }
        g.disableScissor();

        int contentHeight = voices.size() * ROW_HEIGHT;
        int viewHeight = listBottom - listTop;
        if (contentHeight > viewHeight) {
            int barHeight = Math.max(12, viewHeight * viewHeight / contentHeight);
            int barY = listTop + (int) ((viewHeight - barHeight) * (scroll / maxScroll()));
            g.fill(panelLeft + PANEL_WIDTH - 3, listTop, panelLeft + PANEL_WIDTH - 1, listBottom, 0x40FFFFFF);
            g.fill(panelLeft + PANEL_WIDTH - 3, barY, panelLeft + PANEL_WIDTH - 1, barY + barHeight, 0xC0FFFFFF);
        }
    }

    private void renderRow(GuiGraphics g, RemoteVoice voice, int y, int mouseX, int mouseY) {
        boolean hover = mouseX >= panelLeft + 4 && mouseX < panelLeft + PANEL_WIDTH - 4
                && mouseY >= Math.max(y, listTop) && mouseY < Math.min(y + ROW_HEIGHT, listBottom);
        g.fill(panelLeft + 4, y + 1, panelLeft + PANEL_WIDTH - 4, y + ROW_HEIGHT - 1,
                hover ? COLOR_ROW_HOVER : COLOR_ROW);

        String label = voice.displayName();
        if (!voice.author().isBlank()) {
            label += " §7— " + voice.author();
        }
        g.drawString(font, label, panelLeft + 10, y + (ROW_HEIGHT - 8) / 2, 0xFFFFFFFF);

        Component state = rowState(voice);
        g.drawString(font, state, panelLeft + PANEL_WIDTH - 10 - font.width(state),
                y + (ROW_HEIGHT - 8) / 2, rowStateColor(voice));
    }

    private Component rowState(RemoteVoice voice) {
        VoiceInstaller.Job job = VoiceInstaller.job(voice.id());
        if (job != null) {
            switch (job.status()) {
                case WAITING -> {
                    return Component.translatable("gui.rvcvc.library.state.waiting");
                }
                case DOWNLOADING -> {
                    return Component.literal(
                            (int) (100 * Math.min(1.0, (double) job.bytesDone() / voice.size())) + "%");
                }
                case VERIFYING, EXTRACTING -> {
                    return Component.translatable("gui.rvcvc.library.state.installing");
                }
                case ERROR -> {
                    return Component.translatable("gui.rvcvc.library.state.error");
                }
                case DONE -> { /* fall through to the installed check */ }
            }
        }
        if (VoiceInstaller.installed(voice)) {
            return Component.translatable("gui.rvcvc.library.state.installed");
        }
        return Component.literal(fmtBytes(voice.size()));
    }

    private int rowStateColor(RemoteVoice voice) {
        VoiceInstaller.Job job = VoiceInstaller.job(voice.id());
        if (job != null && job.status() == VoiceInstaller.Status.ERROR) {
            return COLOR_ERR;
        }
        if ((job != null && job.status() == VoiceInstaller.Status.DONE) || VoiceInstaller.installed(voice)) {
            return COLOR_OK;
        }
        return COLOR_DIM;
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }
        double mouseX = event.x();
        double mouseY = event.y();
        if (event.button() == 0 && mouseX >= panelLeft + 4 && mouseX < panelLeft + PANEL_WIDTH - 4
                && mouseY >= listTop && mouseY < listBottom) {
            int idx = (int) ((mouseY - listTop + scroll) / ROW_HEIGHT);
            List<RemoteVoice> voices = VoiceLibrary.voices();
            if (idx >= 0 && idx < voices.size()) {
                RemoteVoice voice = voices.get(idx);
                if (!VoiceInstaller.installed(voice)) {
                    VoiceInstaller.install(voice);
                }
                return true;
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
        return Math.max(0, VoiceLibrary.voices().size() * ROW_HEIGHT - (listBottom - listTop));
    }

    private static String fmtBytes(long bytes) {
        if (bytes >= 1_000_000_000L) {
            return String.format(Locale.ROOT, "%.1f GB", bytes / 1e9);
        }
        return String.format(Locale.ROOT, "%.0f MB", bytes / 1e6);
    }

    @Override
    public void onClose() {
        // Installs keep running on their own thread; re-open the screen to check progress.
        minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
