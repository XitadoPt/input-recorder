package pt.inputrecorder;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiChat;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MouseHelper;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.MouseEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.InputEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.GL11;

public final class RecorderController {
    static final String[] ACTIONS = {"forward", "back", "left", "right", "jump", "sneak",
            "sprint", "attack", "use", "pick", "drop"};
    private enum Mode { IDLE, RECORDING, PLAYING }
    private final Minecraft mc = Minecraft.getMinecraft();
    private final Logger logger = LogManager.getLogger("InputRecorder");
    private final KeyBinding recordKey = new KeyBinding("key.inputrecorder.record", Keyboard.KEY_F6, "key.categories.inputrecorder");
    private final KeyBinding playKey = new KeyBinding("key.inputrecorder.play", Keyboard.KEY_F7, "key.categories.inputrecorder");
    private final KeyBinding stopKey = new KeyBinding("key.inputrecorder.stop", Keyboard.KEY_F8, "key.categories.inputrecorder");
    private final KeyBinding loopKey = new KeyBinding("key.inputrecorder.loop", Keyboard.KEY_F9, "key.categories.inputrecorder");
    private final KeyBinding menuKey = new KeyBinding("key.inputrecorder.menu", Keyboard.KEY_F10, "key.categories.inputrecorder");
    private final KeyBinding[] bindings = {mc.gameSettings.keyBindForward, mc.gameSettings.keyBindBack,
            mc.gameSettings.keyBindLeft, mc.gameSettings.keyBindRight, mc.gameSettings.keyBindJump,
            mc.gameSettings.keyBindSneak, mc.gameSettings.keyBindSprint, mc.gameSettings.keyBindAttack,
            mc.gameSettings.keyBindUseItem, mc.gameSettings.keyBindPickBlock, mc.gameSettings.keyBindDrop};
    private final KeyBinding[] blocked = {mc.gameSettings.keyBindInventory, mc.gameSettings.keyBindChat,
            mc.gameSettings.keyBindCommand, mc.gameSettings.keyBindSmoothCamera};
    private final Field pressTime = ReflectionHelper.findField(KeyBinding.class, "pressTime", "field_151474_i");
    private final RecordingStore store;
    private final KeyboardReplay keyboard = new KeyboardReplay();
    private final MouseReplay mouse = new MouseReplay();
    private final ContainerInput containers = new ContainerInput(mouse);
    private KeyboardReplay.Snapshot capturedKeyboard;
    private int[] capturedBindings;
    private Recording.ContainerState capturedContainer;
    private final int[] pendingPresses = new int[ACTIONS.length];
    private Mode mode = Mode.IDLE;
    private Recording latest, recording;
    private Recording.Frame captured, playingFrame;
    // Recording: the container open when the tick started and the one of the last saved frame.
    private GuiContainer capturedGui, lastFrameGui;
    private int lastMouseButtons;
    // Playback: the container the last frame was played in; waiting while the recorded one opens.
    private GuiContainer playedGui;
    private boolean mouseReplay, waiting;
    private int waitedTicks;
    private PlaybackCursor playback;
    private boolean loopEnabled;
    private MouseHelper previousMouse, playbackMouse;
    private boolean previousSmoothCamera;
    private boolean previousPauseOnLostFocus;
    private long lastValidSessionTime;
    private int previousView;
    private Runnable pending;
    private ClickGuiRenderer hud;

    public RecorderController() {
        ClientRegistry.registerKeyBinding(recordKey);
        ClientRegistry.registerKeyBinding(playKey);
        ClientRegistry.registerKeyBinding(stopKey);
        ClientRegistry.registerKeyBinding(loopKey);
        ClientRegistry.registerKeyBinding(menuKey);
        Path directory = mc.mcDataDir.toPath().resolve("config/inputrecorder/recordings");
        store = new RecordingStore(directory, ACTIONS);
        loadMostRecent();
    }

