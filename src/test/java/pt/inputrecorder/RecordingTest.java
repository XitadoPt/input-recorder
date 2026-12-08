package pt.inputrecorder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class RecordingTest {
    private static Recording recording(int format) {
        Recording recording = new Recording();
        recording.formatVersion = format;
        recording.name = "test";
        recording.actions = RecorderController.ACTIONS.clone();
        Recording.Frame frame = new Recording.Frame(10, 5, 2, new boolean[recording.actions.length],
                new int[recording.actions.length]);
        frame.keysHeld = new int[] {42};
        frame.keyEvents = new ArrayList<Recording.KeyEvent>();
        if (format >= 3) frame.bindingsHeld = new int[0];
        recording.frames.add(frame);
        return recording;
    }

    private static Recording.ContainerState chest() {
        Recording.ContainerState state = new Recording.ContainerState();
        state.screen = "net.minecraft.client.gui.inventory.GuiChest";
        state.opened = true;
        state.cursorX = 80;
        state.cursorY = 40;
        state.buttons = 1;
        state.hoveredSlot = 12;
        state.mouseEvents.add(new Recording.MouseAction(0, true, 80, 40, 0));
        state.mouseEvents.add(new Recording.MouseAction(-1, false, 98, 40, 0));
        return state;
    }

    private static boolean valid(Recording recording) {
        try { recording.validate(RecorderController.ACTIONS); return true; }
        catch (IllegalArgumentException exception) { return false; }
    }

    @Test
    public void containerFramesSurviveSavingAndLoading() {
        Recording recording = recording(3);
        recording.frames.get(0).container = chest();
        recording.frames.get(0).bindingsHeld = new int[] {17, 42};
        Gson gson = new Gson();
        Recording loaded = gson.fromJson(gson.toJson(recording), Recording.class);

        assertTrue(valid(loaded));
        assertTrue(loaded.hasContainers());
        Recording.ContainerState state = loaded.frames.get(0).container;
        assertEquals("net.minecraft.client.gui.inventory.GuiChest", state.screen);
        assertTrue(state.opened);
        assertEquals(12, state.hoveredSlot);
        assertEquals(2, state.mouseEvents.size());
        assertEquals(98, state.mouseEvents.get(1).x);
        assertTrue(Arrays.equals(new int[] {17, 42}, loaded.frames.get(0).bindingsHeld));
    }

    @Test
    public void worldFramesDoNotStoreContainerData() {
        assertFalse(new Gson().toJson(recording(3)).contains("container"));
    }

    @Test
    public void olderFormatsStillLoad() {
        assertTrue(valid(recording(1)));
        assertTrue(valid(recording(2)));
        assertFalse(recording(2).hasContainers());
    }

    @Test
    public void rejectsBrokenContainerData() {
        Recording format2 = recording(2);
        format2.frames.get(0).container = chest();
        assertFalse(valid(format2));

        Recording noBindings = recording(3);
        noBindings.frames.get(0).bindingsHeld = null;
        assertFalse(valid(noBindings));

        Recording badScreen = recording(3);
        badScreen.frames.get(0).container = chest();
        badScreen.frames.get(0).container.screen = "../GuiChest";
        assertFalse(valid(badScreen));

        Recording moveWithButton = recording(3);
        moveWithButton.frames.get(0).container = chest();
        moveWithButton.frames.get(0).container.mouseEvents.add(new Recording.MouseAction(-1, true, 0, 0, 0));
        assertFalse(valid(moveWithButton));

        Recording unsortedBindings = recording(3);
        unsortedBindings.frames.get(0).bindingsHeld = new int[] {42, 17};
        assertFalse(valid(unsortedBindings));
    }

    @Test
    public void mouseEventsUseTheLwjglLayout() {
        ByteBuffer buffer = ByteBuffer.allocate(org.lwjgl.input.Mouse.EVENT_SIZE * 2);
        MouseReplay.encode(buffer, new MouseReplay.Event(1, true, 300, 200, 0), 7);
        MouseReplay.encode(buffer, new MouseReplay.Event(-1, false, 301, 199, -120), 8);
        buffer.flip();
        List<MouseReplay.Event> events = MouseReplay.decode(buffer);

        assertEquals(2, events.size());
        assertEquals(1, events.get(0).button);
        assertTrue(events.get(0).down);
        assertEquals(300, events.get(0).x);
        assertEquals(-1, events.get(1).button);
        assertEquals(199, events.get(1).y);
        assertEquals(-120, events.get(1).wheel);
    }

    @Test
    public void savedRecordingsCanBeInspectedAndDeleted() throws Exception {
        java.nio.file.Path directory = java.nio.file.Files.createTempDirectory("recordings");
        try {
            RecordingStore store = new RecordingStore(directory, RecorderController.ACTIONS);
            store.save(recording(3));
            RecordingStore.Info info = store.info("test");
            assertTrue(info.bytes > 0);
            assertTrue(info.modified > 0);

            store.delete("test");
            assertFalse(store.exists("test"));
            assertTrue(store.list().isEmpty());
        } finally {
            java.nio.file.Files.deleteIfExists(directory.resolve("test.json"));
            java.nio.file.Files.delete(directory);
        }
    }

    @Test(expected = java.nio.file.NoSuchFileException.class)
    public void deletingAMissingRecordingFails() throws Exception {
        java.nio.file.Path directory = java.nio.file.Files.createTempDirectory("recordings");
        try { new RecordingStore(directory, RecorderController.ACTIONS).delete("missing"); }
        finally { java.nio.file.Files.delete(directory); }
    }

    @Test
    public void playbackCanJumpToAFrame() {
        PlaybackCursor cursor = new PlaybackCursor(10);
        cursor.seek(7);
        assertEquals(7, cursor.frameIndex());
        cursor.advance();
        cursor.advance();
        cursor.advance();
        assertFalse(cursor.prepare(false));
        assertEquals(1, cursor.cycleNumber());
    }
}
