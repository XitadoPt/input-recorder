package pt.inputrecorder;

/**
 * Converts between LWJGL window pixels (origin bottom-left) and GUI pixels (origin top-left), the same way
 * GuiScreen.handleMouseInput does, so a recorded position lands on the same GUI pixel at any window size.
 */
final class GuiCoordinates {
    private GuiCoordinates() {}

    static int toGuiX(int rawX, int guiWidth, int displayWidth) {
        return (int) ((long) rawX * guiWidth / displayWidth);
    }

    static int toGuiY(int rawY, int guiHeight, int displayHeight) {
        return guiHeight - (int) ((long) rawY * guiHeight / displayHeight) - 1;
    }

    /** Smallest window pixel that maps back to guiX, clamped to the window. */
    static int toRawX(int guiX, int guiWidth, int displayWidth) {
        return clamp(ceilDiv((long) guiX * displayWidth, guiWidth), displayWidth);
    }

    static int toRawY(int guiY, int guiHeight, int displayHeight) {
        return clamp(ceilDiv((long) (guiHeight - 1 - guiY) * displayHeight, guiHeight), displayHeight);
    }

    private static long ceilDiv(long value, long divisor) { return -Math.floorDiv(-value, divisor); }

    private static int clamp(long value, int size) { return (int) Math.max(0, Math.min(size - 1, value)); }
}