    private void loadMostRecent() {
        latest = null;
        try {
            for (String name : store.list()) {
                try { latest = store.load(name); break; }
                catch (IOException exception) { logger.warn("Skipping invalid recording {}", name, exception); }
            }
        } catch (IOException exception) { logger.warn("Cannot list recordings", exception); }
    }

    public void message(String text) {
        if (mc.thePlayer != null) mc.thePlayer.addChatMessage(new ChatComponentText("§b[Recorder]§r " + text));
        else logger.info(text);
    }

    public void requestRecord(final String name) { pending = () -> startRecording(name); }
    public void requestPlay(final String name) { pending = () -> startPlayback(name); }
    public void requestMenu() { pending = () -> openMenu(); }

    private void openMenu() {
        if (mc.theWorld == null || mc.thePlayer == null || mc.thePlayer.isDead) {
            message("Entre no mundo para abrir o menu de gravacoes.");
            return;
        }
        stop("Menu de gravacoes aberto.");
        mc.displayGuiScreen(new RecorderScreen(this));
    }

    public boolean isLoopEnabled() { return loopEnabled; }
    String recordKeyName() { return keyName(recordKey); }
    String playKeyName() { return keyName(playKey); }
    String stopKeyName() { return keyName(stopKey); }
    String loopKeyName() { return keyName(loopKey); }
    String menuKeyName() { return keyName(menuKey); }

    private static String keyName(KeyBinding binding) {
        return GameSettings.getKeyDisplayString(binding.getKeyCode());
    }

    String controlsHelp() {
        return recordKeyName() + " gravar/salvar | " + playKeyName() + " reproduzir | "
                + stopKeyName() + " parar | " + loopKeyName() + " loop | " + menuKeyName() + " menu.";
    }

    Recording getLoadedRecording() { return latest; }
    Recording inspect(String name) throws IOException { return store.load(name); }
    RecordingStore.Info fileInfo(String name) throws IOException { return store.info(name); }

    /** Deletes the file; if it was the one on the play key, the most recent remaining recording takes its place. */
    void delete(String name) throws IOException {
        if (mode != Mode.IDLE && recording != null && name.equals(recording.name)) stop("Interrompido.");
        store.delete(name);
        if (latest != null && name.equals(latest.name)) loadMostRecent();
    }

    void validateNewName(String name) throws IOException {
        if (name != null && store.exists(name)) throw new IOException("Esse nome ja existe. Escolha outro.");
    }

    public void setLoop(boolean enabled) {
        loopEnabled = enabled;
        message("Loop " + (enabled ? "ativado. " + playKeyName() + " reproduz ate voce parar." : "desativado. A reproducao termina no fim do ciclo atual."));
    }

    public void toggleLoop() { setLoop(!loopEnabled); }
    public void loopStatus() { message("Loop: " + (loopEnabled ? "ativado" : "desativado") + ". " + loopKeyName() + " para alternar."); }
    public List<String> list() throws IOException { return store.list(); }
    public void load(String name) throws IOException { latest = store.load(name); message("Carregada: " + name); }

    private boolean inWorld() {
        return mc.theWorld != null && mc.thePlayer != null && !mc.thePlayer.isDead && !mc.isGamePaused();
    }

    private boolean worldReady() {
        return inWorld() && mc.currentScreen == null;
    }

    private boolean ready() {
        return worldReady() && mc.inGameHasFocus && Display.isActive();
    }

    /** Chests, dispensers, furnaces, the inventory and other slot screens; null for any other screen. */
    private GuiContainer openContainer() {
        return mc.currentScreen instanceof GuiContainer ? (GuiContainer) mc.currentScreen : null;
    }

    private void allowBackgroundSession() {
        previousPauseOnLostFocus = mc.gameSettings.pauseOnLostFocus;
        mc.gameSettings.pauseOnLostFocus = false;
    }

