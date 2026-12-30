package local.jellycast.tv;

import org.json.JSONObject;

final class ProgrammeLifecycle {
    private ProgrammeLifecycle() {}

    static boolean scheduledForChannel(JSONObject programme, String channel) {
        return programme != null && channel != null && !channel.isEmpty() &&
            programme.optString("id").startsWith(channel + "/") &&
            programme.optLong("endsAt") > programme.optLong("startsAt");
    }

    static long boundaryWait(boolean atSchedulePosition, long boundary, long now) {
        return atSchedulePosition ? Math.max(0, boundary - now) : 0;
    }

    static boolean reachedMediaEnd(long duration, long position) {
        return duration > 0 && position >= duration - Math.min(1000, duration / 10);
    }

    static long handoffTime(boolean shiftedLineup, long boundary, long now) {
        return shiftedLineup ? boundary : Math.max(boundary, now);
    }

    static final class Completion {
        private boolean claimed;

        boolean claimed() { return claimed; }

        boolean claim(long completedRevision, long currentRevision) {
            if (claimed || completedRevision != currentRevision) return false;
            claimed = true;
            return true;
        }
    }
}
