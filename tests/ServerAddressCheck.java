package local.jellycast.tv;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.util.List;

public final class ServerAddressCheck {
    public static void main(String[] args) throws Exception {
        for (String address : List.of("http://10.0.0.1:8095", "http://172.16.0.1", "http://172.31.255.254",
                "http://192.168.1.100:8095", "https://example.com", "http://[fd00::1]:38471")) {
            String origin = ServerAddress.parse(address, false);
            ServerAddress.requireSameOrigin(origin, address + "/stream/example/index.m3u8", false);
        }
        for (String address : List.of("http://example.com", "http://example.local", "http://8.8.8.8",
                "http://172.32.0.1", "http://192.168.001.100", "http://127.0.0.1", "http://[::ffff:192.168.1.1]",
                "https://user@example.com", "https://example.com/path", "https://example.com:65536",
                "http://10.0.0.1\u0040example.org")) {
            try {
                ServerAddress.parse(address, false);
                throw new AssertionError("Accepted " + address);
            } catch (IllegalArgumentException expected) {}
        }
        for (String destination : List.of("http://example.com/media", "http://192.168.1.100/media",
                "https://other.example.com/media", "https://example.com:8443/media",
                "https://user@example.com/media", "file:///etc/passwd")) {
            try {
                ServerAddress.requireSameOrigin("https://example.com", destination, false);
                throw new AssertionError("Accepted media URL " + destination);
            } catch (IOException expected) {}
        }
        InetAddress local = NetworkInterface.networkInterfaces().flatMap(NetworkInterface::inetAddresses)
                .filter(address -> address.getHostAddress().indexOf(':') < 0)
                .filter(address -> ServerAddress.privateAddress(address.getHostAddress())).findFirst().orElse(null);
        if (local != null) {
            HttpServer server = HttpServer.create(new InetSocketAddress(local, 0), 0);
            server.createContext("/auth/login", exchange -> {
                exchange.sendResponseHeaders(401, -1);
                exchange.close();
            });
            server.createContext("/stream", exchange -> {
                exchange.getResponseHeaders().set("Location", "http://example.com/media");
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
            });
            server.start();
            try {
                String origin = ServerAddress.parse("http://" + local.getHostAddress() + ":" + server.getAddress().getPort(), false);
                checkStatus(origin, "/auth/login", 401);
                checkStatus(origin, "/stream", 302);
                System.out.println("Private HTTP transport and redirect refusal passed.");
            } finally {
                server.stop(0);
            }
        }
        if (args.length > 0) {
            checkStatus(ServerAddress.parse(args[0], false), "/", 200);
            System.out.println("Public HTTPS and platform certificate validation passed.");
        }
        System.out.println("Server address policy checks passed.");
    }

    private static void checkStatus(String origin, String path, int expected) throws IOException {
        var connection = ServerAddress.open(origin, path, false);
        connection.setConnectTimeout(5000);
        connection.setReadTimeout(5000);
        try {
            if (connection.getResponseCode() != expected) throw new AssertionError("Unexpected status for " + path);
        } finally {
            connection.disconnect();
        }
    }
}