    private boolean sessionValid() {
        if (mc.theWorld == null || mc.thePlayer == null) {
            return mode != Mode.IDLE && System.currentTimeMillis() - lastValidSessionTime < 30000L;
        }
        if (mc.thePlayer.isDead || mc.isGamePaused() || !isSupportedSessionScreen()) return false;
        lastValidSessionTime = System.currentTimeMillis();
        return true;
    }

    private boolean isSupportedSessionScreen() {
        return mc.currentScreen == null || openContainer() != null || mc.currentScreen instanceof GuiChat;
    }

    private void startRecording(String requestedName) {
        if (!ready()) { message("Entre no mundo e feche os menus para gravar."); return; }
        if (mode != Mode.IDLE) stop("Interrompido.");
        String name = requestedName;
        if (name == null) {
            String base = "recording-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
            name = base;
            int suffix = 2;
            while (store.exists(name)) name = base + "-" + suffix++;
        }

        try {
            if (store.exists(name)) { message("Esse nome ja existe. Escolha outro."); return; }
        } catch (IllegalArgumentException exception) { message(exception.getMessage()); return; }
        try {
            keyboard.capture(this::isRecorderKey);
            lastMouseButtons = mouse.capture().buttons;
        } catch (IllegalStateException exception) {
            logger.error("Cannot capture keyboard and mouse", exception);
            message(exception.getMessage());
            return;
        }
        recording = new Recording();
        recording.name = name;
        recording.actions = ACTIONS.clone();
        recording.dimension = mc.thePlayer.dimension;
        recording.startX = mc.thePlayer.posX;
        recording.startY = mc.thePlayer.posY;
        recording.startZ = mc.thePlayer.posZ;
        lastFrameGui = null;
        allowBackgroundSession();
        lastValidSessionTime = System.currentTimeMillis();
        mode = Mode.RECORDING;
        message("Gravando " + name + ". " + recordKeyName() + " ou " + stopKeyName() + " para salvar e parar.");
    }

    private void startPlayback(String name) {
        if (!ready()) { message("Entre no mundo e feche os menus para reproduzir."); return; }
        if (mode != Mode.IDLE) stop("Interrompido.");

        if (name != null) {
            try { latest = store.load(name); }
            catch (IOException | IllegalArgumentException exception) { message(exception.getMessage()); return; }
        }
        if (latest == null) { message("Nenhuma gravacao. Use " + recordKeyName() + " primeiro."); return; }

        if (latest.dimension != mc.thePlayer.dimension) {
            message("Entre na mesma dimensao da gravacao para reproduzir."); return;
        }
        boolean containerInput = latest.hasContainers();
        try {
            if (containerInput) mouse.start();
            if (latest.hasKeyboard()) keyboard.start(this::isRecorderKey);
        } catch (IllegalStateException exception) {
            mouse.stop();
            logger.error("Cannot replay keyboard and mouse", exception);
            message(exception.getMessage());
            return;
        }
        if (latest.hasKeyboard()) KeyBinding.unPressAllKeys();
        recording = latest;
        playback = new PlaybackCursor(recording.frames.size());
        playingFrame = null;
        playedGui = null;
        mouseReplay = containerInput;
        waiting = false;
        waitedTicks = 0;
        previousMouse = mc.mouseHelper;
        playbackMouse = new PlaybackMouseHelper(previousMouse);
        mc.mouseHelper = playbackMouse;
        previousSmoothCamera = mc.gameSettings.smoothCamera;
        previousView = mc.gameSettings.thirdPersonView;
        mc.gameSettings.smoothCamera = false;
        releaseBindings();
        allowBackgroundSession();
        lastValidSessionTime = System.currentTimeMillis();
        mode = Mode.PLAYING;
        message("Reproduzindo " + recording.name + (loopEnabled ? " em loop" : "") + ". "
                + stopKeyName() + " ou Esc para parar; " + loopKeyName() + " alterna loop.");
        if (mc.thePlayer.getDistanceSq(recording.startX, recording.startY, recording.startZ) > 1.0) {
            message("Para repetir o percurso, comece em " + String.format(Locale.ROOT,
                    "X %.2f, Y %.2f, Z %.2f.", recording.startX, recording.startY, recording.startZ));
        }
    }

