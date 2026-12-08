package pt.inputrecorder;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class GuiCoordinatesTest {
    // Same rounding as ScaledResolution: the GUI size is the window size divided by the scale, rounded up.
    private static int guiSize(int display, int scale) { return (display + scale - 1) / scale; }

    @Test
    public void everyGuiPixelSurvivesTheRoundTrip() {
        int[][] windows = {{854, 480}, {1920, 1017}, {1366, 705}, {801, 599}};
        for (int[] window : windows) {
            for (int scale = 1; scale <= 4; scale++) {
                int width = guiSize(window[0], scale), height = guiSize(window[1], scale);
                for (int x = 0; x < width; x++) {
                    int raw = GuiCoordinates.toRawX(x, width, window[0]);
                    assertEquals(x, GuiCoordinates.toGuiX(raw, width, window[0]));
                }
                for (int y = 0; y < height; y++) {
                    int raw = GuiCoordinates.toRawY(y, height, window[1]);
                    assertEquals(y, GuiCoordinates.toGuiY(raw, height, window[1]));
                }
            }
        }
    }

    @Test
    public void positionsOutsideTheWindowAreClamped() {
        assertEquals(0, GuiCoordinates.toRawX(-40, 427, 854));
        assertEquals(853, GuiCoordinates.toRawX(5000, 427, 854));
        assertEquals(479, GuiCoordinates.toRawY(-40, 240, 480));
        assertEquals(0, GuiCoordinates.toRawY(5000, 240, 480));
    }

    @Test
    public void yAxisStartsAtTheBottomOfTheWindow() {
        assertEquals(239, GuiCoordinates.toGuiY(0, 240, 480));
        assertEquals(0, GuiCoordinates.toGuiY(479, 240, 480));
    }
}
