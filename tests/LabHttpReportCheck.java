package local.jellycast.tv;

import java.nio.charset.StandardCharsets;

public final class LabHttpReportCheck {
    private static void check(boolean passed) {
        if (!passed) throw new AssertionError("HTTP report redaction check failed");
    }

    public static void main(String[] args) {
        String body = "503 Service Unavailable upstream https://secret.example:443/p?X-Plex-Token=TOPSECRET 192.0.2.86";
        String report = LabHttpReport.body(body.getBytes(StandardCharsets.UTF_8));
        check(report.contains("503 service unavailable upstream"));
        check(report.matches("(?s).*SHA-256 [a-f0-9]{64}.*"));
        check(!report.contains("TOPSECRET") && !report.contains("secret.example") && !report.contains("192.0.2.86"));
        check(!LabHttpReport.body("abcdefghijk SecretUser".getBytes(StandardCharsets.UTF_8)).contains("SecretUser"));
        check("text/html".equals(LabHttpReport.contentType("text/html; charset=utf-8")));
        check("redacted".equals(LabHttpReport.contentType("https://example.test/health")));
        System.out.println("HTTP body excerpt, fingerprint and header redaction passed.");
    }
}