    public void stop(String reason) {
        pending = null;
        Mode previousMode = mode;
        mode = Mode.IDLE;
        if (previousMode != Mode.IDLE) mc.gameSettings.pauseOnLostFocus = previousPauseOnLostFocus;

        if (previousMode == Mode.PLAYING) {
            try { keyboard.stop(); }
            catch (IllegalStateException exception) { logger.error("Cannot restore keyboard", exception); }
            try { mouse.stop(); }
            catch (IllegalStateException exception) { logger.error("Cannot restore mouse", exception); }
            if (recording.hasKeyboard()) KeyBinding.unPressAllKeys();
            releaseBindings();
            if (mc.mouseHelper == playbackMouse) mc.mouseHelper = previousMouse;
            mc.gameSettings.smoothCamera = previousSmoothCamera;
            setView(previousView);
            playbackMouse = previousMouse = null;
        }

        if (previousMode == Mode.RECORDING && !recording.frames.isEmpty()) {
            latest = recording;
            try {
                store.save(recording);
                message("Salva: " + recording.name + " (" + seconds(recording.frames.size()) + " s). " + reason);
            } catch (IOException | IllegalArgumentException exception) {
                logger.error("Could not save recording", exception);
                message("A gravacao ficou na memoria, mas falhou ao salvar: " + exception.getMessage());
            }
        } else if (previousMode != Mode.IDLE) message(reason);
        recording = null;
        playback = null;
        playingFrame = captured = null;
        capturedKeyboard = null;
        capturedBindings = null;
        capturedContainer = null;
        capturedGui = lastFrameGui = playedGui = null;
        mouseReplay = waiting = false;
        waitedTicks = 0;
        lastValidSessionTime = 0;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onClientTickStart(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.START) {
            Arrays.fill(pendingPresses, 0);
            captured = null;
            capturedKeyboard = null;
            capturedBindings = null;
            capturedContainer = null;
            capturedGui = null;
            if (mode != Mode.IDLE && !sessionValid()) { stop("Parado: menu ou mundo mudou."); return; }
            if (mode != Mode.IDLE) mc.gameSettings.pauseOnLostFocus = false;

            if (mode == Mode.RECORDING) captureTick();

            if (mode == Mode.PLAYING) {
                final boolean escapeStopsPlayback = !(mc.currentScreen instanceof GuiContainer)
                        && !(mc.currentScreen instanceof GuiChat);
                if (recording.hasKeyboard() && keyboard.hasControlPress(key ->
                        key == stopKey.getKeyCode() || (escapeStopsPlayback && key == Keyboard.KEY_ESCAPE))) {
                    stop("Parado.");
                    return;
                }
                if (!playback.prepare(loopEnabled)) { stop("Reproducao concluida."); return; }
                GuiContainer gui = openContainer();
                MenuSync.Step step = MenuSync.decide(recording.frames, playback.frameIndex(),
                        gui == null ? null : ContainerInput.screenName(gui), gui == playedGui, waitedTicks);
                if (step.stop != null) { stop("Parado: " + step.stop); return; }
                waiting = step.wait;
                if (waiting) {
                    waitedTicks++;
                    holdInputs();
                    return;
                }
                waitedTicks = 0;
                if (step.index != playback.frameIndex()) playback.seek(step.index);
                playedGui = gui;
                playingFrame = recording.frames.get(playback.frameIndex());
                try {
                    if (recording.hasKeyboard()) keyboard.play(playingFrame,
                            openContainer() != null || mc.currentScreen instanceof GuiChat);
                    if (mouseReplay && playingFrame.container != null) containers.play(gui, playingFrame.container);
                    else if (mouseReplay) mouse.idle();
                } catch (IllegalStateException exception) {
                    logger.error("Input playback failed", exception);
                    stop("Falha ao reproduzir o teclado ou o mouse: " + exception.getMessage());
                    return;
                }
                applyPlaybackInputs();
                if (!recording.hasKeyboard() || bindings[10].getKeyCode() < 0) {
                    for (int i = 0; i < playingFrame.presses[10]; i++) {
                        if (!mc.thePlayer.isSpectator()) mc.thePlayer.dropOneItem(playingFrame.dropStack);
                    }
                }
                setLook(playingFrame.yaw, playingFrame.pitch);
            }
            return;
        }
    }

