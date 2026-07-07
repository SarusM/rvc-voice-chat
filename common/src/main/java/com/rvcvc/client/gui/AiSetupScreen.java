package com.rvcvc.client.gui;

import com.rvcvc.setup.DownloadManager;
import com.rvcvc.setup.RuntimeSetup;
import com.rvcvc.setup.SetupComponent;
import com.rvcvc.setup.SetupManifest;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;

/**
 * One-time AI engine installer. Lists every {@link SetupManifest} component with its size
 * and live status, shows an overall progress bar, and drives {@link DownloadManager}.
 * Downloads are pause/resume-safe, so closing this screen (or the game) loses nothing.
 */
public class AiSetupScreen extends Screen {

    private static final int PANEL_WIDTH = 280;
    private static final int ROW_HEIGHT = 12;

    private static final int COLOR_PANEL = 0xE0101014;
    private static final int COLOR_BORDER = 0xFF3A3A44;
    private static final int COLOR_OK = 0xFF80FF80;
    private static final int COLOR_ERR = 0xFFFF6060;
    private static final int COLOR_DIM = 0xFFAAAAAA;
    private static final int COLOR_BAR_BG = 0xFF26262E;
    private static final int COLOR_BAR = 0xFF4FCB4F;

    private final Screen parent;
    private final List<SetupComponent> components;

    private int panelLeft;
    private int panelTop;
    private int panelHeight;
    private int introTop;
    private int introHeight;
    private int rowsTop;
    private int barTop;
    private int errorTop;

    private Button actionButton;
    private Button backButton;

    public AiSetupScreen(Screen parent) {
        super(Component.translatable("gui.rvcvc.setup.title"));
        this.parent = parent;
        this.components = SetupManifest.osSupported() ? SetupManifest.components() : List.of();
    }

    @Override
    protected void init() {
        introHeight = font.wordWrapHeight(intro(), PANEL_WIDTH - 16);
        int rowsHeight = components.size() * ROW_HEIGHT;
        panelHeight = 34 + introHeight + 6 + rowsHeight + 6 + 12 + 4 + 12 + 8 + 20 + 8;
        panelLeft = (width - PANEL_WIDTH) / 2;
        panelTop = (height - panelHeight) / 2;
        introTop = panelTop + 34;
        rowsTop = introTop + introHeight + 6;
        barTop = rowsTop + rowsHeight + 6;
        errorTop = barTop + 12 + 4;

        int x = panelLeft + 8;
        int inner = PANEL_WIDTH - 16;
        int half = (inner - 4) / 2;
        int buttonsY = errorTop + 12 + 8;

        actionButton = addRenderableWidget(Button.builder(actionLabel(), b -> {
            if (DownloadManager.isRunning()) {
                DownloadManager.pause();
            } else {
                DownloadManager.start();
            }
        }).bounds(x, buttonsY, half, 20).build());
        backButton = addRenderableWidget(Button.builder(Component.translatable("gui.rvcvc.setup.back"),
                b -> onClose()).bounds(x + half + 4, buttonsY, inner - half - 4, 20).build());
    }

    private Component intro() {
        return Component.translatable("gui.rvcvc.setup.intro");
    }

    private Component actionLabel() {
        if (DownloadManager.isRunning()) {
            return Component.translatable("gui.rvcvc.setup.stop");
        }
        long remaining = RuntimeSetup.missingComponents().stream().mapToLong(SetupComponent::size).sum();
        return Component.translatable("gui.rvcvc.setup.start", fmtBytes(remaining));
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(g, mouseX, mouseY, partialTick);

        RuntimeSetup.State state = RuntimeSetup.state();
        boolean running = DownloadManager.isRunning();

        actionButton.setMessage(actionLabel());
        actionButton.visible = state == RuntimeSetup.State.NOT_READY || running;
        actionButton.active = running || !RuntimeSetup.missingComponents().isEmpty();

        int right = panelLeft + PANEL_WIDTH;
        int bottom = panelTop + panelHeight;
        g.fill(panelLeft - 1, panelTop - 1, right + 1, bottom + 1, COLOR_BORDER);
        g.fill(panelLeft, panelTop, right, bottom, COLOR_PANEL);

        g.drawCenteredString(font, title, panelLeft + PANEL_WIDTH / 2, panelTop + 7, 0xFFFFFFFF);
        g.drawCenteredString(font, statusLine(state, running), panelLeft + PANEL_WIDTH / 2, panelTop + 21,
                statusColor(state));

        g.drawWordWrap(font, intro(), panelLeft + 8, introTop, PANEL_WIDTH - 16, COLOR_DIM);

        int y = rowsTop;
        for (SetupComponent c : components) {
            g.drawString(font, Component.translatable(c.translationKey()), panelLeft + 8, y + 2, 0xFFFFFFFF);
            Component status = componentStatus(c);
            g.drawString(font, status, right - 8 - font.width(status), y + 2, componentColor(c));
            y += ROW_HEIGHT;
        }

        renderProgressBar(g);
        renderErrorLine(g, state);
    }

