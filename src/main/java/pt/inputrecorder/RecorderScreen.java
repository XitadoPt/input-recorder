package pt.inputrecorder;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.GlStateManager;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.GL11;

public final class RecorderScreen extends GuiScreen {
    private static final int OVERLAY = 0xB4050608, PANEL = 0xFF111318, PANEL_EDGE = 0xFF262A35;
    private static final int SURFACE = 0xFF181B22, SURFACE_HOVER = 0xFF1E222B, SURFACE_SELECTED = 0xFF242937;
    private static final int EDGE = 0xFF2A2F3B, TEXT = 0xFFF1F3F7, TEXT_DIM = 0xFFA9AFBC, MUTED = 0xFF6C7282;
    private static final int RED = 0xFFFF4D5E, GREEN = 0xFF34D399, GREEN_INK = 0xFF052A1D, AMBER = 0xFFFFB547;
    private static final int WAVE_WORLD = 0xFF5B6273, WAVE_BUCKETS = 160;
    private static final long CONFIRM_MS = 3500;
    private final RecorderController controller;
    private final SimpleDateFormat shortDate = new SimpleDateFormat("dd/MM HH:mm", Locale.ROOT);
    private final SimpleDateFormat longDate = new SimpleDateFormat("dd/MM/yyyy 'às' HH:mm", Locale.ROOT);
    private final Map<String, RecordingStore.Info> files = new HashMap<String, RecordingStore.Info>();
    private final Map<String, int[]> hits = new HashMap<String, int[]>();
    private final Map<String, Float> hover = new HashMap<String, Float>();
    private ClickGuiRenderer ui;
    private GuiTextField search, recordName;
    private List<String> names = new ArrayList<String>(), filtered = new ArrayList<String>();
    private String selected, previewError;
    private Recording preview;
    private int containerOpens;
    private float[] activity;
    private boolean[] inMenu;
    private int px, py, pw, ph, pad, headerH, footerH, bodyTop, bodyBottom;
    private int leftX, leftW, rightX, rightW, searchY, searchH, listTop, listBottom, rowH, scroll;
    private boolean positioned, compact, dragging, draggingScroll;
    private int dragX, dragY;
    private String toast, confirmDelete, lastClickName;
    private boolean toastError;
    private long toastUntil, confirmUntil, lastClickTime, openedAt, lastDraw;

    public RecorderScreen(RecorderController controller) { this.controller = controller; }

    @Override public void initGui() {
        Keyboard.enableRepeatEvents(true);
        int scale = new ScaledResolution(mc).getScaleFactor();
        if (ui != null && ui.scale() != scale) { ui.close(); ui = null; }
        if (ui == null) ui = new ClickGuiRenderer(scale);
        if (search == null) {
            search = new GuiTextField(0, fontRendererObj, 0, 0, 180, 20);
            recordName = new GuiTextField(1, fontRendererObj, 0, 0, 180, 20);
            search.setMaxStringLength(64);
            recordName.setMaxStringLength(64);
            openedAt = System.currentTimeMillis();
        }
        buttonList.clear();
        pw = Math.min(580, width - 16);
        ph = Math.min(340, height - 16);
        compact = ph < 280 || pw < 480;
        if (!positioned) { px = (width - pw) / 2; py = (height - ph) / 2; positioned = true; }
        clampPanel();
        layout();
        refresh();
    }

    private void layout() {
        pad = compact ? 10 : 14;
        headerH = compact ? 30 : 38;
        footerH = compact ? 34 : 42;
        bodyTop = py + headerH + (compact ? 8 : 12);
        bodyBottom = py + ph - footerH - (compact ? 6 : 10);
        int gap = compact ? 10 : 14;
        leftX = px + pad;
        leftW = Math.round((pw - pad * 2 - gap) * 0.47f);
        rightX = leftX + leftW + gap;
        rightW = px + pw - pad - rightX;
        searchY = bodyTop + (compact ? 12 : 14);
        searchH = compact ? 16 : 18;
        listTop = searchY + searchH + 6;
        listBottom = bodyBottom;
        rowH = compact ? 20 : 28;
        clampScroll();
    }

    private void clampPanel() {
        px = Math.max(4, Math.min(px, width - pw - 4));
        py = Math.max(4, Math.min(py, height - ph - 4));
    }

    // ---------------------------------------------------------------- data

    private void refresh() {
        try {
            names = controller.list();
            files.clear();
            for (String name : names) {
                try { files.put(name, controller.fileInfo(name)); }
                catch (IOException | IllegalArgumentException ignored) { }
            }
            if (selected == null || !names.contains(selected)) {
                Recording loaded = controller.getLoadedRecording();
                selected = loaded != null && names.contains(loaded.name) ? loaded.name : (names.isEmpty() ? null : names.get(0));
            }
            select(selected);
            filter();
            reveal();
        } catch (IOException exception) {
            names.clear();
            filtered.clear();
            select(null);
            showToast(exception.getMessage(), true);
        }
    }

    private void filter() {
        filtered = new ArrayList<String>();
        String query = search.getText().toLowerCase(Locale.ROOT);
        for (String name : names) if (name.toLowerCase(Locale.ROOT).contains(query)) filtered.add(name);
        clampScroll();
    }

