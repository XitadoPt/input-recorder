package pt.inputrecorder;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.InputImplementation;

/** Reads and replaces LWJGL 2 mouse input, in window pixels, the way KeyboardReplay does for the keyboard. */
final class MouseReplay {
    static final class Event {
        final int button, x, y, wheel;
        final boolean down;

        Event(int button, boolean down, int x, int y, int wheel) {
            this.button = button;
            this.down = down;
            this.x = x;
            this.y = y;
            this.wheel = wheel;
        }
    }

    static final class Snapshot {
        final int x, y, buttons;
        final boolean grabbed;
        final List<Event> events;

        Snapshot(int x, int y, int buttons, boolean grabbed, List<Event> events) {
            this.x = x;
            this.y = y;
            this.buttons = buttons;
            this.grabbed = grabbed;
            this.events = events;
        }
    }

    private Field eventsField, implementationField, buttonsField, xField, yField, absoluteXField, absoluteYField;
    private Object lock;
    private InputImplementation original, replacement;
    private boolean cursorActive;
    private int cursorX, cursorY, buttons;
    private long lastEventTime;

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private void initialize() {
        if (lock != null) return;
        if (!Mouse.isCreated()) throw new IllegalStateException("Mouse do jogo indisponivel.");
        try {
            eventsField = field(Mouse.class, "readBuffer");
            implementationField = field(Mouse.class, "implementation");
            buttonsField = field(Mouse.class, "buttons");
            xField = field(Mouse.class, "x");
            yField = field(Mouse.class, "y");
            absoluteXField = field(Mouse.class, "absolute_x");
            absoluteYField = field(Mouse.class, "absolute_y");
            lock = field(Class.forName("org.lwjgl.input.OpenGLPackageAccess"), "global_lock").get(null);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException("Nao foi possivel acessar o mouse LWJGL 2.", exception);
        }
    }

    Snapshot capture() {
        initialize();
        synchronized (lock) {
            int pressed = 0;
            int count = Math.min(Recording.MOUSE_BUTTONS, Mouse.getButtonCount());
            for (int button = 0; button < count; button++) if (Mouse.isButtonDown(button)) pressed |= 1 << button;
            ByteBuffer events = buffer();
            return new Snapshot(Mouse.getX(), Mouse.getY(), pressed, Mouse.isGrabbed(),
                    decode(events.duplicate().order(events.order())));
        }
    }

    /** From now on real mouse events are dropped and the cursor and buttons follow play(). */
    void start() {
        initialize();
        synchronized (lock) {
            original = implementation();
            replacement = (InputImplementation) Proxy.newProxyInstance(
                    InputImplementation.class.getClassLoader(), new Class<?>[] {InputImplementation.class},
                    (proxy, method, args) -> {
                        try {
                            String name = method.getName();
                            int start = "readMouse".equals(name) ? ((ByteBuffer) args[0]).position() : 0;
                            Object result = method.invoke(original, args);
                            if ("pollMouse".equals(name)) overridePoll((IntBuffer) args[0], (ByteBuffer) args[1]);
                            else if ("readMouse".equals(name)) ((ByteBuffer) args[0]).position(start);
                            return result;
                        } catch (InvocationTargetException exception) {
                            throw exception.getCause();
                        }
                    });
            setImplementation(replacement);
        }
    }

    /** Places the cursor, holds the given buttons and queues the events for this tick. */
    void play(List<Event> events, int x, int y, int pressed) {
        synchronized (lock) {
            cursorActive = true;
            cursorX = x;
            cursorY = y;
            buttons = pressed;
            applyState();
            replaceEvents(Mouse.isGrabbed() ? Collections.<Event>emptyList() : events);
        }
    }

    void moveCursor(int x, int y) {
        if (replacement == null) return;
        synchronized (lock) {
            if (!cursorActive) return;
            cursorX = x;
            cursorY = y;
            applyState();
        }
    }

    /** Outside container screens: no virtual cursor and no buttons held. */
    void idle() {
        if (replacement == null) return;
        synchronized (lock) {
            cursorActive = false;
            buttons = 0;
            applyState();
        }
    }

    boolean cursorActive() { return replacement != null && cursorActive; }

    void stop() {
        if (replacement == null) return;
        synchronized (lock) {
            try {
                List<Event> releases = new ArrayList<Event>();
                for (int button = 0; button < Recording.MOUSE_BUTTONS; button++) {
                    if ((buttons >> button & 1) != 0) releases.add(new Event(button, false, cursorX, cursorY, 0));
                }
                if (cursorActive && !releases.isEmpty() && !Mouse.isGrabbed()) replaceEvents(releases);
            } finally {
                cursorActive = false;
                buttons = 0;
                if (implementation() == replacement) setImplementation(original);
                replacement = null;
                if (Mouse.isCreated()) Mouse.poll();
            }
        }
    }

    private void overridePoll(IntBuffer coordinates, ByteBuffer states) {
        coordinates.put(2, 0);
        if (cursorActive && !Mouse.isGrabbed()) {
            coordinates.put(0, cursorX);
            coordinates.put(1, cursorY);
        }
        writeButtons(states);
    }

    private void applyState() {
        ByteBuffer states = (ByteBuffer) get(buttonsField);
        if (states != null) writeButtons(states);
        if (!cursorActive || Mouse.isGrabbed()) return;
        try {
            xField.setInt(null, cursorX);
            yField.setInt(null, cursorY);
            absoluteXField.setInt(null, cursorX);
            absoluteYField.setInt(null, cursorY);
        } catch (IllegalAccessException exception) { throw new IllegalStateException(exception); }
    }

    private void writeButtons(ByteBuffer states) {
        for (int button = 0; button < states.capacity(); button++) {
            boolean down = button < Recording.MOUSE_BUTTONS && (buttons >> button & 1) != 0;
            states.put(button, down ? (byte) 1 : (byte) 0);
        }
    }

    private void replaceEvents(List<Event> events) {
        ByteBuffer current = buffer();
        int bytes = events.size() * Mouse.EVENT_SIZE;
        ByteBuffer target = current;
        if (target.capacity() < bytes) {
            target = ByteBuffer.allocate(bytes).order(current.order());
            try { eventsField.set(null, target); }
            catch (IllegalAccessException exception) { throw new IllegalStateException(exception); }
        }
        target.clear();
        for (Event event : events) {
            lastEventTime = Math.max(System.nanoTime(), lastEventTime + 1);
            encode(target, event, lastEventTime);
        }
        target.flip();
    }

    static List<Event> decode(ByteBuffer source) {
        List<Event> events = new ArrayList<Event>();
        while (source.remaining() >= Mouse.EVENT_SIZE) {
            int button = source.get();
            boolean down = source.get() != 0;
            int x = source.getInt();
            int y = source.getInt();
            int wheel = source.getInt();
            source.getLong();
            events.add(new Event(button, down, x, y, wheel));
        }
        return events;
    }

    static void encode(ByteBuffer target, Event event, long nanos) {
        target.put((byte) event.button).put(event.down ? (byte) 1 : (byte) 0)
                .putInt(event.x).putInt(event.y).putInt(event.wheel).putLong(nanos);
    }

    private ByteBuffer buffer() { return (ByteBuffer) get(eventsField); }

    private static Object get(Field field) {
        try { return field.get(null); }
        catch (IllegalAccessException exception) { throw new IllegalStateException(exception); }
    }

    private InputImplementation implementation() { return (InputImplementation) get(implementationField); }

    private void setImplementation(InputImplementation implementation) {
        try { implementationField.set(null, implementation); }
        catch (IllegalAccessException exception) { throw new IllegalStateException(exception); }
    }
}
