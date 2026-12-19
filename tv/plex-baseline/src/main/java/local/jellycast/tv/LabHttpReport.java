package local.jellycast.tv;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class LabHttpReport {
    private static final Set<String> SAFE_WORDS = new HashSet<>(Arrays.asList(
        "service", "unavailable", "bad", "gateway", "timeout", "upstream", "server", "proxy", "error",
        "internal", "temporarily", "connection", "refused", "reset", "closed", "failure", "failed",
        "no", "healthy", "backend", "overloaded", "too", "many", "requests", "please", "try", "again",
        "plex", "media", "relay", "cloudflare", "nginx", "envoy", "haproxy", "traefik", "maintenance",
        "html", "head", "title", "body", "center", "h1", "http", "502", "503", "504"));
    private static final Pattern WORD = Pattern.compile("[A-Za-z0-9_]+");
    private static final Pattern SENSITIVE = Pattern.compile(
        "(?i)(https?://[^\\s<>\"']+|[a-z0-9_%-]+(?:[.:@/%?&=+-][a-z0-9_%-]+)+)");

    private LabHttpReport() {}

    static String contentType(String value) {
        if (value == null) return "absent";
        String media = value.split(";", 2)[0].trim();
        return media.matches("[a-zA-Z0-9.+-]{1,30}/[a-zA-Z0-9.+-]{1,48}") ? media : "redacted";
    }

    static String body(byte[] sample) {
        if (sample == null || sample.length == 0) return "empty";
        int count = Math.min(sample.length, 512);
        String clean = SENSITIVE.matcher(new String(sample, 0, count, StandardCharsets.UTF_8)).replaceAll("[redacted]");
        Matcher words = WORD.matcher(clean);
        StringBuilder excerpt = new StringBuilder();
        int previous = 0;
        while (words.find()) {
            excerpt.append(clean.substring(previous, words.start()).replaceAll("[^ <>/.:!?()\\[\\]-]", " "));
            String word = words.group().toLowerCase(Locale.ROOT);
            excerpt.append(SAFE_WORDS.contains(word) || word.equals("redacted") ? word : "[redacted]");
            previous = words.end();
        }
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update(sample, 0, count);
            StringBuilder hex = new StringBuilder();
            for (byte value : sha.digest()) {
                hex.append(Character.forDigit((value >>> 4) & 15, 16)).append(Character.forDigit(value & 15, 16));
            }
            return count + " bytes sampled · SHA-256 " + hex + "\n" + excerpt.toString().trim();
        } catch (java.security.NoSuchAlgorithmException impossible) {
            return count + " bytes sampled · " + excerpt.toString().trim();
        }
    }
}