    private void select(String name) {
        if (name == null || !name.equals(confirmDelete)) confirmDelete = null;
        selected = name;
        preview = null;
        previewError = null;
        containerOpens = 0;
        activity = null;
        inMenu = null;
        if (name == null) return;
        try {
            preview = controller.inspect(name);
            summarize(preview);
        } catch (IOException | IllegalArgumentException exception) {
            String message = exception.getMessage() == null ? "" : exception.getMessage();
            previewError = message.startsWith("Gravacao invalida: ") ? message.substring(19) : message;
        }
    }

    /** Input activity over time, like the waveform of an audio recorder, and where an inventory was open. */
    private void summarize(Recording recording) {
        int frames = recording.frames.size(), buckets = Math.min(WAVE_BUCKETS, frames);
        float[] sum = new float[buckets];
        int[] count = new int[buckets], menu = new int[buckets];
        Recording.Frame previous = null;
        for (int i = 0; i < frames; i++) {
            Recording.Frame frame = recording.frames.get(i);
            int bucket = (int) ((long) i * buckets / frames);
            float value = 0;
            if (frame.keyEvents != null) value += frame.keyEvents.size() * 2;
            for (int presses : frame.presses) value += presses * 2;
            for (boolean held : frame.held) if (held) value += 0.6f;
            if (frame.keysHeld != null) value += frame.keysHeld.length * 0.6f;
            if (frame.container != null) {
                value += frame.container.mouseEvents.size() * 1.5f;
                if (frame.container.opened) containerOpens++;
                menu[bucket]++;
            }
            if (previous != null) {
                float turn = Math.abs(net.minecraft.util.MathHelper.wrapAngleTo180_float(frame.yaw - previous.yaw))
                        + Math.abs(frame.pitch - previous.pitch);
                value += Math.min(4, turn / 5);
            }
            sum[bucket] += value;
            count[bucket]++;
            previous = frame;
        }
        activity = new float[buckets];
        inMenu = new boolean[buckets];
        float max = 0;
        for (int i = 0; i < buckets; i++) {
            activity[i] = count[i] == 0 ? 0 : sum[i] / count[i];
            max = Math.max(max, activity[i]);
            inMenu[i] = menu[i] * 2 >= Math.max(1, count[i]);
        }
        for (int i = 0; i < buckets; i++) activity[i] = max == 0 ? 0 : (float) Math.sqrt(activity[i] / max);
    }

    private void reveal() {
        int index = filtered.indexOf(selected);
        if (index < 0) return;
        int top = index * rowH, view = listBottom - listTop;
        if (top < scroll) scroll = top;
        if (top + rowH > scroll + view) scroll = top + rowH - view;
        clampScroll();
    }

    private int maxScroll() { return Math.max(0, filtered.size() * rowH - Math.max(0, listBottom - listTop)); }

    private void clampScroll() { scroll = Math.max(0, Math.min(scroll, maxScroll())); }

    private void showToast(String text, boolean error) {
        toast = text == null ? "Falha ao acessar a gravacao." : text;
        toastError = error;
        toastUntil = System.currentTimeMillis() + (error ? 6000 : 3500);
    }

    // ---------------------------------------------------------------- actions

    private boolean loadSelected() {
        if (selected == null || preview == null) return false;
        try {
            controller.load(selected);
            preview = controller.getLoadedRecording();
            showToast("Pronta no " + controller.playKeyName() + ": " + selected, false);
            return true;
        } catch (IOException | IllegalArgumentException exception) { showToast(exception.getMessage(), true); return false; }
    }

    private void play() {
        if (mc.thePlayer == null || mc.theWorld == null || mc.thePlayer.isDead) { showToast("Entre em um mundo para reproduzir.", true); return; }
        if (preview == null) return;
        if (preview.dimension != mc.thePlayer.dimension) { showToast("Entre na mesma dimensão da gravação.", true); return; }
        if (!loadSelected()) return;
        closeMenu();
        controller.requestPlay(null);
    }

    private void record() {
        String name = recordName.getText().trim();
        if (mc.thePlayer == null || mc.theWorld == null) { showToast("Entre em um mundo para gravar.", true); return; }
        try {
            controller.validateNewName(name.isEmpty() ? null : name);
            closeMenu();
            controller.requestRecord(name.isEmpty() ? null : name);
        } catch (IOException | IllegalArgumentException exception) {
            showToast(exception.getMessage(), true);
            recordName.setFocused(true);
        }
    }

    /** First press asks for confirmation, the second one within a few seconds deletes. */
    private void delete() {
        if (selected == null) return;
        long now = System.currentTimeMillis();
        if (!selected.equals(confirmDelete) || now > confirmUntil) {
            confirmDelete = selected;
            confirmUntil = now + CONFIRM_MS;
            return;
        }
        String name = selected;
        int index = filtered.indexOf(name);
        try {
            controller.delete(name);
            confirmDelete = null;
            showToast("Gravação apagada: " + name, false);
            names.remove(name);
            filter();
            selected = filtered.isEmpty() ? null : filtered.get(Math.max(0, Math.min(index, filtered.size() - 1)));
            refresh();
        } catch (IOException | IllegalArgumentException exception) {
            showToast("Não foi possível apagar: " + exception.getMessage(), true);
        }
    }

