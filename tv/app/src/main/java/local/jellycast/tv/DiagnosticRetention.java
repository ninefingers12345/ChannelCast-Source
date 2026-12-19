package local.jellycast.tv;

final class DiagnosticRetention {
    static final long DAY_MS = 24L * 60 * 60 * 1000;

    private DiagnosticRetention() {}

    static long cutoff(long now) {
        return now - DAY_MS;
    }

    static String installId(String apkHash, long updateTime) {
        return apkHash + "-" + updateTime;
    }
}