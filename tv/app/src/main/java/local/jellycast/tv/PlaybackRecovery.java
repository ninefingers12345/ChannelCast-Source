package local.jellycast.tv;

final class PlaybackRecovery {
    private PlaybackRecovery() {}

    static boolean waitForBuffer(boolean rendered, boolean converted, long elapsed, long idle) {
        long stallLimit = rendered ? 5000 : converted ? 12000 : 8000;
        long episodeLimit = rendered ? 15000 : converted ? 25000 : 15000;
        return idle < stallLimit && elapsed < episodeLimit;
    }

    static boolean tryCompatibility(boolean unsupported, boolean connectionFailed, int attempts) {
        return unsupported || attempts >= (connectionFailed ? 2 : 1);
    }

    static String httpCategory(int status) {
        if (status == 404 || status == 410) return "missing";
        if (status == 415 || status == 422) return "media";
        if (status == 416) return "range";
        if (status == 429) return "rate_limit";
        if (status == 408 || status >= 500) return "server";
        return "request";
    }

    static boolean isTransport(String category) {
        return "connection".equals(category) || "buffering".equals(category) ||
            "server".equals(category) || "rate_limit".equals(category);
    }

    static String safeRange(String range) {
        if (range == null) return "none";
        return range.length() <= 46 && range.matches("bytes=(?:[0-9]{1,19}-[0-9]{0,19}|-[0-9]{1,19})")
            ? range : "redacted";
    }

    static long probeOffset(String range) {
        if (range == null || !range.matches("bytes=[0-9]{1,19}-[0-9]{0,19}")) return 0;
        try { return Long.parseLong(range.substring(6, range.indexOf('-'))); }
        catch (NumberFormatException overflow) { return 0; }
    }

    static boolean matchesProbeRange(String range, long offset) {
        return range != null && range.startsWith("bytes " + offset + "-" + offset + "/");
    }

    static boolean isUnavailable(int status) {
        return status == 502 || status == 503 || status == 504;
    }

    static String responseSignature(String body, String server, String via) {
        String text = (body + " " + server + " " + via).toLowerCase(java.util.Locale.ROOT);
        String service = "unknown";
        for (String signature : new String[]{"plex relay", "plex media server", "cloudflare", "nginx", "envoy", "haproxy", "traefik"}) {
            if (text.contains(signature)) {
                service = signature.replace(' ', '_');
                break;
            }
        }
        return service + (text.contains("service unavailable") ? ":service_unavailable" :
            text.contains("upstream") ? ":upstream_error" : "");
    }
}