    /** Reads this tick's keyboard and, inside a container, mouse input before the game consumes it. */
    private void captureTick() {
        GuiContainer gui = openContainer();
        // Inside a container Esc closes the screen, so it is part of the recording.
        final boolean inContainer = gui != null;
        final boolean inChat = mc.currentScreen instanceof GuiChat;
        try {
            capturedKeyboard = keyboard.capture(key -> isRecorderKey(key)
                    && !((inContainer || inChat) && key == Keyboard.KEY_ESCAPE));
            capturedBindings = activeBindings();
            MouseReplay.Snapshot pointer = mouse.capture();
            if (gui != null) capturedContainer = containers.capture(gui, pointer, lastMouseButtons, gui != lastFrameGui);
            capturedGui = gui;
            lastMouseButtons = pointer.buttons;
        } catch (IllegalStateException exception) {
            logger.error("Input capture failed", exception);
            stop("Falha ao gravar o teclado ou o mouse: " + exception.getMessage());
        }
    }

    /** Keys whose binding is active, sorted; inside containers the game keeps them all released. */
    private int[] activeBindings() {
        boolean[] active = new boolean[Recording.KEY_COUNT];
        for (KeyBinding binding : mc.gameSettings.keyBindings) {
            int key = binding.getKeyCode();
            if (key > 0 && key < Recording.KEY_COUNT && binding.isKeyDown() && !isRecorderKey(key)) active[key] = true;
        }
        int[] keys = new int[Recording.KEY_COUNT];
        int count = 0;
        for (int key = 1; key < active.length; key++) if (active[key]) keys[count++] = key;
        return Arrays.copyOf(keys, count);
    }

    /** While waiting for a screen to open nothing stays pressed, so the player does not keep walking. */
    private void holdInputs() {
        try { if (recording.hasKeyboard()) keyboard.release(); }
        catch (IllegalStateException exception) { logger.error("Cannot release keyboard", exception); }
        releaseBindings();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (mode != Mode.IDLE && !sessionValid()) stop("Parado: menu ou mundo mudou.");

        if (mode == Mode.RECORDING && captured != null) {
            recording.frames.add(captured);
            lastFrameGui = capturedGui;
            if (recording.frames.size() >= Recording.MAX_FRAMES) stop("Limite de 30 minutos atingido.");
        } else if (mode == Mode.PLAYING && !waiting) playback.advance();

        boolean stopPressed = consume(stopKey), recordPressed = consume(recordKey), playPressed = consume(playKey);
        boolean loopPressed = consume(loopKey);
        boolean menuPressed = consume(menuKey);

        if (loopPressed && !stopPressed) toggleLoop();
        if (stopPressed) stop("Parado.");
        else if (menuPressed) openMenu();
        else if (recordPressed) {
            if (mode == Mode.RECORDING) stop("Gravacao concluida."); else startRecording(null);
        } else if (playPressed) startPlayback(null);
        if (pending != null) {
            Runnable action = pending;
            pending = null;
            action.run();
        }
    }

    private boolean consume(KeyBinding binding) {
        boolean result = false;
        while (binding.isPressed()) result = true;
        return result;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.START || event.player != mc.thePlayer) return;

