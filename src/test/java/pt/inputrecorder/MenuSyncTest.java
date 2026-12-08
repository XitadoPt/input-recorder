package pt.inputrecorder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class MenuSyncTest {
    private static final String CHEST = "net.minecraft.client.gui.inventory.GuiChest";
    private static final String FURNACE = "net.minecraft.client.gui.inventory.GuiFurnace";

    /** "w" is a world frame, "C" opens a chest, "c" stays in it, "F" opens a furnace. */
    private static List<Recording.Frame> frames(String layout) {
        List<Recording.Frame> frames = new ArrayList<Recording.Frame>();
        for (char kind : layout.toCharArray()) {
            Recording.Frame frame = new Recording.Frame(0, 0, 0, new boolean[0], new int[0]);
            if (kind != 'w') {
                frame.container = new Recording.ContainerState();
                frame.container.screen = Character.toLowerCase(kind) == 'f' ? FURNACE : CHEST;
                frame.container.opened = Character.isUpperCase(kind);
            }
            frames.add(frame);
        }
        return frames;
    }

    private static void assertPlays(int index, MenuSync.Step step) {
        assertNull(step.stop);
        assertFalse(step.wait);
        assertEquals(index, step.index);
    }

    @Test
    public void playsWhenTheScreenMatchesTheRecording() {
        List<Recording.Frame> recorded = frames("wwCccw");
        assertPlays(1, MenuSync.decide(recorded, 1, null, true, 0));
        assertPlays(2, MenuSync.decide(recorded, 2, CHEST, false, 0));
        assertPlays(3, MenuSync.decide(recorded, 3, CHEST, true, 0));
        assertPlays(5, MenuSync.decide(recorded, 5, null, false, 0));
    }

    @Test
    public void waitsForASlowChestThenGivesUp() {
        List<Recording.Frame> recorded = frames("wwCcc");
        assertTrue(MenuSync.decide(recorded, 2, null, true, 0).wait);
        assertTrue(MenuSync.decide(recorded, 2, null, true, MenuSync.MAX_WAIT_TICKS - 1).wait);
        assertNotNull(MenuSync.decide(recorded, 2, null, true, MenuSync.MAX_WAIT_TICKS).stop);
    }

    @Test
    public void skipsAheadWhenTheChestOpensEarly() {
        assertPlays(4, MenuSync.decide(frames("wwwwCcc"), 1, CHEST, false, 0));
    }

    @Test
    public void waitsForTheNextServerMenuInsideTheCurrentOne() {
        List<Recording.Frame> recorded = frames("wCccCcc");
        assertTrue(MenuSync.decide(recorded, 4, CHEST, true, 0).wait);
        assertPlays(4, MenuSync.decide(recorded, 4, CHEST, false, 0));
        // The next menu replaced the old one sooner than when recording.
        assertPlays(4, MenuSync.decide(recorded, 2, CHEST, false, 0));
    }

    @Test
    public void stopsWhenTheScreenDoesNotMatch() {
        assertNotNull(MenuSync.decide(frames("wCcc"), 1, FURNACE, false, 0).stop);
        assertNotNull(MenuSync.decide(frames("wwwFff"), 1, CHEST, false, 0).stop);
        assertNotNull(MenuSync.decide(frames("wwwww"), 1, CHEST, false, 0).stop);
        assertNotNull(MenuSync.decide(frames("wCcw"), 3, CHEST, true, 0).stop);
        assertNotNull(MenuSync.decide(frames("wCcc"), 2, null, false, 0).stop);
    }

    @Test
    public void doesNotLookFurtherThanTheLookahead() {
        StringBuilder layout = new StringBuilder("w");
        for (int i = 0; i <= MenuSync.LOOKAHEAD_TICKS; i++) layout.append('w');
        layout.append('C');
        assertNotNull(MenuSync.decide(frames(layout.toString()), 0, CHEST, false, 0).stop);
    }
}
