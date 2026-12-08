package pt.inputrecorder;

import java.util.List;

/**
 * Keeps playback aligned with container screens. The server decides when a chest opens, so during playback the
 * screen may open later or earlier than it did while recording: playback waits for it, or skips ahead to it.
 */
final class MenuSync {
    static final int MAX_WAIT_TICKS = 20 * 10;
    static final int LOOKAHEAD_TICKS = 20 * 10;

    static final class Step {
        final boolean wait;
        final int index;
        final String stop;

        private Step(boolean wait, int index, String stop) {
            this.wait = wait;
            this.index = index;
            this.stop = stop;
        }

        static Step play(int index) { return new Step(false, index, null); }
        static Step waiting(int index) { return new Step(true, index, null); }
        static Step stop(String reason) { return new Step(false, -1, reason); }
    }

    private MenuSync() {}

    /**
     * @param open     class of the container screen open now, or null in the world
     * @param sameMenu whether that screen (or the world) is the one the previous frame was played in
     * @param waited   ticks already spent waiting on this frame
     */
    static Step decide(List<Recording.Frame> frames, int index, String open, boolean sameMenu, int waited) {
        Recording.ContainerState expected = frames.get(index).container;
        if (expected == null) {
            if (open == null) return Step.play(index);
            if (sameMenu) return Step.stop("o menu nao fechou como na gravacao.");
            return skipToOpened(frames, index, open);
        }
        if (open == null && !expected.opened) return Step.stop("o menu fechou antes do esperado.");
        if (open == null || (expected.opened && sameMenu)) {
            return waited < MAX_WAIT_TICKS ? Step.waiting(index) : Step.stop("o menu gravado nao abriu a tempo.");
        }
        if (!expected.opened && !sameMenu) return skipToOpened(frames, index, open);
        return expected.screen.equals(open) ? Step.play(index) : Step.stop("menu diferente do gravado.");
    }

    /** A screen opened before the recording expected it: continue from the frame where it opened. */
    private static Step skipToOpened(List<Recording.Frame> frames, int index, String open) {
        int end = Math.min(frames.size(), index + 1 + LOOKAHEAD_TICKS);
        for (int next = index + 1; next < end; next++) {
            Recording.ContainerState state = frames.get(next).container;
            if (state != null && state.opened) {
                return state.screen.equals(open) ? Step.play(next) : Step.stop("menu diferente do gravado.");
            }
        }
        return Step.stop("um menu abriu fora da gravacao.");
    }
}
