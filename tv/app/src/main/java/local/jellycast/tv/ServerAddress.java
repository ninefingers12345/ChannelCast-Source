package local.jellycast.tv;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.util.Locale;

final class ServerAddress {
    private ServerAddress() {}

    static String parse(String input, boolean preview) {
        try {
            URI uri = new URI(input.trim());
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null || uri.getRawUserInfo() != null
                    || uri.getRawQuery() != null || uri.getRawFragment() != null
                    || uri.getPort() == 0 || uri.getPort() > 65535
                    || !(uri.getRawPath().isEmpty() || uri.getRawPath().equals("/"))) {
                throw new URISyntaxException(input, "Invalid server origin");
            }
            scheme = scheme.toLowerCase(Locale.ROOT);
            host = host.toLowerCase(Locale.ROOT);
            if (!scheme.equals("https") && !scheme.equals("http")) {
                throw new URISyntaxException(input, "Unsupported protocol");
            }
            if (scheme.equals("http") && !privateAddress(host) && !(preview && host.equals("127.0.0.1"))) {
                throw new IllegalArgumentException("Use HTTPS for public servers. For local HTTP, enter the server’s private IP address.");
            }
            if (host.startsWith("[") && !host.contains("%")) {
                // Normalise IPv6 literals the same way for URLConnection and OkHttp.
                String literal = InetAddress.getByName(host).getHostAddress();
                host = literal.contains(":") ? "[" + literal + "]" : literal;
            }
            int port = uri.getPort();
            boolean defaultPort = port == -1 || port == (scheme.equals("https") ? 443 : 80);
            return scheme + "://" + host + (defaultPort ? "" : ":" + port);
        } catch (URISyntaxException | UnknownHostException e) {
            throw new IllegalArgumentException("Enter a server address starting with http:// or https://, including its port if needed.");
        }
    }

    static boolean privateAddress(String host) {
        if (host.matches("\\[f[cd][0-9a-f]{2}:[0-9a-f:]+\\]")) return true;
        if (!host.matches("(0|[1-9][0-9]{0,2})(\\.(0|[1-9][0-9]{0,2})){3}")) return false;
        String[] parts = host.split("\\.");
        int a = Integer.parseInt(parts[0]), b = Integer.parseInt(parts[1]);
        return a <= 255 && b <= 255 && Integer.parseInt(parts[2]) <= 255
                && Integer.parseInt(parts[3]) <= 255
                && (a == 10 || (a == 172 && b >= 16 && b <= 31) || (a == 192 && b == 168));
    }

    static URI requireSameOrigin(String origin, String destination, boolean preview) throws IOException {
        try {
            URI uri = new URI(destination);
            String targetOrigin = parse(uri.getScheme() + "://" + uri.getRawAuthority(), preview);
            if (origin.equals(targetOrigin) && uri.getRawFragment() == null) return uri;
        } catch (URISyntaxException | IllegalArgumentException ignored) {
        }
        throw new IOException("ChannelCast blocked a request outside the configured server.");
    }

    static HttpURLConnection open(String origin, String path, boolean preview) throws IOException {
        URL url = requireSameOrigin(origin, origin + path, preview).toURL();
        HttpURLConnection connection = (HttpURLConnection) (origin.startsWith("http:")
                ? url.openConnection(Proxy.NO_PROXY) : url.openConnection());
        connection.setInstanceFollowRedirects(false);
        return connection;
    }
}