    private void moveSelection(int step) {
        if (filtered.isEmpty()) return;
        int index = filtered.indexOf(selected);
        index = index < 0 ? 0 : Math.max(0, Math.min(filtered.size() - 1, index + step));
        select(filtered.get(index));
        reveal();
    }

    private void closeMenu() { mc.displayGuiScreen(null); mc.setIngameFocus(); }

    // ---------------------------------------------------------------- drawing

    @Override public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        boolean cull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        GlStateManager.disableCull();
        GlStateManager.disableDepth();
        GlStateManager.disableLighting();
        try {
            drawContent(mouseX, mouseY);
        } finally {
            if (cull) GlStateManager.enableCull(); else GlStateManager.disableCull();
            GlStateManager.color(1, 1, 1, 1);
            GlStateManager.enableTexture2D();
            GlStateManager.enableAlpha();
            GlStateManager.enableDepth();
        }
    }

    private void drawContent(int mx, int my) {
        if (dragging) { px = mx - dragX; py = my - dragY; clampPanel(); layout(); }
        if (draggingScroll && maxScroll() > 0) {
            float ratio = (my - listTop) / (float) Math.max(1, listBottom - listTop);
            scroll = Math.round(Math.max(0, Math.min(1, ratio)) * maxScroll());
        }
        if (confirmDelete != null && System.currentTimeMillis() > confirmUntil) confirmDelete = null;
        long now = System.nanoTime();
        float delta = lastDraw == 0 ? 1 : Math.min(1, (now - lastDraw) / 90000000f);
        lastDraw = now;
        float open = Math.min(1, (System.currentTimeMillis() - openedAt) / 160f);
        open = 1 - (1 - open) * (1 - open);
        hits.clear();

        ClickGuiRenderer.rect(0, 0, width, height, ClickGuiRenderer.alpha(OVERLAY, open));
        GlStateManager.pushMatrix();
        GlStateManager.translate(0, Math.round((1 - open) * 8), 0);
        for (int layer = 8; layer > 0; layer -= 2) {
            ClickGuiRenderer.rounded(px - layer, py - layer + 3, pw + layer * 2, ph + layer * 2, 10 + layer, 0x0C000000);
        }
        ClickGuiRenderer.rounded(px, py, pw, ph, 10, PANEL);
        ClickGuiRenderer.outline(px, py, pw, ph, 10, PANEL_EDGE);
        drawHeader(mx, my, delta);
        drawList(mx, my, delta);
        drawDetails(mx, my, delta);
        drawFooter(mx, my, delta);
        drawToast();
        GlStateManager.popMatrix();
    }

    private void drawHeader(int mx, int my, float delta) {
        float cy = py + headerH / 2f;
        float pulse = 0.65f + 0.35f * (float) Math.sin(System.currentTimeMillis() / 400.0);
        ClickGuiRenderer.ring(px + pad + 7, cy, 7, 1.5f, ClickGuiRenderer.alpha(RED, 0.45f));
        ClickGuiRenderer.circle(px + pad + 7, cy, 3.6f, ClickGuiRenderer.alpha(RED, pulse));
        float titleX = px + pad + 21;
        ui.title.draw("Input Recorder", titleX, cy - ui.title.height() / 2, TEXT);

        int size = compact ? 16 : 20, cx = px + pw - pad - size, top = Math.round(cy - size / 2f);
        boolean hot = hit("close", cx, top, size, size, mx, my);
        float amount = animate("close", hot, delta);
        ClickGuiRenderer.rounded(cx, top, size, size, 5, ClickGuiRenderer.mix(PANEL, 0xFF3A2129, amount));
        ClickGuiRenderer.closeIcon(cx + size / 2f, top + size / 2f, ClickGuiRenderer.mix(MUTED, 0xFFFF8A96, amount));

        String[][] keys = {{controller.recordKeyName(), "gravar"}, {controller.playKeyName(), "reproduzir"},
                {controller.stopKeyName(), "parar"}, {controller.loopKeyName(), "loop"}};
        float x = cx - 10, space = x - (titleX + ui.title.width("Input Recorder") + 16);
        float needed = 0;
        for (String[] key : keys) needed += chipWidth(key[0], key[1]) + 6;
        if (needed <= space) {
            for (int i = keys.length - 1; i >= 0; i--) {
                x -= chipWidth(keys[i][0], keys[i][1]);
                drawChip(keys[i][0], keys[i][1], x, cy);
                x -= 6;
            }
        }
        ClickGuiRenderer.rect(px + 1, py + headerH, pw - 2, 1, PANEL_EDGE);
    }

    private float chipWidth(String key, String label) {
        return Math.max(13, ui.small.width(key) + 8) + 4 + ui.small.width(label);
    }

    private void drawChip(String key, String label, float x, float cy) {
        float keyW = Math.max(13, ui.small.width(key) + 8), h = ui.small.height() + 4;
        ClickGuiRenderer.rounded(x, cy - h / 2, keyW, h, 3, 0xFF232733);
        ui.small.centered(key, x + keyW / 2, cy - ui.small.height() / 2, TEXT_DIM);
        ui.small.draw(label, x + keyW + 4, cy - ui.small.height() / 2, MUTED);
    }

    private void drawList(int mx, int my, float delta) {
        ui.small.draw("GRAVAÇÕES", leftX, bodyTop, MUTED);
        String count = String.valueOf(names.size());
        float countX = leftX + ui.small.width("GRAVAÇÕES") + 5, countW = ui.small.width(count) + 7;
        ClickGuiRenderer.rounded(countX, bodyTop - 1, countW, ui.small.height() + 2, 4, 0xFF232733);
        ui.small.centered(count, countX + countW / 2, bodyTop, TEXT_DIM);
        int refreshX = leftX + leftW - 14;
        boolean refreshHot = hit("refresh", refreshX, bodyTop - 4, 14, 14, mx, my);
        ClickGuiRenderer.refreshIcon(refreshX + 7, bodyTop + 3, refreshHot ? TEXT : MUTED);

        input(search, "Buscar…", leftX, searchY, leftW, searchH, true);

        int view = listBottom - listTop, max = maxScroll(), rowW = leftW - (max > 0 ? 7 : 0);
        scissor(leftX - 1, listTop, leftW + 2, view);
        try {
            Recording loaded = controller.getLoadedRecording();
            for (int i = Math.max(0, scroll / rowH); i < filtered.size(); i++) {
                int y = listTop + i * rowH - scroll;
                if (y >= listBottom) break;
                drawRow(filtered.get(i), leftX, y, rowW, mx, my, delta,
                        loaded != null && filtered.get(i).equals(loaded.name));
            }
        } finally { GL11.glDisable(GL11.GL_SCISSOR_TEST); }

        if (filtered.isEmpty()) {
            float cy = listTop + Math.min(view / 2f, 40);
            if (names.isEmpty()) {
                ClickGuiRenderer.ring(leftX + leftW / 2f, cy - 12, 8, 1.5f, ClickGuiRenderer.alpha(RED, 0.5f));
                ClickGuiRenderer.circle(leftX + leftW / 2f, cy - 12, 3.5f, ClickGuiRenderer.alpha(RED, 0.8f));
                ui.regular.centered("Nenhuma gravação ainda", leftX + leftW / 2f, cy + 2, TEXT_DIM);
                ui.small.centered("Use " + controller.recordKeyName() + " no mundo para gravar", leftX + leftW / 2f, cy + 15, MUTED);
            } else ui.regular.centered("Nada encontrado", leftX + leftW / 2f, cy - 4, MUTED);
        }
        if (max > 0) {
            float thumb = Math.max(14, view * view / (float) (filtered.size() * rowH));
            float top = listTop + scroll / (float) max * (view - thumb);
            ClickGuiRenderer.rounded(leftX + leftW - 3, listTop, 3, view, 1.5f, 0xFF1D2028);
            ClickGuiRenderer.rounded(leftX + leftW - 3, top, 3, thumb, 1.5f, draggingScroll ? TEXT_DIM : 0xFF4A505E);
        }
    }

    private void drawRow(String name, int x, int y, int w, int mx, int my, float delta, boolean loaded) {
        boolean chosen = name.equals(selected);
        boolean hot = inside(mx, my, x, y, w, rowH - 2) && my >= listTop && my < listBottom;
        float amount = animate("row:" + name, hot || chosen, delta);
        int fill = chosen ? SURFACE_SELECTED : ClickGuiRenderer.alpha(SURFACE_HOVER, amount);
        ClickGuiRenderer.rounded(x, y, w, rowH - 2, 6, fill);
        if (chosen) ClickGuiRenderer.rounded(x, y + 4, 2.5f, rowH - 10, 1.25f, RED);

        float right = x + w - 8;
        if (loaded) {
            String tag = controller.playKeyName();
            float tagW = ui.small.width(tag) + 8, tagH = ui.small.height() + 2, tagY = y + (rowH - 2) / 2f - tagH / 2;
            ClickGuiRenderer.rounded(right - tagW, tagY, tagW, tagH, 4, 0x2634D399);
            ui.small.centered(tag, right - tagW / 2, tagY + 1, GREEN);
            right -= tagW + 6;
        }
        RecordingStore.Info info = files.get(name);
        int nameColor = chosen ? TEXT : TEXT_DIM;
        if (compact) {
            float textY = y + (rowH - 2) / 2f - ui.regular.height() / 2;
            String date = info == null ? "" : shortDate.format(new Date(info.modified));
            float dateW = ui.small.width(date);
            if (right - dateW - 8 > x + 60) {
                ui.small.right(date, right, y + (rowH - 2) / 2f - ui.small.height() / 2, MUTED);
                right -= dateW + 8;
            }
            ui.regular.draw(ui.regular.trim(name, right - x - 10), x + 9, textY, nameColor);
        } else {
            ui.regular.draw(ui.regular.trim(name, right - x - 10), x + 9, y + 3, nameColor);
            String meta = info == null ? "" : shortDate.format(new Date(info.modified)) + "  •  " + bytes(info.bytes);
            ui.small.draw(ui.small.trim(meta, right - x - 10), x + 9, y + 15, MUTED);
        }
    }

    private void drawDetails(int mx, int my, float delta) {
        int x = rightX, w = rightW;
        if (selected == null) {
            ui.regular.centered("Selecione uma gravação", x + w / 2f, (bodyTop + bodyBottom) / 2f - 6, MUTED);
            return;
        }
        float y = bodyTop - 2;
        ui.title.draw(ui.title.trim(selected, w), x, y, TEXT);
        y += ui.title.height() + 1;
        RecordingStore.Info info = files.get(selected);
        Recording loaded = controller.getLoadedRecording();
        float subX = x;
        if (preview != null && loaded != null && selected.equals(loaded.name)) {
            String tag = "NO " + controller.playKeyName();
            float tagW = ui.small.width(tag) + 8;
            ClickGuiRenderer.rounded(x, y, tagW, ui.small.height() + 2, 4, 0x2634D399);
            ui.small.centered(tag, x + tagW / 2, y + 1, GREEN);
            subX += tagW + 6;
        }
        if (info != null) ui.small.draw(ui.small.trim("Gravada em " + longDate.format(new Date(info.modified)), x + w - subX), subX, y + 1, MUTED);
        y += ui.small.height() + (compact ? 7 : 10);

        if (previewError != null) {
            float h = compact ? 30 : 38;
            ClickGuiRenderer.rounded(x, y, w, h, 7, 0x1FFF4D5E);
            ClickGuiRenderer.outline(x, y, w, h, 7, 0x55FF4D5E);
            ui.bold.draw("Arquivo inválido", x + 9, y + (compact ? 3 : 6), 0xFFFF7A86);
            ui.small.draw(ui.small.trim(previewError, w - 18), x + 9, y + (compact ? 16 : 21), TEXT_DIM);
            y += h + 8;
        } else if (compact) {
            String line = duration(preview.frames.size()) + "  •  " + dimension(preview.dimension)
                    + "  •  " + menus(containerOpens);
            ui.small.draw(ui.small.trim(line, w), x, y, TEXT_DIM);
            y += ui.small.height() + 7;
        } else {
            float tileW = (w - 6) / 2f, tileH = 31;
            tile("DURAÇÃO", duration(preview.frames.size()), x, y, tileW, tileH);
            tile("MUNDO", dimension(preview.dimension), x + tileW + 6, y, tileW, tileH);
            tile("INVENTÁRIOS", menus(containerOpens), x, y + tileH + 6, tileW, tileH);
            tile("INÍCIO", String.format(Locale.ROOT, "%.0f, %.0f, %.0f", preview.startX, preview.startY, preview.startZ),
                    x + tileW + 6, y + tileH + 6, tileW, tileH);
            y += tileH * 2 + 6 + 12;
        }

        int playH = compact ? 20 : 24, rowH = compact ? 18 : 21, gap = 6;
        float actionsY = bodyBottom - playH - gap - rowH;
        float space = actionsY - y - (compact ? 6 : 12);
        if (activity != null && space >= (compact ? 16 : 30)) waveform(x, y, w, Math.min(space, compact ? 28 : 70), !compact);
        y = Math.max(y, actionsY);
        boolean canPlay = preview != null;
        boolean playHot = hit("play", x, Math.round(y), w, playH, mx, my) && canPlay;
        float playAmount = animate("play", playHot, delta);
        int playFill = canPlay ? ClickGuiRenderer.mix(GREEN, 0xFF5CE6B4, playAmount) : 0xFF1D2128;
        int playInk = canPlay ? GREEN_INK : MUTED;
        ClickGuiRenderer.rounded(x, y, w, playH, 7, playFill);
        String playText = "Reproduzir";
        float contentW = 9 + 6 + ui.bold.width(playText), startX = x + (w - contentW) / 2;
        ClickGuiRenderer.playIcon(startX + 4, y + playH / 2f, 8, playInk);
        ui.bold.draw(playText, startX + 15, y + playH / 2f - ui.bold.height() / 2, playInk);
        if (!canPlay) hits.remove("play");
        y += playH + 6;

        float loopW = Math.round((w - gap * 2) * 0.3f), deleteW = Math.round((w - gap * 2) * 0.32f);
        float loadW = w - gap * 2 - loopW - deleteW;
        drawLoop(x, y, loopW, rowH, mx, my, delta);
        secondary("load", "Usar no " + controller.playKeyName(), x + loopW + gap, y, loadW, rowH, mx, my, delta, preview != null);
        drawDelete(x + loopW + gap + loadW + gap, y, deleteW, rowH, mx, my, delta);
    }

    private void waveform(float x, float y, float w, float h, boolean labels) {
        float top = y;
        if (labels) {
            ui.small.draw("ATIVIDADE", x, y, MUTED);
            float legendX = legend("inventário", AMBER, x + w, y);
            legend("mundo", WAVE_WORLD, legendX - 8, y);
            top += ui.small.height() + 5;
        }
        float bottom = y + h, middle = (top + bottom) / 2, half = (bottom - top) / 2;
        ClickGuiRenderer.rounded(x, top, w, bottom - top, 6, SURFACE);
        int bars = Math.max(8, (int) ((w - 12) / 3));
        float step = (w - 12) / bars;
        for (int bar = 0; bar < bars; bar++) {
            int from = bar * activity.length / bars, to = Math.max(from + 1, (bar + 1) * activity.length / bars);
            float value = 0;
            boolean menu = false;
            for (int i = from; i < to && i < activity.length; i++) { value = Math.max(value, activity[i]); menu |= inMenu[i]; }
            float size = Math.max(0.75f, value * (half - 4));
            ClickGuiRenderer.rounded(x + 6 + bar * step, middle - size, Math.max(1, step - 1), size * 2, 0.75f,
                    menu ? AMBER : WAVE_WORLD);
        }
    }

    /** Colour key drawn right-aligned at right; returns where the next one should end. */
    private float legend(String label, int color, float right, float y) {
        float textX = right - ui.small.width(label);
        ui.small.draw(label, textX, y, MUTED);
        ClickGuiRenderer.rounded(textX - 7, y + ui.small.height() / 2 - 2, 4, 4, 1, color);
        return textX - 7;
    }

    private void tile(String label, String value, float x, float y, float w, float h) {
        ClickGuiRenderer.rounded(x, y, w, h, 7, SURFACE);
        ui.small.draw(label, x + 9, y + 5, MUTED);
        ui.regular.draw(ui.regular.trim(value, w - 18), x + 9, y + 15, TEXT);
    }

    private void drawLoop(float x, float y, float w, int h, int mx, int my, float delta) {
        boolean on = controller.isLoopEnabled();
        boolean hot = hit("loop", Math.round(x), Math.round(y), Math.round(w), h, mx, my);
        float amount = animate("loop", hot, delta), knob = animate("loopKnob", on, delta);
        ClickGuiRenderer.rounded(x, y, w, h, 6, ClickGuiRenderer.mix(SURFACE, SURFACE_HOVER, amount));
        ui.regular.draw("Loop", x + 8, y + h / 2f - ui.regular.height() / 2, on ? TEXT : TEXT_DIM);
        float sw = 18, sh = 10, sx = x + w - sw - 7, sy = y + (h - sh) / 2;
        ClickGuiRenderer.rounded(sx, sy, sw, sh, sh / 2, ClickGuiRenderer.mix(0xFF343947, GREEN, knob));
        ClickGuiRenderer.circle(sx + sh / 2 + (sw - sh) * knob, sy + sh / 2, sh / 2 - 1.5f, 0xFFF5F7FA);
    }

    private void secondary(String id, String label, float x, float y, float w, int h, int mx, int my, float delta, boolean enabled) {
        boolean hot = enabled && hit(id, Math.round(x), Math.round(y), Math.round(w), h, mx, my);
        if (!enabled) hits.remove(id);
        float amount = animate(id, hot, delta);
        ClickGuiRenderer.rounded(x, y, w, h, 6, ClickGuiRenderer.mix(SURFACE, SURFACE_HOVER, amount));
        ClickGuiRenderer.outline(x, y, w, h, 6, ClickGuiRenderer.mix(EDGE, 0xFF3A404E, amount));
        ui.regular.centered(ui.regular.trim(label, w - 8), x + w / 2, y + h / 2f - ui.regular.height() / 2,
                enabled ? TEXT : MUTED);
    }

    private void drawDelete(float x, float y, float w, int h, int mx, int my, float delta) {
        boolean enabled = selected != null, confirming = enabled && selected.equals(confirmDelete);
        boolean hot = enabled && hit("delete", Math.round(x), Math.round(y), Math.round(w), h, mx, my);
        float amount = animate("delete", hot, delta), confirm = animate("deleteConfirm", confirming, delta);
        int fill = ClickGuiRenderer.mix(ClickGuiRenderer.mix(SURFACE, 0xFF2A1A20, amount), 0xFFE5484D, confirm);
        ClickGuiRenderer.rounded(x, y, w, h, 6, fill);
        if (confirm < 1) ClickGuiRenderer.outline(x, y, w, h, 6, ClickGuiRenderer.alpha(ClickGuiRenderer.mix(EDGE, 0xFF5A2A33, amount), 1 - confirm));
        String label = confirming ? "Confirmar" : "Apagar";
        int ink = confirming ? 0xFFFFFFFF : enabled ? 0xFFFF7A86 : MUTED;
        float contentW = 8 + 5 + ui.regular.width(label), startX = x + (w - contentW) / 2;
        if (contentW > w - 6) startX = x + w / 2 - ui.regular.width(label) / 2 - 6.5f;
        if (contentW <= w - 6) ClickGuiRenderer.trashIcon(startX + 4, y + h / 2f, ink);
        ui.regular.draw(label, contentW <= w - 6 ? startX + 13 : x + (w - ui.regular.width(label)) / 2,
                y + h / 2f - ui.regular.height() / 2, ink);
        if (confirming) {
            float left = Math.max(0, (confirmUntil - System.currentTimeMillis()) / (float) CONFIRM_MS);
            ClickGuiRenderer.rect(x + 6, y + h - 2.5f, (w - 12) * left, 1, 0x99FFFFFF);
        }
    }

    private void drawFooter(int mx, int my, float delta) {
        int top = py + ph - footerH;
        ClickGuiRenderer.rect(px + 1, top, pw - 2, 1, PANEL_EDGE);
        int h = compact ? 18 : 22, y = top + (footerH - h) / 2, bw = compact ? 70 : 84;
        input(recordName, "Nome da nova gravação (opcional)", px + pad, y, pw - pad * 2 - bw - 8, h, false);
        int bx = px + pw - pad - bw;
        boolean hot = hit("record", bx, y, bw, h, mx, my);
        float amount = animate("record", hot, delta);
        ClickGuiRenderer.rounded(bx, y, bw, h, 7, ClickGuiRenderer.mix(RED, 0xFFFF6B79, amount));
        float contentW = 7 + 6 + ui.bold.width("Gravar"), startX = bx + (bw - contentW) / 2;
        ClickGuiRenderer.circle(startX + 3.5f, y + h / 2f, 3.5f, 0xFFFFFFFF);
        ui.bold.draw("Gravar", startX + 13, y + h / 2f - ui.bold.height() / 2, 0xFFFFFFFF);
    }

    private void drawToast() {
        long now = System.currentTimeMillis();
        if (toast == null || now > toastUntil) return;
        float fade = Math.min(1, (toastUntil - now) / 250f) * Math.min(1, (now - (toastUntil - (toastError ? 6000 : 3500))) / 150f);
        // Bottom of the list column, where it covers the least.
        float w = Math.min(leftW, ui.regular.width(toast) + 26), h = ui.regular.height() + 9;
        float x = leftX + (leftW - w) / 2, y = bodyBottom - h;
        ClickGuiRenderer.rounded(x, y, w, h, h / 2, ClickGuiRenderer.alpha(0xFF262B37, fade));
        ClickGuiRenderer.outline(x, y, w, h, h / 2, ClickGuiRenderer.alpha(toastError ? 0xFF6B2B35 : 0xFF353B4A, fade));
        ClickGuiRenderer.circle(x + 9, y + h / 2, 2.5f, ClickGuiRenderer.alpha(toastError ? RED : GREEN, fade));
        ui.regular.draw(ui.regular.trim(toast, w - 24), x + 16, y + h / 2 - ui.regular.height() / 2,
                ClickGuiRenderer.alpha(TEXT, fade));
    }

    private void input(GuiTextField field, String placeholder, int x, int y, int w, int h, boolean icon) {
        field.xPosition = x; field.yPosition = y; field.width = w; field.height = h;
        ClickGuiRenderer.rounded(x, y, w, h, 6, 0xFF15171D);
        ClickGuiRenderer.outline(x, y, w, h, 6, field.isFocused() ? ClickGuiRenderer.alpha(RED, 0.7f) : EDGE);
        int textX = x + (icon ? 19 : 8);
        if (icon) ClickGuiRenderer.searchIcon(x + 10, y + h / 2f, field.isFocused() ? TEXT_DIM : MUTED);
        String value = field.getText();
        float ty = y + h / 2f - ui.regular.height() / 2;
        if (value.isEmpty() && !field.isFocused()) {
            ui.regular.draw(ui.regular.trim(placeholder, w - (textX - x) - 6), textX, ty, MUTED);
            return;
        }
        float space = w - (textX - x) - 8;
        int start = textStart(field, space), end = start;
        while (end < value.length() && ui.regular.width(value.substring(start, end + 1)) <= space) end++;
        int a = Math.max(start, Math.min(end, Math.min(field.getCursorPosition(), field.getSelectionEnd())));
        int b = Math.max(start, Math.min(end, Math.max(field.getCursorPosition(), field.getSelectionEnd())));
        if (field.isFocused() && b > a) {
            ClickGuiRenderer.rect(textX + ui.regular.width(value.substring(start, a)), ty,
                    ui.regular.width(value.substring(a, b)), ui.regular.height(), 0x66FF4D5E);
        }
        ui.regular.draw(value.substring(start, end), textX, ty, TEXT);
        if (field.isFocused() && System.currentTimeMillis() / 500 % 2 == 0) {
            int cursor = Math.max(start, Math.min(end, field.getCursorPosition()));
            ClickGuiRenderer.rect(textX + ui.regular.width(value.substring(start, cursor)), ty + 1, 1, ui.regular.height() - 2, TEXT);
        }
    }

    private int textStart(GuiTextField field, float space) {
        int start = 0, cursor = field.getCursorPosition();
        while (start < cursor && ui.regular.width(field.getText().substring(start, cursor)) > space) start++;
        return start;
    }

    private void focusInput(GuiTextField field, int mx, int my, int textOffset) {
        boolean inside = inside(mx, my, field.xPosition, field.yPosition, field.width, field.height);
        field.setFocused(inside);
        if (!inside) return;
        float space = field.width - textOffset - 8;
        int start = textStart(field, space), cursor = start;
        String value = field.getText();
        float target = Math.max(0, mx - field.xPosition - textOffset);
        while (cursor < value.length() && ui.regular.width(value.substring(start, cursor + 1)) < target) cursor++;
        field.setCursorPosition(cursor);
    }

    private boolean hit(String id, int x, int y, int w, int h, int mx, int my) {
        hits.put(id, new int[] {x, y, w, h});
        return inside(mx, my, x, y, w, h);
    }

    private boolean clicked(String id, int mx, int my) {
        int[] box = hits.get(id);
        return box != null && inside(mx, my, box[0], box[1], box[2], box[3]);
    }

    private float animate(String id, boolean target, float delta) {
        Float current = hover.get(id);
        float value = current == null ? (target ? 1 : 0) : current;
        value += ((target ? 1 : 0) - value) * delta;
        hover.put(id, value);
        return value;
    }

    private void scissor(int x, int y, int w, int h) {
        int factor = new ScaledResolution(mc).getScaleFactor();
        GL11.glEnable(GL11.GL_SCISSOR_TEST);
        GL11.glScissor(x * factor, mc.displayHeight - (y + h) * factor, Math.max(0, w * factor), Math.max(0, h * factor));
    }

    private static boolean inside(int mx, int my, int x, int y, int w, int h) { return mx >= x && mx < x + w && my >= y && my < y + h; }

    private static String dimension(int id) { return id == 0 ? "Overworld" : id == -1 ? "Nether" : id == 1 ? "End" : "Dimensão " + id; }

    private static String duration(int ticks) {
        double seconds = ticks / 20.0;
        if (seconds < 60) return String.format(Locale.ROOT, "%.1f s", seconds).replace('.', ',');
        int whole = (int) Math.round(seconds);
        return String.format(Locale.ROOT, "%d min %02d s", whole / 60, whole % 60);
    }

    private static String menus(int opens) {
        return opens == 0 ? "Nenhum" : opens == 1 ? "1 aberto" : opens + " abertos";
    }

    private static String bytes(long size) {
        if (size < 1024 * 1024) return Math.max(1, Math.round(size / 1024.0)) + " KB";
        return String.format(Locale.ROOT, "%.1f MB", size / (1024.0 * 1024)).replace('.', ',');
    }

    // ---------------------------------------------------------------- input

    @Override protected void mouseClicked(int mx, int my, int button) throws IOException {
        if (button != 0) return;
        focusInput(search, mx, my, 19);
        focusInput(recordName, mx, my, 8);
        if (clicked("close", mx, my)) { closeMenu(); return; }
        if (clicked("refresh", mx, my)) { refresh(); showToast("Lista atualizada.", false); return; }
        if (clicked("play", mx, my)) { play(); return; }
        if (clicked("load", mx, my)) { loadSelected(); return; }
        if (clicked("loop", mx, my)) { controller.toggleLoop(); return; }
        if (clicked("record", mx, my)) { record(); return; }
        if (clicked("delete", mx, my)) { delete(); return; }
        confirmDelete = null;
        if (inside(mx, my, px, py, pw, headerH)) { dragging = true; dragX = mx - px; dragY = my - py; return; }
        if (maxScroll() > 0 && inside(mx, my, leftX + leftW - 6, listTop, 8, listBottom - listTop)) { draggingScroll = true; return; }
        if (inside(mx, my, leftX, listTop, leftW, listBottom - listTop)) {
            int index = (my - listTop + scroll) / rowH;
            if (index < filtered.size()) {
                String name = filtered.get(index);
                long now = System.currentTimeMillis();
                boolean twice = name.equals(lastClickName) && now - lastClickTime < 350;
                if (!name.equals(selected)) select(name);
                lastClickName = name;
                lastClickTime = now;
                if (twice) loadSelected();
            }
        }
    }

    @Override protected void mouseReleased(int mx, int my, int state) { dragging = draggingScroll = false; }

    @Override public void handleMouseInput() throws IOException {
        super.handleMouseInput();
        int wheel = Mouse.getEventDWheel();
        int mx = Mouse.getEventX() * width / mc.displayWidth, my = height - Mouse.getEventY() * height / mc.displayHeight - 1;
        if (wheel != 0 && inside(mx, my, leftX, listTop, leftW, listBottom - listTop)) {
            scroll += wheel > 0 ? -rowH : rowH;
            clampScroll();
        }
    }

    @Override protected void keyTyped(char typedChar, int keyCode) throws IOException {
        if (keyCode == Keyboard.KEY_ESCAPE) {
            if (confirmDelete != null) confirmDelete = null; else closeMenu();
            return;
        }
        if (keyCode == Keyboard.KEY_TAB) {
            boolean searching = search.isFocused();
            search.setFocused(!searching);
            recordName.setFocused(searching);
            return;
        }
        if (keyCode == Keyboard.KEY_RETURN || keyCode == Keyboard.KEY_NUMPADENTER) {
            if (recordName.isFocused()) record(); else play();
            return;
        }
        if (!recordName.isFocused() && (keyCode == Keyboard.KEY_UP || keyCode == Keyboard.KEY_DOWN)) {
            moveSelection(keyCode == Keyboard.KEY_UP ? -1 : 1);
            return;
        }
        if (search.isFocused()) {
            if (search.textboxKeyTyped(typedChar, keyCode)) { scroll = 0; filter(); }
        } else if (recordName.isFocused()) recordName.textboxKeyTyped(typedChar, keyCode);
        else if (keyCode == Keyboard.KEY_DELETE) delete();
    }

    @Override public void onGuiClosed() {
        dragging = draggingScroll = false;
        Keyboard.enableRepeatEvents(false);
        if (ui != null) { ui.close(); ui = null; }
    }

    @Override public boolean doesGuiPauseGame() { return false; }
}