        if (mode == Mode.RECORDING && sessionValid() && capturedKeyboard != null) {
            boolean[] held = new boolean[bindings.length];
            for (int i = 0; i < held.length; i++) held[i] = bindings[i].isKeyDown();
            captured = new Recording.Frame(mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch,
                    mc.thePlayer.inventory.currentItem, held, pendingPresses);
            captured.view = mc.gameSettings.thirdPersonView;
            captured.dropStack = GuiScreen.isCtrlKeyDown();
            captured.keysHeld = capturedKeyboard.held;
            captured.keyEvents = capturedKeyboard.events;
            captured.bindingsHeld = capturedBindings;
            captured.container = capturedContainer;
        } else if (mode == Mode.PLAYING && playingFrame != null) {
            mc.thePlayer.inventory.currentItem = playingFrame.slot;
            if (recording.hasKeyboard()) setView(playingFrame.view);
            setLook(playingFrame.yaw, playingFrame.pitch);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onKeyboard(InputEvent.KeyInputEvent event) {
        int key = Keyboard.getEventKey() == 0 ? Keyboard.getEventCharacter() + 256 : Keyboard.getEventKey();
        if (mode == Mode.RECORDING && Keyboard.getEventKeyState()) capturePress(key);
        else if (mode == Mode.PLAYING && playingFrame != null && !recording.hasKeyboard()) applyPlaybackInputs();
    }

    /** Key bindings do not fire inside screens, so forward recorder keys from containers and chat. */
    @SubscribeEvent
    public void onScreenKey(GuiScreenEvent.KeyboardInputEvent.Pre event) {
        if (mode == Mode.IDLE || (!(event.gui instanceof GuiContainer) && !(event.gui instanceof GuiChat))
                || !Keyboard.getEventKeyState() || Keyboard.isRepeatEvent()) return;
        int key = Keyboard.getEventKey() == 0 ? Keyboard.getEventCharacter() + 256 : Keyboard.getEventKey();
        boolean saves = mode == Mode.RECORDING && key == recordKey.getKeyCode();
        if (saves || key == stopKey.getKeyCode() || key == loopKey.getKeyCode()) {
            KeyBinding.onTick(key);
            event.setCanceled(true);
        }
    }

    private boolean isRecorderKey(int key) {
        return key == Keyboard.KEY_ESCAPE || key == recordKey.getKeyCode() || key == playKey.getKeyCode()
                || key == stopKey.getKeyCode() || key == loopKey.getKeyCode() || key == menuKey.getKeyCode();
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onMouse(MouseEvent event) {
        if (mode == Mode.PLAYING) event.setCanceled(true);
        else if (mode == Mode.RECORDING && event.button >= 0 && event.buttonstate) capturePress(event.button - 100);
    }

    private void capturePress(int key) {
        for (int i = 0; i < bindings.length; i++) {
            if (bindings[i].getKeyCode() == key) pendingPresses[i] = Math.min(64, pendingPresses[i] + 1);
        }
    }

    private void applyPlaybackInputs() {
        for (int i = 0; i < bindings.length; i++) {
            // Format 2 keyboard actions are handled by Minecraft's real event loop once.
            if (recording.hasKeyboard() && bindings[i].getKeyCode() >= 0) continue;
            KeyBinding.setKeyBindState(bindings[i].getKeyCode(), playingFrame.held[i]);
            setPresses(bindings[i], i == 10 ? 0 : playingFrame.presses[i]);
        }
        if (!recording.hasKeyboard()) {
            for (KeyBinding binding : blocked) {
                KeyBinding.setKeyBindState(binding.getKeyCode(), false);
                setPresses(binding, 0);
            }
            for (KeyBinding binding : mc.gameSettings.keyBindsHotbar) {
                KeyBinding.setKeyBindState(binding.getKeyCode(), false);
                setPresses(binding, 0);
            }
        }
        mc.thePlayer.inventory.currentItem = playingFrame.slot;
        mc.gameSettings.smoothCamera = false;
        if (!recording.hasKeyboard()) setView(playingFrame.view);
    }

    private void setPresses(KeyBinding binding, int count) {
        try { pressTime.setInt(binding, count); }
        catch (IllegalAccessException exception) { throw new IllegalStateException("Cannot access KeyBinding.pressTime", exception); }
    }

    private void releaseBindings() {
        for (KeyBinding binding : bindings) {
            KeyBinding.setKeyBindState(binding.getKeyCode(), false);
            setPresses(binding, 0);
        }
    }

    private void setLook(float yaw, float pitch) {
        if (mc.thePlayer == null) return;
        mc.thePlayer.rotationYaw = yaw;
        mc.thePlayer.rotationPitch = pitch;
    }

    private void setView(int view) {
        if (mc.gameSettings.thirdPersonView == view) return;
        mc.gameSettings.thirdPersonView = view;
        mc.entityRenderer.loadEntityShader(view == 0 ? mc.getRenderViewEntity() : null);
        mc.renderGlobal.setDisplayListEntitiesDirty();
    }

    @SubscribeEvent
    public void onRenderTick(TickEvent.RenderTickEvent event) {
        if (event.phase == TickEvent.Phase.START && mode != Mode.IDLE) mc.gameSettings.pauseOnLostFocus = false;
        if (event.phase != TickEvent.Phase.START || mode != Mode.PLAYING || playingFrame == null || mc.thePlayer == null) return;
        Recording.Frame next = waiting ? playingFrame : recording.frames.get(playback.previewIndex(loopEnabled));
        float partial = MathHelper.clamp_float(event.renderTickTime, 0, 1);
        float yaw = playingFrame.yaw + MathHelper.wrapAngleTo180_float(next.yaw - playingFrame.yaw) * partial;
        float pitch = playingFrame.pitch + (next.pitch - playingFrame.pitch) * partial;
        setLook(yaw, pitch);

        GuiContainer gui = openContainer();
        if (mouseReplay && playingFrame.container != null && gui != null && gui == playedGui) {
            // Glide the cursor between ticks; a frame that opens another screen starts from scratch.
            Recording.ContainerState to = next.container != null && !next.container.opened
                    ? next.container : playingFrame.container;
            try { containers.moveCursor(gui, playingFrame.container, to, partial); }
            catch (IllegalStateException exception) { logger.error("Cannot move replay cursor", exception); }
        }
    }

    @SubscribeEvent
    public void onHud(RenderGameOverlayEvent.Text event) {
        // Container screens darken the HUD; the status is drawn over them in onDrawScreen instead.
        if (mode == Mode.IDLE || openContainer() != null) return;
        drawStatus();
    }

    @SubscribeEvent
    public void onDrawScreen(GuiScreenEvent.DrawScreenEvent.Post event) {
        if (mode == Mode.IDLE || !(event.gui instanceof GuiContainer)) return;
        boolean lighting = GL11.glIsEnabled(GL11.GL_LIGHTING), blend = GL11.glIsEnabled(GL11.GL_BLEND);
        GlStateManager.disableLighting();
        GlStateManager.disableDepth();
        GlStateManager.pushMatrix();
        GlStateManager.translate(0, 0, 500);
        try {
            drawStatus();
            if (mode == Mode.PLAYING && mouse.cursorActive()) {
                boolean cull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
                GlStateManager.disableCull();
                ClickGuiRenderer.cursor(event.mouseX, event.mouseY);
                if (cull) GlStateManager.enableCull();
            }
        } finally {
            GlStateManager.popMatrix();
            GlStateManager.enableDepth();
            if (lighting) GlStateManager.enableLighting();
            if (blend) GlStateManager.enableBlend(); else GlStateManager.disableBlend();
        }
    }

    /** Status pill in the top-left corner: state, time, loop count, progress and the stop key. */
    private void drawStatus() {
        int scale = new ScaledResolution(mc).getScaleFactor();
        if (hud == null || hud.scale() != scale) {
            if (hud != null) hud.close();
            hud = new ClickGuiRenderer(scale);
        }
        boolean alpha = GL11.glIsEnabled(GL11.GL_ALPHA_TEST), blend = GL11.glIsEnabled(GL11.GL_BLEND);
        boolean cull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        GlStateManager.disableCull();
        try { drawPill(); }
        finally {
            if (cull) GlStateManager.enableCull();
            if (alpha) GlStateManager.enableAlpha(); else GlStateManager.disableAlpha();
            if (blend) GlStateManager.enableBlend(); else GlStateManager.disableBlend();
            GlStateManager.enableTexture2D();
            GlStateManager.color(1, 1, 1, 1);
        }
    }

    private void drawPill() {
        boolean recordingNow = mode == Mode.RECORDING;
        int accent = recordingNow ? 0xFFFF4D5E : waiting ? 0xFFFFB547 : 0xFF34D399;
        String label = recordingNow ? "REC" : waiting ? "AGUARDANDO MENU" : "PLAY";
        String time = recordingNow ? clock(recording.frames.size())
                : clock(playback.frameIndex()) + " / " + clock(recording.frames.size());
        String loop = !recordingNow && loopEnabled ? "LOOP " + playback.cycleNumber() : null;
        String hint = stopKeyName() + (recordingNow ? " salvar" : " parar");
        float x = 6, y = 6, h = 17, cy = y + h / 2f;
        float width = 9 + 8 + hud.bold.width(label) + 7 + hud.regular.width(time) + 9 + hud.small.width(hint) + 9;
        if (loop != null) width += hud.small.width(loop) + 8 + 6;

        ClickGuiRenderer.rounded(x, y, width, h, h / 2, 0xE6111318);
        ClickGuiRenderer.outline(x, y, width, h, h / 2, 0xFF262A35);
        float pulse = recordingNow ? 0.55f + 0.45f * (float) Math.sin(System.currentTimeMillis() / 300.0) : 1;
        float cx = x + 9 + 3;
        if (recordingNow || waiting) ClickGuiRenderer.circle(cx, cy, 3.2f, ClickGuiRenderer.alpha(accent, pulse));
        else ClickGuiRenderer.playIcon(cx, cy, 7, accent);
        float textX = x + 9 + 8 + 2;
        hud.bold.draw(label, textX, cy - hud.bold.height() / 2, accent);
        textX += hud.bold.width(label) + 7;
        hud.regular.draw(time, textX, cy - hud.regular.height() / 2, 0xFFF1F3F7);
        textX += hud.regular.width(time) + 9;
        if (loop != null) {
            float chipW = hud.small.width(loop) + 8;
            ClickGuiRenderer.rounded(textX, cy - 5, chipW, 10, 4, 0x2634D399);
            hud.small.centered(loop, textX + chipW / 2, cy - hud.small.height() / 2, 0xFF34D399);
            textX += chipW + 6;
        }
        hud.small.draw(hint, textX, cy - hud.small.height() / 2, 0xFF6C7282);
        if (!recordingNow) {
            float progress = Math.min(1, playback.frameIndex() / (float) recording.frames.size());
            ClickGuiRenderer.rounded(x + 10, y + h - 3.5f, (width - 20) * progress, 1.5f, 0.75f, ClickGuiRenderer.alpha(accent, 0.8f));
        }
    }

    private static String clock(int ticks) {
        double seconds = ticks / 20.0;
        int minutes = (int) (seconds / 60);
        return String.format(Locale.ROOT, "%d:%04.1f", minutes, seconds - minutes * 60);
    }

    private static String seconds(int ticks) { return String.format(Locale.ROOT, "%.1f", ticks / 20.0); }

    private static final class PlaybackMouseHelper extends MouseHelper {
        private final MouseHelper delegate;
        private PlaybackMouseHelper(MouseHelper delegate) { this.delegate = delegate; }
        @Override public void mouseXYChange() {
            delegate.mouseXYChange();
            deltaX = deltaY = 0;
        }
        @Override public void grabMouseCursor() { delegate.grabMouseCursor(); }
        @Override public void ungrabMouseCursor() { delegate.ungrabMouseCursor(); }
    }
}