    private void renderProgressBar(GuiGraphics g) {
        long total = DownloadManager.totalBytes();
        if (total <= 0) {
            return;
        }
        long done = DownloadManager.doneBytes();
        int x0 = panelLeft + 8;
        int x1 = panelLeft + PANEL_WIDTH - 8;
        g.fill(x0, barTop, x1, barTop + 12, COLOR_BAR_BG);
        int fill = (int) ((x1 - x0) * Math.min(1.0, (double) done / total));
        g.fill(x0, barTop, x0 + fill, barTop + 12, COLOR_BAR);
        Component label = Component.translatable("gui.rvcvc.setup.total", fmtBytes(done), fmtBytes(total));
        g.drawCenteredString(font, label, panelLeft + PANEL_WIDTH / 2, barTop + 2, 0xFFFFFFFF);
    }

    private void renderErrorLine(GuiGraphics g, RuntimeSetup.State state) {
        String message = DownloadManager.error() != null ? DownloadManager.error()
                : state == RuntimeSetup.State.FAILED ? RuntimeSetup.error() : null;
        if (message == null) {
            return;
        }
        String clipped = font.plainSubstrByWidth(message, PANEL_WIDTH - 16);
        g.drawString(font, clipped, panelLeft + 8, errorTop + 2, COLOR_ERR);
    }

    private Component statusLine(RuntimeSetup.State state, boolean running) {
        if (running) {
            return Component.translatable("gui.rvcvc.setup.state.downloading");
        }
        return switch (state) {
            case READY -> Component.translatable("gui.rvcvc.setup.ready");
            case BOOTSTRAPPING -> Component.translatable("gui.rvcvc.setup.activating");
            case FAILED -> Component.translatable("gui.rvcvc.setup.failed");
            case UNSUPPORTED -> Component.translatable("gui.rvcvc.setup.unsupported");
            case NOT_READY -> Component.translatable("gui.rvcvc.setup.needed");
        };
    }

    private int statusColor(RuntimeSetup.State state) {
        return switch (state) {
            case READY -> COLOR_OK;
            case FAILED, UNSUPPORTED -> COLOR_ERR;
            default -> COLOR_DIM;
        };
    }

    private Component componentStatus(SetupComponent c) {
        DownloadManager.Item item = findItem(c);
        if (item != null) {
            return switch (item.status()) {
                case PENDING -> Component.translatable("gui.rvcvc.setup.state.pending");
                case DOWNLOADING -> Component.literal(
                        (int) (100 * Math.min(1.0, (double) item.bytesDone() / c.size())) + "%");
                case VERIFYING -> Component.translatable("gui.rvcvc.setup.state.verifying");
                case EXTRACTING -> Component.translatable("gui.rvcvc.setup.state.extracting");
                case DONE -> Component.translatable("gui.rvcvc.setup.state.done");
                case ERROR -> Component.translatable("gui.rvcvc.setup.state.error");
            };
        }
        return RuntimeSetup.installed(c)
                ? Component.translatable("gui.rvcvc.setup.state.done")
                : Component.literal(fmtBytes(c.size()));
    }

    private int componentColor(SetupComponent c) {
        DownloadManager.Item item = findItem(c);
        if (item != null) {
            return switch (item.status()) {
                case DONE -> COLOR_OK;
                case ERROR -> COLOR_ERR;
                case PENDING -> COLOR_DIM;
                default -> 0xFFFFFFFF;
            };
        }
        return RuntimeSetup.installed(c) ? COLOR_OK : COLOR_DIM;
    }

    private static DownloadManager.Item findItem(SetupComponent c) {
        for (DownloadManager.Item item : DownloadManager.items()) {
            if (item.component.id().equals(c.id())) {
                return item;
            }
        }
        return null;
    }

    private static String fmtBytes(long bytes) {
        if (bytes >= 1_000_000_000L) {
            return String.format(Locale.ROOT, "%.1f GB", bytes / 1e9);
        }
        if (bytes >= 1_000_000L) {
            return String.format(Locale.ROOT, "%.0f MB", bytes / 1e6);
        }
        return String.format(Locale.ROOT, "%.0f KB", bytes / 1e3);
    }

    @Override
    public void onClose() {
        // Keep downloads running: DownloadManager lives on its own thread and the voice
        // screen re-opens this screen to check progress.
        minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
