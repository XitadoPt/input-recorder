package pt.inputrecorder;

import java.util.ArrayList;
import java.util.List;

public final class Recording {
    public static final int FORMAT = 3;
    public static final int KEY_COUNT = 256;
    public static final int MAX_KEY_EVENTS = 1024;
    public static final int MAX_MOUSE_EVENTS = 1024;
    public static final int MOUSE_BUTTONS = 16;
    public static final int MAX_FRAMES = 20 * 60 * 30;
    private static final int MAX_GUI_COORDINATE = 100000;
    public int formatVersion = FORMAT;
    public String name;
    public String[] actions;
    public int dimension;
    public double startX, startY, startZ;
    public List<Frame> frames = new ArrayList<Frame>();

    public static final class Frame {
        public float yaw, pitch;
        public int slot;
        public int view;
        public boolean dropStack;
        public boolean[] held;
        public int[] presses;
        public int[] keysHeld;
        /** Format 3: keys whose key binding was active when the tick started. */
        public int[] bindingsHeld;
        public List<KeyEvent> keyEvents;
        /** Format 3: set while an inventory-like screen (chest, dispenser, inventory...) was open. */
        public ContainerState container;

        public Frame(float yaw, float pitch, int slot, boolean[] held, int[] presses) {
            this.yaw = yaw;
            this.pitch = pitch;
            this.slot = slot;
            this.held = held.clone();
            this.presses = presses.clone();
        }
    }

    public static final class KeyEvent {
        public int key, character;
        public boolean down, repeat;

        public KeyEvent(int key, int character, boolean down, boolean repeat) {
            this.key = key;
            this.character = character;
            this.down = down;
            this.repeat = repeat;
        }

        int bindingCode() { return key == 0 ? character + 256 : key; }
    }

    /** Mouse and hover state of an open container screen. Coordinates are GUI pixels relative to the container's corner. */
    public static final class ContainerState {
        public String screen;
        /** True on the first frame of a newly opened screen. */
        public boolean opened;
        public int cursorX, cursorY;
        public int buttons;
        public int hoveredSlot = -1;
        public List<MouseAction> mouseEvents = new ArrayList<MouseAction>();
    }

    /** One LWJGL mouse event; button -1 is a move or wheel event. */
    public static final class MouseAction {
        public int button;
        public boolean down;
        public int x, y, wheel;

        public MouseAction(int button, boolean down, int x, int y, int wheel) {
            this.button = button;
            this.down = down;
            this.x = x;
            this.y = y;
            this.wheel = wheel;
        }
    }

    public boolean hasKeyboard() { return formatVersion >= 2; }

    public boolean hasContainers() {
        for (Frame frame : frames) if (frame.container != null) return true;
        return false;
    }

    public void validate(String[] expectedActions) {
        if (formatVersion < 1 || formatVersion > FORMAT || actions == null
                || !java.util.Arrays.equals(actions, expectedActions)) {
            throw new IllegalArgumentException("Formato de gravacao incompatível.");
        }

        if (name == null || !name.matches("[a-zA-Z0-9_-]{1,64}")
                || !Double.isFinite(startX) || !Double.isFinite(startY) || !Double.isFinite(startZ)
                || frames == null || frames.isEmpty() || frames.size() > MAX_FRAMES) {
            throw new IllegalArgumentException("Gravacao vazia ou invalida.");
        }

        for (Frame frame : frames) {
            if (frame == null || !Float.isFinite(frame.yaw) || !Float.isFinite(frame.pitch)
                    || frame.pitch < -90 || frame.pitch > 90 || frame.slot < 0 || frame.slot > 8
                    || frame.view < 0 || frame.view > 2
                    || frame.held == null || frame.presses == null
                    || frame.held.length != actions.length || frame.presses.length != actions.length) {
                throw new IllegalArgumentException("Frame invalido na gravacao.");
            }

            for (int presses : frame.presses) {
                if (presses < 0 || presses > 64) {
                    throw new IllegalArgumentException("Contagem de teclas invalida.");
                }
            }
            if (hasKeyboard()) {
                if (frame.keysHeld == null || frame.keysHeld.length >= KEY_COUNT
                        || frame.keyEvents == null || frame.keyEvents.size() > MAX_KEY_EVENTS) {
                    throw new IllegalArgumentException("Teclado invalido na gravacao.");
                }
                validateKeys(frame.keysHeld, "Tecla mantida invalida na gravacao.");
                for (KeyEvent event : frame.keyEvents) {
                    if (event == null || event.key < 0 || event.key >= KEY_COUNT
                            || event.character < 0 || event.character > Character.MAX_VALUE
                            || (event.repeat && !event.down)) {
                        throw new IllegalArgumentException("Evento de teclado invalido na gravacao.");
                    }
                }
            }
            if (formatVersion >= 3) {
                if (frame.bindingsHeld == null || frame.bindingsHeld.length >= KEY_COUNT) {
                    throw new IllegalArgumentException("Atalhos invalidos na gravacao.");
                }
                validateKeys(frame.bindingsHeld, "Atalho mantido invalido na gravacao.");
                if (frame.container != null) validate(frame.container);
            } else if (frame.bindingsHeld != null || frame.container != null) {
                throw new IllegalArgumentException("Dados de inventario exigem o formato 3.");
            }
        }
    }

    private static void validateKeys(int[] keys, String message) {
        int previousKey = 0;
        for (int key : keys) {
            if (key <= previousKey || key >= KEY_COUNT) throw new IllegalArgumentException(message);
            previousKey = key;
        }
    }

    private static void validate(ContainerState state) {
        if (state.screen == null || !state.screen.matches("[A-Za-z0-9_$.]{1,256}")
                || !coordinate(state.cursorX) || !coordinate(state.cursorY)
                || state.buttons < 0 || state.buttons >= 1 << MOUSE_BUTTONS
                || state.hoveredSlot < -1 || state.hoveredSlot > 0xFFFF
                || state.mouseEvents == null || state.mouseEvents.size() > MAX_MOUSE_EVENTS) {
            throw new IllegalArgumentException("Inventario invalido na gravacao.");
        }
        for (MouseAction event : state.mouseEvents) {
            if (event == null || event.button < -1 || event.button >= MOUSE_BUTTONS
                    || (event.button == -1 && event.down) || !coordinate(event.x) || !coordinate(event.y)
                    || Math.abs(event.wheel) > 1000000) {
                throw new IllegalArgumentException("Evento de mouse invalido na gravacao.");
            }
        }
    }

    private static boolean coordinate(int value) { return Math.abs(value) <= MAX_GUI_COORDINATE; }
}
