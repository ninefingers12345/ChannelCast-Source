package local.jellycast.tv;

final class DisplayCadence {
    record Mode(int id, int width, int height, float hz) {}

    private DisplayCadence() {}

    static Mode match(Mode current, Mode[] supported, float fps) {
        if (!Float.isFinite(fps) || fps < 20 || fps > 120) return current;
        final double tolerance = 0.055;
        Mode best = current;
        double error = cadenceError(current.hz(), fps);
        for (Mode mode : supported) {
            if (mode.width() != current.width() || mode.height() != current.height()) continue;
            double candidate = cadenceError(mode.hz(), fps);
            if (candidate > tolerance || (error <= tolerance && candidate + 0.003 >= error)) continue;
            best = mode;
            error = candidate;
        }
        return best;
    }

    private static double cadenceError(float refresh, float fps) {
        int multiple = Math.round(refresh / fps);
        return multiple < 1 ? Double.POSITIVE_INFINITY : Math.abs(refresh / multiple - fps);
    }
}
