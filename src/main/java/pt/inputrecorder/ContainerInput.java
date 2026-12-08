package pt.inputrecorder;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.inventory.Slot;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

/** Records and replays the mouse inside container screens, relative to the container so window size does not matter. */
final class ContainerInput {
    private final Minecraft mc = Minecraft.getMinecraft();
    private final MouseReplay mouse;
    private final Field left = ReflectionHelper.findField(GuiContainer.class, "guiLeft", "field_147003_i");
    private final Field top = ReflectionHelper.findField(GuiContainer.class, "guiTop", "field_147009_r");
    private final Field hovered = ReflectionHelper.findField(GuiContainer.class, "theSlot", "field_147006_u");

    ContainerInput(MouseReplay mouse) { this.mouse = mouse; }

    static String screenName(GuiContainer gui) { return gui.getClass().getName(); }

    Recording.ContainerState capture(GuiContainer gui, MouseReplay.Snapshot snapshot, int previousButtons, boolean opened) {
        Recording.ContainerState state = new Recording.ContainerState();
        state.screen = screenName(gui);
        state.opened = opened;
        state.cursorX = guiX(gui, snapshot.x);
        state.cursorY = guiY(gui, snapshot.y);
        state.buttons = snapshot.buttons;
        state.hoveredSlot = slots(gui).indexOf(gui.getSlotUnderMouse());
        if (snapshot.grabbed) return state;

        int pressed = previousButtons, lastX = Integer.MIN_VALUE, lastY = Integer.MIN_VALUE;
        for (MouseReplay.Event event : snapshot.events) {
            if (event.button < -1 || event.button >= Recording.MOUSE_BUTTONS) continue;
            int x = guiX(gui, event.x), y = guiY(gui, event.y);
            if (event.button >= 0) {
                pressed = event.down ? pressed | 1 << event.button : pressed & ~(1 << event.button);
            } else if (event.wheel == 0 && (pressed == 0 || (x == lastX && y == lastY))) {
                // Plain moves only matter while dragging; the per-tick cursor already covers hovering.
                continue;
            }
            state.mouseEvents.add(new Recording.MouseAction(event.button, event.down, x, y, event.wheel));
            lastX = x;
            lastY = y;
        }
        if (state.mouseEvents.size() > Recording.MAX_MOUSE_EVENTS) {
            throw new IllegalStateException("Demasiados eventos de mouse neste tick.");
        }
        return state;
    }

    void play(GuiContainer gui, Recording.ContainerState state) {
        List<MouseReplay.Event> events = new ArrayList<MouseReplay.Event>();
        for (Recording.MouseAction action : state.mouseEvents) {
            events.add(new MouseReplay.Event(action.button, action.down,
                    rawX(gui, action.x), rawY(gui, action.y), action.wheel));
        }
        mouse.play(events, rawX(gui, state.cursorX), rawY(gui, state.cursorY), state.buttons);
        // Number keys and Q act on the hovered slot, which the game only updates while drawing.
        List<Slot> slots = slots(gui);
        setHovered(gui, state.hoveredSlot >= 0 && state.hoveredSlot < slots.size() ? slots.get(state.hoveredSlot) : null);
    }

    void moveCursor(GuiContainer gui, Recording.ContainerState from, Recording.ContainerState to, float partial) {
        int x0 = rawX(gui, from.cursorX), y0 = rawY(gui, from.cursorY);
        int x1 = rawX(gui, to.cursorX), y1 = rawY(gui, to.cursorY);
        mouse.moveCursor(Math.round(x0 + (x1 - x0) * partial), Math.round(y0 + (y1 - y0) * partial));
    }

    private static List<Slot> slots(GuiContainer gui) {
        return gui.inventorySlots == null ? new ArrayList<Slot>() : gui.inventorySlots.inventorySlots;
    }

    private int guiX(GuiContainer gui, int rawX) {
        return GuiCoordinates.toGuiX(rawX, gui.width, mc.displayWidth) - read(left, gui);
    }

    private int guiY(GuiContainer gui, int rawY) {
        return GuiCoordinates.toGuiY(rawY, gui.height, mc.displayHeight) - read(top, gui);
    }

    private int rawX(GuiContainer gui, int x) {
        return GuiCoordinates.toRawX(x + read(left, gui), gui.width, mc.displayWidth);
    }

    private int rawY(GuiContainer gui, int y) {
        return GuiCoordinates.toRawY(y + read(top, gui), gui.height, mc.displayHeight);
    }

    private static int read(Field field, GuiContainer gui) {
        try { return field.getInt(gui); }
        catch (IllegalAccessException exception) { throw new IllegalStateException(exception); }
    }

    private void setHovered(GuiContainer gui, Slot slot) {
        try { hovered.set(gui, slot); }
        catch (IllegalAccessException exception) { throw new IllegalStateException(exception); }
    }
}
