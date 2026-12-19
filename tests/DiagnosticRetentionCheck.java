package local.jellycast.tv;

public final class DiagnosticRetentionCheck {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError("Diagnostic retention check failed");
    }

    public static void main(String[] args) {
        long now = 1797457908473L;
        check(now - DiagnosticRetention.cutoff(now) == 86_400_000L);
        String installed = DiagnosticRetention.installId("digest-one", now);
        check(installed.equals(DiagnosticRetention.installId("digest-one", now)));
        check(!installed.equals(DiagnosticRetention.installId("digest-two", now)));
        check(!installed.equals(DiagnosticRetention.installId("digest-one", now + 1)));
        System.out.println("Diagnostic retention cutoff and install identity passed.");
    }
}
