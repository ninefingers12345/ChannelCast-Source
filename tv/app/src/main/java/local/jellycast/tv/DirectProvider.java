package local.jellycast.tv;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONObject;

final class DirectProvider {
    private static final int PAGE_SIZE = 200;
    private static final int JELLYFIN_FILM_PAGE_SIZE = 500;
    private static final int MAX_ITEMS = 100000;
    private static final String PLEX_ACCOUNT = "https://plex.tv";
    private static final String PLEX_RESOURCES = "https://clients.plex.tv";

    static final class Rejected extends IllegalStateException {
        final int status;
        Rejected(int status) {
            super(status == 401 ? "The media server rejected the sign-in." :
                status == 403 ? "This account does not have access to that media." :
                status == 404 ? "The media server could not find the requested item." :
                "The media server request failed (HTTP " + status + ").");
            this.status = status;
        }
    }

    static final class Snapshot {
        final List<DirectSchedule.Item> items;
        final List<DirectSchedule.Group> groups;
        final JSONObject libraryCounts;
        Snapshot(List<DirectSchedule.Item> items, List<DirectSchedule.Group> groups, JSONObject libraryCounts) {
            this.items = items; this.groups = groups; this.libraryCounts = libraryCounts;
        }
    }

    final String kind, origin, name, user, device, token;
    final boolean preview;
    String jellyfinProfileName = "";
    String plexRoute = "Unknown connection type";
    private final android.util.LruCache<String, String> seriesSummaries = new android.util.LruCache<>(128);
    private final android.util.LruCache<String, String> seriesBackdrops = new android.util.LruCache<>(64);
    DirectProvider(String kind, String origin, String name, String user, String device, String token, boolean preview) {
        this.kind = kind; this.origin = ServerAddress.parse(origin, preview); this.name = name; this.user = user;
        this.device = device; this.token = token; this.preview = preview;
    }
    boolean plex() { return kind.equals("plex"); }

    static JSONObject json(Object... fields) {
        JSONObject result = new JSONObject();
        try {
            for (int i = 0; i < fields.length; i += 2) result.put((String)fields[i], fields[i + 1]);
        } catch (org.json.JSONException error) { throw new IllegalArgumentException("Invalid media request.", error); }
        return result;
    }

    static JSONArray array(JSONObject value, String key) {
        JSONArray rows = value == null ? null : value.optJSONArray(key);
        return rows == null ? new JSONArray() : rows;
    }

    static String encode(String value) {
        try { return URLEncoder.encode(value, "UTF-8"); }
        catch (java.io.UnsupportedEncodingException impossible) { throw new AssertionError(impossible); }
    }

    static Map<String,String> headers(String kind, String device, String token) {
        Map<String,String> headers = new LinkedHashMap<>();
        if (kind.equals("plex")) {
            headers.put("X-Plex-Product", "ChannelCast");
            headers.put("X-Plex-Platform", "Android");
            headers.put("X-Plex-Version", BuildConfig.VERSION_NAME);
            headers.put("X-Plex-Device", "Android TV");
            headers.put("X-Plex-Client-Identifier", device);
            if (!token.isEmpty()) headers.put("X-Plex-Token", token);
        } else {
            headers.put("Authorization", "MediaBrowser Client=\"ChannelCast\", Device=\"Android TV\", DeviceId=\"" +
                device + "\", Version=\"" + BuildConfig.VERSION_NAME + "\"" +
                (token.isEmpty() ? "" : ", Token=\"" + token + "\""));
        }
        return headers;
    }

    static final class PlaybackRequest {
        private static final ThreadLocal<PlaybackRequest> CURRENT = new ThreadLocal<>();
        private HttpURLConnection connection;
        private boolean cancelled;

        synchronized boolean begin() {
            if (cancelled) return false;
            CURRENT.set(this);
            return true;
        }

        synchronized void end() {
            connection = null;
            CURRENT.remove();
        }

        synchronized HttpURLConnection cancel() {
            cancelled = true;
            HttpURLConnection previous = connection;
            connection = null;
            return previous;
        }

        static void track(HttpURLConnection connection) throws java.io.InterruptedIOException {
            PlaybackRequest request = CURRENT.get();
            if (request == null) return;
            synchronized (request) {
                if (request.cancelled) throw new java.io.InterruptedIOException("Playback request superseded");
                request.connection = connection;
            }
        }
    }

    private static Object request(String origin, String path, String method, JSONObject body,
                                  Map<String,String> headers, boolean preview) throws Exception {
        return request(origin, path, method, body, headers, preview, 20000);
    }

    private static Object request(String origin, String path, String method, JSONObject body,
                                  Map<String,String> headers, boolean preview, int readTimeout) throws Exception {
        long started = android.os.SystemClock.elapsedRealtime();
        if (!path.startsWith("/") || path.startsWith("//")) throw new java.io.IOException("Invalid media server path.");
        HttpURLConnection connection = ServerAddress.open(origin, path, preview);
        try {
            PlaybackRequest.track(connection);
            connection.setConnectTimeout(6000);
            connection.setReadTimeout(readTimeout);
            connection.setRequestMethod(method);
            connection.setRequestProperty("Accept", "application/json");
            for (Map.Entry<String,String> header : headers.entrySet()) connection.setRequestProperty(header.getKey(), header.getValue());
            if (body != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                try (java.io.OutputStream out = connection.getOutputStream()) {
                    out.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }
            }
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) throw new Rejected(status);
            try (InputStream stream = connection.getInputStream(); ByteArrayOutputStream response = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                for (int n; (n = stream.read(buffer)) != -1;) {
                    if (response.size() + n > 16 * 1024 * 1024) throw new java.io.IOException("Media metadata response is too large.");
                    response.write(buffer, 0, n);
                }
                String value = new String(response.toByteArray(), StandardCharsets.UTF_8).trim();
                if (headers.containsKey("X-Plex-Product") && value.startsWith("<")) return plexXml(value, path);
                return value.startsWith("[") ? new JSONArray(value) : value.isEmpty() ? new JSONObject() : new JSONObject(value);
            }
        } finally {
            connection.disconnect();
            String stage = path.startsWith("/api/v2/pins") ? "authentication" :
                path.startsWith("/api/v2/resources") ? "server_discovery" :
                path.equals("/library/sections") || path.startsWith("/UserViews") ? "library_discovery" : "provider_request";
            timing(stage, started);
        }
    }

    private static Object plexXml(String value, String path) throws Exception {
        org.xmlpull.v1.XmlPullParser xml = android.util.Xml.newPullParser();
        xml.setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_DOCDECL, false);
        xml.setInput(new java.io.StringReader(value));
        java.util.ArrayDeque<JSONObject> parents = new java.util.ArrayDeque<>();
        JSONObject document = new JSONObject();
        parents.push(document);
        for (int event = xml.nextToken(); event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT; event = xml.nextToken()) {
            if (event == org.xmlpull.v1.XmlPullParser.DOCDECL)
                throw new java.io.IOException("Unexpected declaration in Plex response.");
            if (event == org.xmlpull.v1.XmlPullParser.END_TAG) { parents.pop(); continue; }
            if (event != org.xmlpull.v1.XmlPullParser.START_TAG) continue;
            if (parents.size() > 32) throw new java.io.IOException("Plex response is nested too deeply.");
            String tag = xml.getName();
            JSONObject parent = parents.peek();
            JSONObject child = new JSONObject();
            for (int index = 0; index < xml.getAttributeCount(); index++) {
                String key = xml.getAttributeName(index);
                String attribute = xml.getAttributeValue(index);
                if (key.equals("local") || key.equals("relay") || key.equals("httpsRequired"))
                    child.put(key, attribute.equals("1") || attribute.equalsIgnoreCase("true"));
                else child.put(key, attribute);
            }
            if (parents.size() == 1) {
                boolean switchUser = path.matches("/api/home/users/[0-9]{1,20}/switch(?:[?].*)?") &&
                    tag.equalsIgnoreCase("user");
                if (!tag.equals("MediaContainer") && !switchUser)
                    throw new java.io.IOException("Unexpected Plex response format.");
                if (switchUser) tag = "user";
                parent.put(tag, child);
            } else {
                String key = tag.equals("Connection") ? "connections" :
                    tag.equals("Video") || tag.equals("Track") || tag.equals("Playlist") ||
                    tag.equals("Directory") && !path.equals("/library/sections") ? "Metadata" : tag;
                JSONArray rows = parent.optJSONArray(key);
                if (rows == null) { rows = new JSONArray(); parent.put(key, rows); }
                rows.put(child);
            }
            parents.push(child);
        }
        return path.startsWith("/api/v2/resources") ? array(document.optJSONObject("MediaContainer"), "Device") : document;
    }

    JSONObject get(String path) throws Exception { return send(path, "GET", null); }
    JSONObject send(String path, String method, JSONObject body) throws Exception {
        return (JSONObject)request(origin, path, method, body, headers(kind, device, token), preview);
    }

    static JSONObject plexPin(String device, String fixture, boolean strong) throws Exception {
        return (JSONObject)request(plexOrigin(PLEX_ACCOUNT, fixture), "/api/v2/pins?strong=" + strong, "POST", null,
            headers("plex", device, ""), BuildConfig.DEBUG);
    }

    static String plexClaim(String device, long pin, String fixture) throws Exception {
        JSONObject result = (JSONObject)request(plexOrigin(PLEX_ACCOUNT, fixture), "/api/v2/pins/" + pin, "GET", null,
            headers("plex", device, ""), BuildConfig.DEBUG);
        return field(result, "authToken");
    }

    static void verifyPlexAccount(String device, String account, String fixture) throws Exception {
        Object result = request(plexOrigin(PLEX_ACCOUNT, fixture), "/api/v2/user", "GET", null,
            headers("plex", device, account), BuildConfig.DEBUG);
        if (!(result instanceof JSONObject) || field((JSONObject)result, "id").isEmpty())
            throw new IllegalStateException("Plex did not return a valid account profile.");
    }

    record PlexHomeMember(String id, String title, boolean protectedPin, boolean managed, String photo) {}

    static List<PlexHomeMember> plexHomeMembers(String device, String account, String fixture) throws Exception {
        Object response = request(plexOrigin(PLEX_ACCOUNT, fixture), "/api/home/users", "GET", null,
            headers("plex", device, account), BuildConfig.DEBUG);
        JSONArray rows;
        if (response instanceof JSONArray list) rows = list;
        else {
            JSONObject root = (JSONObject)response;
            rows = array(root.optJSONObject("MediaContainer"), "User");
            if (rows.length() == 0) rows = array(root, "users");
        }
        List<PlexHomeMember> members = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < rows.length() && members.size() < 64; i++) {
            JSONObject row = rows.optJSONObject(i);
            String id = field(row, "id"), title = field(row, "title").strip();
            if (!id.matches("[0-9]{1,20}") || title.isEmpty() || !seen.add(id)) continue;
            members.add(new PlexHomeMember(id, title,
                plexFlag(row, "protected"), plexFlag(row, "restricted"), safePlexProfilePhoto(field(row, "thumb"))));
        }
        return members;
    }

    private static boolean plexFlag(JSONObject row, String key) {
        String value = field(row, key);
        return "1".equals(value) || "true".equalsIgnoreCase(value);
    }

    static String plexHomeIdentity(String device, String account, String fixture) throws Exception {
        JSONObject user = (JSONObject)request(plexOrigin(PLEX_ACCOUNT, fixture), "/api/v2/user", "GET", null,
            headers("plex", device, account), BuildConfig.DEBUG);
        String id = field(user, "id");
        if (!id.matches("[0-9]{1,20}")) throw new IllegalStateException("Plex did not identify the active profile.");
        return id;
    }

    static String switchPlexHome(String device, String account, PlexHomeMember member, String pin, String fixture) throws Exception {
        if (!member.id().matches("[0-9]{1,20}") ||
            (member.protectedPin() && !pin.matches("[0-9]{4}")) ||
            (!member.protectedPin() && !pin.isEmpty())) throw new IllegalArgumentException("Enter the four-digit Plex Home PIN.");
        String path = "/api/home/users/" + member.id() + "/switch" + (pin.isEmpty() ? "" : "?pin=" + encode(pin));
        JSONObject response = (JSONObject)request(plexOrigin(PLEX_ACCOUNT, fixture), path, "POST", null,
            headers("plex", device, account), BuildConfig.DEBUG);
        JSONObject user = response.optJSONObject("user");
        if (user == null) user = response;
        String token = field(user, "authenticationToken");
        if (token.isEmpty()) token = field(user, "authToken");
        if (token.isEmpty() || !member.id().equals(plexHomeIdentity(device, token, fixture)))
            throw new IllegalStateException("Plex did not authorise the selected profile.");
        return token;
    }
    static JSONArray plexServers(String device, String account, String fixture) throws Exception {
        Object response = request(plexOrigin(PLEX_RESOURCES, fixture), "/api/v2/resources?includeHttps=1&includeRelay=1&includeIPv6=1",
            "GET", null, headers("plex", device, account), BuildConfig.DEBUG);
        if (response instanceof JSONArray) return (JSONArray)response;
        JSONObject root = (JSONObject)response;
        return array(root.optJSONObject("MediaContainer"), "Device");
    }

    private static String plexOrigin(String production, String fixture) {
        return BuildConfig.DEBUG && fixture != null && fixture.matches("http://127\\.0\\.0\\.1:3847[0-9]") ? fixture : production;
    }

    private static final class EmptyPlexLibraries extends IllegalStateException {
        EmptyPlexLibraries() { super("Plex linked the account but returned no movie or TV libraries. Check library access for this account."); }
    }

    static final class Connected {
        final DirectProvider provider;
        final JSONArray libraries;
        Connected(DirectProvider provider, JSONArray libraries) {
            this.provider = provider;
            this.libraries = libraries;
        }
    }

    static Connected plexConnect(JSONObject server, String device, String fixture, boolean allowLocalHttp) throws Exception {
        return plexConnect(server, device, fixture, allowLocalHttp, "");
    }

    static Connected plexConnect(JSONObject server, String device, String fixture, boolean allowLocalHttp,
            String excludedOrigin) throws Exception {
        return plexConnect(server, device, fixture, allowLocalHttp, excludedOrigin, false);
    }

    static Connected plexConnect(JSONObject server, String device, String fixture, boolean allowLocalHttp,
            String excludedOrigin, boolean waitForPreferredRoute) throws Exception {
        String access = field(server, "accessToken");
        if (access.isEmpty()) throw new IllegalStateException("Plex did not grant access to this server.");
        JSONArray connections = array(server, "connections");
        List<JSONObject> choices = new ArrayList<>();
        for (int i = 0; i < connections.length(); i++) {
            JSONObject connection = connections.optJSONObject(i);
            if (connection != null) choices.add(connection);
        }
        Map<String,Integer> endpoints = new LinkedHashMap<>();
        java.util.concurrent.ExecutorService workers = java.util.concurrent.Executors.newFixedThreadPool(4);
        java.util.concurrent.CompletionService<Connected> probes =
            new java.util.concurrent.ExecutorCompletionService<>(workers);
        int submitted = 0;
        java.util.Map<java.util.concurrent.Future<Connected>,Integer> priorities = new java.util.HashMap<>();
        int[] waiting = new int[4];
        long started = android.os.SystemClock.elapsedRealtime();
        try {
            int unsupported = 0;
            for (JSONObject connection : choices) {
                String uri = field(connection, "uri");
                if (uri.isEmpty() && connection.optBoolean("local") && field(connection, "protocol").equals("http")) {
                    String address = field(connection, "address");
                    int port = connection.optInt("port");
                    if (ServerAddress.privateAddress(address) && port > 0) uri = "http://" + address + ":" + port;
                }
                boolean preview = fixture != null && plexOrigin(PLEX_ACCOUNT, fixture).equals(uri);
                String origin;
                try { origin = ServerAddress.parse(uri, preview); }
                catch (IllegalArgumentException invalid) { unsupported++; continue; }
                if (!origin.startsWith("https://") && (server.optBoolean("httpsRequired") ||
                    !preview && (!allowLocalHttp || !connection.optBoolean("local") || connection.optBoolean("relay")))) continue;
                addPlexEndpoint(endpoints, origin, connectionPriority(connection));
            }
            // A server can advertise a plex.direct hostname even when the TV cannot resolve it.
            // Check the advertised LAN address separately, verifying server identity before using the token.
            if (allowLocalHttp && !server.optBoolean("httpsRequired")) for (JSONObject connection : choices) {
                if (!connection.optBoolean("local") || connection.optBoolean("relay")) continue;
                String origin = localPlexOrigin(connection);
                if (origin == null) continue;
                addPlexEndpoint(endpoints, origin, 1);
            }
            endpoints.remove(excludedOrigin);
            List<Map.Entry<String,Integer>> routes = new ArrayList<>(endpoints.entrySet());
            // Start one candidate from each route class before trying additional addresses in that class.
            List<Map.Entry<String,Integer>> attempts = new ArrayList<>();
            for (int rank = 0; rank < waiting.length; rank++) {
                for (Map.Entry<String,Integer> entry : routes) if (entry.getValue() == rank) {
                    attempts.add(entry);
                    break;
                }
            }
            for (Map.Entry<String,Integer> entry : routes) if (!attempts.contains(entry)) attempts.add(entry);
            for (Map.Entry<String,Integer> entry : attempts) {
                if (submitted >= 16) break;
                int priority = entry.getValue();
                priorities.put(probes.submit(() -> {
                    if (priority > 0) Thread.sleep(priority * 350L);
                    return plexProbe(server, device, entry.getKey(), fixture, priority);
                }), priority);
                waiting[priority]++;
                submitted++;
            }
            plexDiagnostic("plex_candidates=" + submitted + " unsupported=" + unsupported);
            Rejected denied = null;
            Connected preferred = null;
            int bestPriority = waiting.length;
            long preferUntil = Long.MAX_VALUE;
            boolean emptyLibraries = false;
            boolean tls = false, dns = false;
            java.util.Set<String> failures = new java.util.LinkedHashSet<>();
            for (int i = 0; i < submitted; i++) {
                long remaining = Math.min(started + 15000, preferUntil) - android.os.SystemClock.elapsedRealtime();
                if (remaining <= 0) break;
                java.util.concurrent.Future<Connected> result = probes.poll(remaining, java.util.concurrent.TimeUnit.MILLISECONDS);
                if (result == null) break;
                int priority = priorities.get(result);
                waiting[priority]--;
                try {
                    Connected connected = result.get();
                    if (priority < bestPriority) {
                        if (preferred == null && !waitForPreferredRoute) preferUntil = android.os.SystemClock.elapsedRealtime() + 500;
                        preferred = connected;
                        bestPriority = priority;
                    }
                }
                catch (java.util.concurrent.ExecutionException failure) {
                    Throwable cause = failure.getCause();
                    failures.add(plexFailure(cause));
                    plexDiagnostic("plex_probe_failure=" + cause.getClass().getSimpleName() +
                        (cause instanceof Rejected ? " http=" + ((Rejected)cause).status : ""));
                    emptyLibraries |= cause instanceof EmptyPlexLibraries;
                    tls |= cause instanceof javax.net.ssl.SSLException;
                    dns |= cause instanceof java.net.UnknownHostException;
                    if (cause instanceof Rejected && (((Rejected)cause).status == 401 || ((Rejected)cause).status == 403))
                        denied = (Rejected)cause;
                }
                boolean betterOutstanding = false;
                for (int rank = 0; rank < bestPriority; rank++) betterOutstanding |= waiting[rank] > 0;
                if (preferred != null && !betterOutstanding) return preferred;
            }
            if (preferred != null) return preferred;
            if (emptyLibraries) throw new EmptyPlexLibraries();
            if (denied != null) throw new IllegalStateException(denied.status == 401
                ? "This Plex server rejected its access token. Reconnect to Plex for fresh credentials."
                : "This Plex server denied library access. Check that its libraries are shared with this account.");
            if (submitted == 0) throw new IllegalStateException("Plex supplied no supported server addresses. Try entering the address manually.");
            if (tls) throw new IllegalStateException("A Plex HTTPS connection failed certificate verification. Check the TV date or try another server address.");
            if (dns) throw new IllegalStateException("The TV could not resolve a Plex server address. Try entering the server address manually.");
            if (!failures.isEmpty()) throw new IllegalStateException("Plex connection failed (" +
                android.text.TextUtils.join(", ", failures).replace('_', ' ') + "). See connection diagnostics.");
        } finally {
            workers.shutdownNow();
            timing("plex_connection", started);
        }
        throw new IllegalStateException("The TV could not reach the Plex server. Check that it is online, or enter its address manually.");
    }

    private static void addPlexEndpoint(Map<String,Integer> endpoints, String origin, int priority) {
        Integer existing = endpoints.get(origin);
        if (existing == null || priority < existing) endpoints.put(origin, priority);
    }

    private static String localPlexOrigin(JSONObject endpoint) {
        String address = field(endpoint, "address").toLowerCase(Locale.ROOT);
        int port = endpoint.optInt("port");
        try {
            URI advertised = new URI(field(endpoint, "uri"));
            String host = advertised.getHost();
            if (port == 0) port = advertised.getPort();
            if (host != null && address.isEmpty()) address = host.toLowerCase(Locale.ROOT);
            if (host != null && !ServerAddress.privateAddress(address)) {
                java.util.regex.Matcher alias = java.util.regex.Pattern.compile(
                    "^([0-9]{1,3}(?:-[0-9]{1,3}){3})[.][a-z0-9-]+[.]plex[.]direct$",
                    java.util.regex.Pattern.CASE_INSENSITIVE).matcher(host);
                if (alias.matches()) address = alias.group(1).replace('-', '.');
            }
        } catch (java.net.URISyntaxException ignored) { }
        if (address.contains(":") && !address.startsWith("[")) address = "[" + address + "]";
        return ServerAddress.privateAddress(address) && port > 0 && port <= 65535
            ? "http://" + address + ":" + port : null;
    }

    private static String plexFailure(Throwable failure) {
        if (failure instanceof Rejected) return "http_" + ((Rejected)failure).status;
        if (failure instanceof java.net.UnknownHostException) return "dns_failure";
        if (failure instanceof java.net.SocketTimeoutException) return "timeout";
        if (failure instanceof java.net.ConnectException) return "tcp_connection_failed";
        if (failure instanceof javax.net.ssl.SSLException) return "tls_failure";
        if (failure instanceof PlexIdentityMismatch) return "wrong_server_identity";
        if (failure instanceof EmptyPlexLibraries) return "no_libraries";
        return "invalid_response";
    }

    private static final class PlexIdentityMismatch extends IllegalStateException {
        PlexIdentityMismatch() { super("That address did not identify itself as the selected Plex server."); }
    }

    private static Connected plexProbe(JSONObject server, String device, String origin, String fixture, int rank) throws Exception {
        long started = android.os.SystemClock.elapsedRealtime();
        String result = "ok";
        try {
            return plexConnectAt(server, device, origin, fixture);
        } catch (Exception failure) {
            result = plexFailure(failure);
            throw failure;
        } finally {
            URI uri = URI.create(origin);
            String host = uri.getHost();
            if (host.endsWith(".plex.direct")) host = "*.plex.direct";
            else host = "host-" + Integer.toHexString(host.hashCode());
            plexDiagnostic("plex_endpoint=" + uri.getScheme() + "://" + host + ":" + uri.getPort() +
                " rank=" + rank + " result=" + result + " ms=" + (android.os.SystemClock.elapsedRealtime() - started));
        }
    }

    static Connected plexConnectAt(JSONObject server, String device, String input, String fixture) throws Exception {
        boolean preview = fixture != null && plexOrigin(PLEX_ACCOUNT, fixture).equals(input.trim());
        String origin = ServerAddress.parse(input, preview);
        if (server.optBoolean("httpsRequired") && !origin.startsWith("https://"))
            throw new IllegalStateException("This Plex server requires its HTTPS address.");
        String expected = field(server, "clientIdentifier");
        if (expected.isEmpty()) throw new IllegalStateException("Plex did not identify this server. Link your account again.");
        String actual;
        try {
            actual = plexIdentity(origin, "/identity", device, "", preview);
        } catch (Rejected status) {
            if (!origin.startsWith("https://") || (status.status != 401 && status.status != 403 && status.status != 404)) throw status;
            actual = plexIdentity(origin, "/", device, field(server, "accessToken"), preview);
        }
        if (!expected.equals(actual)) throw new PlexIdentityMismatch();
        plexDiagnostic("plex_stage=server_identity result=ok");
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        return plexLibraries(server, device, origin, preview);
    }

    private static String plexIdentity(String origin, String path, String device, String token, boolean preview) throws Exception {
        Object response = request(origin, path, "GET", null, headers("plex", device, token), preview, 3500);
        if (!(response instanceof JSONObject)) throw new PlexIdentityMismatch();
        return field(((JSONObject)response).optJSONObject("MediaContainer"), "machineIdentifier");
    }

    private static Connected plexLibraries(JSONObject server, String device, String origin, boolean preview) throws Exception {
        String access = field(server, "accessToken");
        if (access.isEmpty()) throw new IllegalStateException("Plex did not grant access to this server.");
        DirectProvider provider = new DirectProvider("plex", origin, field(server, "name"),
            field(server, "clientIdentifier"), device, access, preview);
        provider.plexRoute = plexRouteForOrigin(server, origin, preview);
        JSONArray libraries = provider.libraries(8000);
        if (libraries.length() == 0)
            throw new EmptyPlexLibraries();
        plexDiagnostic("plex_stage=library_access result=ok");
        return new Connected(provider, libraries);
    }

    private static final java.util.ArrayDeque<String> PLEX_DIAGNOSTICS = new java.util.ArrayDeque<>();

    static synchronized void plexDiagnostic(String event) {
        if (PLEX_DIAGNOSTICS.size() == 20) PLEX_DIAGNOSTICS.removeFirst();
        PLEX_DIAGNOSTICS.addLast(event);
        android.util.Log.i("JellyCastSetup", event);
    }

    static synchronized void clearPlexDiagnostics() { PLEX_DIAGNOSTICS.clear(); }

    static synchronized String plexDiagnostics() {
        return android.text.TextUtils.join("\n", PLEX_DIAGNOSTICS);
    }

    static void timing(String stage, long started) {
        android.util.Log.i("JellyCastSetup", stage + "_ms=" + (android.os.SystemClock.elapsedRealtime() - started));
    }

    static String plexRouteClass(JSONObject row) {
        if (row == null) return "Unknown connection type";
        if (row.optBoolean("relay")) return "Plex Relay";
        if (!row.has("local")) return "Unknown connection type";
        return row.optBoolean("local") ? "Plex local direct" : "Plex remote direct";
    }

    static String plexRouteForOrigin(JSONObject server, String origin, boolean preview) {
        JSONArray rows = array(server, "connections");
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null) continue;
            try {
                if (origin.equals(ServerAddress.parse(field(row, "uri"), preview))) return plexRouteClass(row);
            } catch (IllegalArgumentException invalid) { /* An invalid advertisement cannot be selected. */ }
            if (row.optBoolean("local") && !row.optBoolean("relay") && origin.equals(localPlexOrigin(row)))
                return "Plex local direct";
        }
        return "Plex custom connection";
    }

    void restorePlexRoute(String route) {
        if ("Plex local direct".equals(route) || "Plex remote direct".equals(route) ||
                "Plex Relay".equals(route) || "Plex custom connection".equals(route)) plexRoute = route;
    }

    private static int connectionPriority(JSONObject row) {
        if (row.optBoolean("relay")) return 3;
        if (field(row, "uri").toLowerCase(Locale.ROOT).startsWith("https:")) return row.optBoolean("local") ? 0 : 2;
        return 1;
    }

    static JSONArray discoverJellyfin() throws Exception {
        JSONArray results = new JSONArray();
        byte[] message = "Who is JellyfinServer?".getBytes(StandardCharsets.UTF_8);
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setBroadcast(true);
            socket.send(new DatagramPacket(message, message.length, InetAddress.getByName("255.255.255.255"), 7359));
            long end = System.nanoTime() + 1500000000L;
            Map<String,JSONObject> found = new LinkedHashMap<>();
            while (System.nanoTime() < end) {
                socket.setSoTimeout((int)Math.max(1, (end - System.nanoTime()) / 1000000));
                DatagramPacket packet = new DatagramPacket(new byte[4096], 4096);
                try { socket.receive(packet); }
                catch (java.net.SocketTimeoutException done) { break; }
                try {
                    JSONObject row = new JSONObject(new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8));
                    String address = ServerAddress.parse(field(row, "Address"), false);
                    URI uri = new URI(address);
                    if (!packet.getAddress().getHostAddress().equals(uri.getHost())) continue;
                    if (!found.containsKey(address)) found.put(address, json("address", address, "name", row.optString("Name", "Jellyfin")));
                } catch (IllegalArgumentException | org.json.JSONException ignored) { }
            }
            for (JSONObject row : found.values()) results.put(row);
        }
        return results;
    }

    void verifyJellyfinProfile() throws Exception {
        if (plex()) throw new IllegalStateException("A Jellyfin account is required.");
        JSONObject account;
        try { account = get("/Users/Me"); }
        catch (Rejected rejected) {
            if (rejected.status == 401 || rejected.status == 403)
                throw new IllegalStateException("This Jellyfin sign-in has expired. Sign in again to switch accounts.");
            throw rejected;
        }
        String identity = field(account, "Id");
        if (!validId(identity) || !identity.replace("-", "").equalsIgnoreCase(user.replace("-", "")))
            throw new IllegalStateException("Jellyfin did not identify the selected account.");
        String name = field(account, "Name").strip();
        if (!name.isEmpty()) jellyfinProfileName = name;
    }
    DirectProvider jellyfinLogin(String username, String password) throws Exception {
        return authenticated(send("/Users/AuthenticateByName", "POST", json("Username", username, "Pw", password)));
    }
    JSONObject quickConnect() throws Exception {
        try { return send("/QuickConnect/Initiate", "POST", new JSONObject()); }
        catch (Rejected error) {
            if (error.status != 405) throw error;
            return get("/QuickConnect/Initiate");
        }
    }
    boolean quickReady(String secret) throws Exception {
        return get("/QuickConnect/Connect?secret=" + encode(secret)).optBoolean("Authenticated");
    }
    DirectProvider quickLogin(String secret) throws Exception {
        return authenticated(send("/Users/AuthenticateWithQuickConnect", "POST", json("Secret", secret)));
    }
    private DirectProvider authenticated(JSONObject data) throws Exception {
        String access = field(data, "AccessToken");
        JSONObject viewer = data.optJSONObject("User");
        String id = field(viewer, "Id");
        if (access.isEmpty() || !id.matches("[a-fA-F0-9-]{32,36}")) throw new IllegalStateException("Jellyfin sign-in returned an incomplete account.");
        String serverName = field(get("/System/Info/Public"), "ServerName");
        DirectProvider authenticated = new DirectProvider(kind, origin, serverName.isEmpty() ? "Jellyfin" : serverName,
            id, device, access, preview);
        authenticated.jellyfinProfileName = field(viewer, "Name").strip();
        return authenticated;
    }

    JSONArray libraries() throws Exception {
        return libraries(20000);
    }

    private JSONArray libraries(int readTimeout) throws Exception {
        JSONArray source = plex() ? array(((JSONObject)request(origin, "/library/sections", "GET", null,
            headers(kind, device, token), preview, readTimeout)).optJSONObject("MediaContainer"), "Directory") :
            array(get("/UserViews?userId=" + encode(user)), "Items");
        JSONArray result = new JSONArray();
        for (int i = 0; i < source.length(); i++) {
            JSONObject row = source.getJSONObject(i);
            String type = field(row, plex() ? "type" : "CollectionType");
            boolean television = type.equals(plex() ? "show" : "tvshows");
            if (!television && !type.equals(plex() ? "movie" : "movies")) continue;
            String id = field(row, plex() ? "key" : "Id");
            if (!validId(id)) continue;
            result.put(json("id", id, "name", field(row, plex() ? "title" : "Name"), "tv", television));
        }
        return result;
    }

    private boolean validId(String id) { return id.matches(plex() ? "[0-9]{1,20}" : "[a-fA-F0-9-]{32,36}"); }

    private interface Row { void accept(JSONObject row) throws Exception; }
    private void pages(String path, boolean plex, Row accept) throws Exception {
        pages(path, plex, accept, null, "");
    }

    private JSONObject cataloguePage(String path) throws Exception {
        try {
            return get(path);
        } catch (Rejected failure) {
            if (failure.status != 502 && failure.status != 503 && failure.status != 504) throw failure;
        } catch (java.net.SocketTimeoutException temporary) {
            // One retry is safe for this read-only metadata request.
        }
        Thread.sleep(250);
        return get(path);
    }

    private void pages(String path, boolean plex, Row accept, Progress progress, String stage) throws Exception {
        pages(path, plex, accept, progress, stage, PAGE_SIZE);
    }

    private void pages(String path, boolean plex, Row accept, Progress progress, String stage, int pageSize) throws Exception {
        for (int offset = 0; offset < MAX_ITEMS; ) {
            String separator = path.contains("?") ? "&" : "?";
            String paging = plex ? "X-Plex-Container-Start=" + offset + "&X-Plex-Container-Size=" + pageSize :
                "startIndex=" + offset + "&limit=" + pageSize;
            JSONObject data = cataloguePage(path + separator + paging);
            JSONObject container = plex ? data.optJSONObject("MediaContainer") : data;
            if (container == null) throw new org.json.JSONException("Missing media catalogue.");
            JSONArray rows = array(container, plex ? "Metadata" : "Items");
            int total = container.optInt(plex ? "totalSize" : "TotalRecordCount", -1);
            if (rows.length() == 0 && total > offset)
                throw new IllegalStateException("The media server stopped partway through the catalogue. Saved schedules were kept.");
            if (rows.length() > MAX_ITEMS - offset)
                throw new IllegalStateException("The selected library exceeds the catalogue limit.");
            for (int i = 0; i < rows.length(); i++) accept.accept(rows.getJSONObject(i));
            offset += rows.length();
            if (progress != null)
                progress.update(total > 0 ? stage : stage + " · " + offset + " retrieved", offset, Math.max(0,total));
            if (total >= 0 ? offset >= total : rows.length() < pageSize) return;
        }
        throw new IllegalStateException("The selected library exceeds the catalogue limit.");
    }

    private String jellyfinItems(String id, String type) {
        return "/Items?userId=" + encode(user) + "&parentId=" + encode(id) + "&recursive=true&includeItemTypes=" + type +
            "&fields=Genres,Studios,ProductionLocations,DateCreated,Overview,Tags" + (type.equals("Movie") ? ",MediaStreams" : "") + (type.equals("Movie") && !BuildConfig.TRENDING_ORIGIN.isEmpty()
                ? ",ProviderIds" : "") + "&sortBy=SortName,Id&enableUserData=false";
    }

    interface Progress {
        void update(String stage, int completed, int total);
        default void phase(int index, String message) { update(message, 0, 0); }
    }

    Snapshot scan(JSONArray libraries, boolean playlists, boolean collections, Progress progress) throws Exception {
        Map<String,DirectSchedule.Item> items = new LinkedHashMap<>();
        JSONObject libraryCounts = new JSONObject();
        List<String> sections = new ArrayList<>();
        // Serial Jellyfin scans avoid competing metadata queries on the same server.
        if (!plex() || libraries.length() <= 1) {
            for (int index = 0; index < libraries.length(); index++) {
                JSONObject library = libraries.getJSONObject(index);
                String id = libraryId(library);
                sections.add(id);
                mergeLibrary(items, libraryCounts, id,
                    scanLibrary(library, id, index + 1, libraries.length(), progress));
            }
        } else {
            java.util.concurrent.ExecutorService workers = java.util.concurrent.Executors.newFixedThreadPool(2);
            try {
                for (int start = 0; start < libraries.length(); start += 2) {
                    List<java.util.concurrent.Future<List<DirectSchedule.Item>>> batch = new ArrayList<>();
                    for (int index = start; index < Math.min(start + 2, libraries.length()); index++) {
                        JSONObject library = libraries.getJSONObject(index);
                        String id = libraryId(library);
                        sections.add(id);
                        int number = index + 1;
                        batch.add(workers.submit(() -> scanLibrary(library, id, number, libraries.length(), progress)));
                    }
                    for (int index = 0; index < batch.size(); index++) {
                        List<DirectSchedule.Item> scanned;
                        try { scanned = batch.get(index).get(); }
                        catch (java.util.concurrent.ExecutionException error) {
                            if (error.getCause() instanceof Exception) throw (Exception)error.getCause();
                            throw error;
                        }
                        mergeLibrary(items, libraryCounts, sections.get(start + index), scanned);
                    }
                }
            } finally { workers.shutdownNow(); }
        }
        if (!playlists && !collections) return new Snapshot(new ArrayList<>(items.values()), new ArrayList<>(), libraryCounts);
        progress.update("Finding playlists and collections", 0, 0);
        List<DirectSchedule.Group> groups = new ArrayList<>();
        Map<String,List<DirectSchedule.Item>> shows = new java.util.HashMap<>();
        for (DirectSchedule.Item item : items.values()) if (item.tv()) {
            List<DirectSchedule.Item> episodes = shows.get(item.series);
            if (episodes == null) {
                episodes = new ArrayList<>();
                shows.put(item.series, episodes);
            }
            episodes.add(item);
        }
        if (plex()) {
            if (playlists) try {
                pages("/playlists?playlistType=video", true, row -> {
                    String id = field(row, "ratingKey");
                    if (validId(id) && "video".equals(field(row, "playlistType")))
                        addGroup(groups, items, shows, id, field(row, "title"), "Playlist", "/playlists/" + id + "/items");
                });
            } catch (Rejected error) { if (error.status != 404 && error.status != 403) throw error; }
            if (collections) for (String section : sections) {
                try {
                    pages("/library/sections/" + section + "/collections", true, row -> {
                        String id = field(row, "ratingKey");
                        if (validId(id)) addGroup(groups, items, shows, id, field(row, "title"), "Collection",
                            "/library/metadata/" + id + "/children");
                    });
                } catch (Rejected error) { if (error.status != 404 && error.status != 403) throw error; }
            }
        } else {
            try {
                pages("/Items?userId=" + encode(user) + "&recursive=true&includeItemTypes=" +
                    (playlists && collections ? "Playlist,BoxSet" : playlists ? "Playlist" : "BoxSet"), false, row -> {
                    String id = field(row, "Id");
                    if (!validId(id)) return;
                    boolean playlist = "Playlist".equals(field(row, "Type"));
                    if (playlist ? !playlists : !collections) return;
                    addGroup(groups, items, shows, id, field(row, "Name"), playlist ? "Playlist" : "Collection",
                        playlist ? "/Playlists/" + id + "/Items?userId=" + encode(user) :
                            jellyfinItems(id, "Movie,Episode"));
                });
            } catch (Rejected error) { if (error.status != 404 && error.status != 403) throw error; }
        }
        return new Snapshot(new ArrayList<>(items.values()), groups, libraryCounts);
    }

    private void mergeLibrary(Map<String,DirectSchedule.Item> items, JSONObject libraryCounts,
                              String id, List<DirectSchedule.Item> scanned) throws Exception {
        libraryCounts.put(id, scanned.size());
        for (DirectSchedule.Item item : scanned) {
            DirectSchedule.Item previous = items.putIfAbsent(item.id, item);
            if (previous != null) previous.libraryIds.addAll(item.libraryIds);
        }
    }

    private String libraryId(JSONObject library) throws Exception {
        String id = library.getString("id");
        if (!validId(id)) throw new IllegalArgumentException("Invalid media library.");
        return id;
    }

    private List<DirectSchedule.Item> scanLibrary(JSONObject library, String id, int number, int total, Progress progress) throws Exception {
        boolean tv = library.optBoolean("tv");
        String location = "Library " + number + " of " + total + " · " + library.optString("name");
        progress.update(location, 0, 0);
        Map<String,JSONObject> series = new LinkedHashMap<>();
        String section = "/library/sections/" + id + "/all?type=";
        if (tv) pages(plex() ? section + "2" : jellyfinItems(id, "Series"), plex(),
            row -> series.put(field(row, plex() ? "ratingKey" : "Id"), row), progress, "Series · " + location);
        if (tv) progress.update("Reading episodes · " + location, 0, 0);
        List<DirectSchedule.Item> items = new ArrayList<>();
        pages(plex() ? section + (tv ? "4" : BuildConfig.TRENDING_ORIGIN.isEmpty() ? "1" : "1&includeGuids=1") : jellyfinItems(id, tv ? "Episode" : "Movie"), plex(), row -> {
            DirectSchedule.Item item = item(row, series);
            if (item != null && item.playable()) {
                item.libraryIds.add(id);
                items.add(item);
            }
        }, progress, (tv ? "Episodes · " : "Films · ") + location, plex() || tv ? PAGE_SIZE : JELLYFIN_FILM_PAGE_SIZE);
        return items;
    }

    JSONArray plexHomeRows() throws Exception {
        JSONArray promoted = plexBrowserRows("/hubs/promoted?count=24", true);
        JSONArray merged = new JSONArray(), other = new JSONArray();
        Map<String, JSONObject> watching = new LinkedHashMap<>();
        for (int i = 0; i < promoted.length(); i++) {
            JSONObject row = promoted.getJSONObject(i);
            String title = row.optString("title");
            if (row.optBoolean("continuing") || title.equalsIgnoreCase("Continue Watching") ||
                title.equalsIgnoreCase("On Deck")) {
                JSONArray items = row.getJSONArray("items");
                for (int j = 0; j < items.length(); j++) addWatching(watching, items.getJSONObject(j));
            } else other.put(row);
        }
        try {
            pages("/library/onDeck", true, item -> addWatching(watching, plexBrowserCard(item)));
        } catch (Exception unavailable) {
            if (Thread.currentThread().isInterrupted()) throw unavailable;
        }
        if (!watching.isEmpty()) merged.put(json("title", "Continue Watching", "continuing", true,
            "items", new JSONArray(orderedWatching(watching))));
        for (int i = 0; i < other.length(); i++) merged.put(other.getJSONObject(i));
        return merged;
    }

    private static void addWatching(Map<String, JSONObject> watching, JSONObject item) {
        if (item == null) return;
        String series = item.optString("seriesId");
        String key = series.isEmpty() ? "item:" + item.optString("itemId") : "series:" + series;
        JSONObject current = watching.get(key);
        boolean partial = item.optLong("resumeMs") > 0;
        if (current == null || partial && current.optLong("resumeMs") == 0 ||
            partial == (current.optLong("resumeMs") > 0) && item.optLong("activityMs") > current.optLong("activityMs"))
            watching.put(key, item);
    }

    private static List<JSONObject> orderedWatching(Map<String, JSONObject> watching) {
        List<JSONObject> items = new ArrayList<>(watching.values());
        items.sort(java.util.Comparator.comparingLong((JSONObject item) -> item.optLong("activityMs")).reversed());
        return items;
    }

    private static final java.util.regex.Pattern WATCH_TIMESTAMP = java.util.regex.Pattern.compile(
        "(\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2})(?:\\.(\\d{1,9}))?(Z|[+-]\\d{2}:\\d{2})");

    private static long watchDate(String value) {
        java.util.regex.Matcher timestamp = WATCH_TIMESTAMP.matcher(value);
        if (!timestamp.matches()) return 0;
        String fraction = timestamp.group(2);
        String millis = fraction == null ? "000" : (fraction + "000").substring(0, 3);
        java.text.SimpleDateFormat format = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", java.util.Locale.ROOT);
        format.setLenient(false);
        try { return format.parse(timestamp.group(1) + "." + millis + timestamp.group(3)).getTime(); }
        catch (java.text.ParseException invalid) { return 0; }
    }

    JSONArray plexLibraryRows(String id) throws Exception {
        if (!validId(id)) throw new Rejected(404);
        return plexBrowserRows("/hubs/sections/" + id + "?count=24", false);
    }

    private JSONArray plexBrowserRows(String path, boolean home) throws Exception {
        JSONObject data = get(path).optJSONObject("MediaContainer");
        if (data == null) throw new org.json.JSONException("Missing Plex shelf data.");
        JSONArray hubs = array(data, "Hub");
        JSONArray result = new JSONArray();
        for (int i = 0; i < hubs.length(); i++) {
            JSONObject hub = hubs.optJSONObject(i);
            if (hub == null || home && !hub.optBoolean("promoted", true)) continue;
            String title = field(hub, "title");
            if (title.isEmpty()) continue;
            JSONArray rows = array(hub, "Metadata");
            String key = field(hub, "hubKey");
            if (rows.length() == 0 && key.matches("/library/metadata/[0-9]+(?:,[0-9]+){0,63}")) {
                try { rows = array(get(key).optJSONObject("MediaContainer"), "Metadata"); }
                catch (Exception ignored) { continue; }
            }
            JSONArray items = new JSONArray();
            for (int j = 0; j < rows.length(); j++) {
                JSONObject card = plexBrowserCard(rows.optJSONObject(j));
                if (card != null) items.put(card);
            }
            if (items.length() > 0) result.put(json("title", title, "items", items,
                "continuing", "home.continue".equals(field(hub, "hubIdentifier")),
                "hubIdentifier", field(hub, "hubIdentifier"),
                "route", browserShelfPath(key) && (hub.optBoolean("more") ||
                    hub.optInt("totalSize") > rows.length()) ? key : "", "offset", rows.length()));
        }
        return result;
    }

    private static boolean browserShelfPath(String path) {
        return path.matches("/(?:hubs/[A-Za-z0-9/_-]+|library/sections/[0-9]+/[A-Za-z0-9/_-]+)" +
            "(?:[?][A-Za-z0-9_=&,:%.-]{1,512})?");
    }

    LibraryPage plexShelfPage(String path, int offset) throws Exception {
        if (!browserShelfPath(path)) throw new Rejected(404);
        int limit = 24;
        String route = path + (path.contains("?") ? "&" : "?") +
            "X-Plex-Container-Start=" + offset + "&X-Plex-Container-Size=" + limit;
        JSONObject container = cataloguePage(route).optJSONObject("MediaContainer");
        JSONArray rows = array(container, "Metadata");
        List<JSONObject> items = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject item = plexBrowserCard(rows.optJSONObject(i));
            if (item != null) items.add(item);
        }
        int position = offset + rows.length();
        int total = container == null ? 0 : container.optInt("totalSize", -1);
        boolean more = rows.length() > 0 && (total >= 0 ? position < total : rows.length() >= limit);
        return new LibraryPage(items, more ? position : -1);
    }

    static final class LibraryPage {
        final List<JSONObject> items;
        final int next;

        LibraryPage(List<JSONObject> items, int next) {
            this.items = items;
            this.next = next;
        }
    }

    record LibrarySort(String key, String label) {}

    List<LibrarySort> librarySorts(String id, boolean television) throws Exception {
        if (!validId(id)) throw new Rejected(404);
        if (!plex()) {
            List<LibrarySort> sorts = new ArrayList<>(List.of(
                new LibrarySort("SortName", "Title"), new LibrarySort("DateCreated", "Date added"),
                new LibrarySort("PremiereDate", "Release date"), new LibrarySort("ProductionYear", "Release year"),
                new LibrarySort("DatePlayed", "Date viewed"), new LibrarySort("PlayCount", "Play count"),
                new LibrarySort("CommunityRating", "Audience rating"), new LibrarySort("CriticRating", "Critic rating"),
                new LibrarySort("OfficialRating", "Age classification"), new LibrarySort("Runtime", "Duration"),
                new LibrarySort("Studio", "Studio"), new LibrarySort("IsFavoriteOrLiked", "Favourite"),
                new LibrarySort("IsPlayed", "Watched status")));
            if (television) {
                sorts.add(new LibrarySort("DateLastContentAdded", "Latest episode added"));
                sorts.add(new LibrarySort("SeriesDatePlayed", "Series last played"));
            } else sorts.add(new LibrarySort("VideoBitRate", "Video bitrate"));
            return List.copyOf(sorts);
        }
        Map<String, LibrarySort> sorts = new java.util.LinkedHashMap<>();
        sorts.put("titleSort", new LibrarySort("titleSort", "Title"));
        String section = "/library/sections/" + id;
        try {
            addPlexLibrarySorts(sorts, get(section + "?includeMeta=1"), television);
        } catch (Rejected unavailable) {
            if (unavailable.status != 404) throw unavailable;
        }
        if (sorts.size() == 1) {
            addPlexLibrarySorts(sorts, get(section + "/all?includeMeta=1&type=" + (television ? "2" : "1") +
                "&X-Plex-Container-Start=0&X-Plex-Container-Size=1"), television);
        }
        return List.copyOf(sorts.values());
    }

    private static void addPlexLibrarySorts(Map<String, LibrarySort> sorts, JSONObject response, boolean television) {
        JSONObject container = response.optJSONObject("MediaContainer");
        JSONObject meta = container == null ? null : container.optJSONObject("Meta");
        JSONArray types = array(meta, "Type");
        if (types.length() == 0) types = array(container, "Type");
        for (int i = 0; i < types.length(); i++) {
            JSONObject type = types.optJSONObject(i);
            if (!(television ? "show" : "movie").equals(field(type, "type"))) continue;
            JSONArray advertised = array(type, "Sort");
            for (int j = 0; j < advertised.length(); j++) {
                JSONObject sort = advertised.optJSONObject(j);
                String key = field(sort, "key").replaceFirst("(?i):(asc|desc)$", "");
                String title = field(sort, "title");
                // Independent page requests cannot preserve a random order.
                if (!title.isBlank() && key.matches("[A-Za-z][A-Za-z0-9.]{0,63}") && !key.equalsIgnoreCase("random"))
                    sorts.putIfAbsent(key, new LibrarySort(key, title));
            }
        }
    }

    LibraryPage browserSortedLibraryPage(String id, boolean television, String query, int offset, int limit,
                                         String sort, boolean descending) throws Exception {
        if (!validId(id)) throw new Rejected(404);
        if (!sort.matches("[A-Za-z][A-Za-z0-9.]{0,63}")) throw new IllegalArgumentException("Invalid sort field");
        if (plex()) return plexLibraryPage(id, television, query, offset, limit, sort + (descending ? ":desc" : ":asc"));
        JSONObject response = cataloguePage("/Items?userId=" + encode(user) + "&recursive=true&parentId=" + id +
            "&includeItemTypes=" + (television ? "Series" : "Movie") + "&sortBy=" + encode(sort) +
            (sort.equals("SortName") ? "" : "%2CSortName") + "&sortOrder=" + (descending ? "Descending" : "Ascending") +
            "&startIndex=" + offset + "&limit=" + limit + "&enableTotalRecordCount=true" +
            (query.isEmpty() ? "" : "&searchTerm=" + encode(query)));
        JSONArray rows = array(response, "Items");
        List<JSONObject> cards = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject item = jellyfinBrowserCard(rows.optJSONObject(i));
            if (item != null) cards.add(item);
        }
        int position = offset + rows.length();
        return new LibraryPage(cards, rows.length() > 0 && position < response.optInt("TotalRecordCount",
            rows.length() >= limit ? Integer.MAX_VALUE : position) ? position : -1);
    }
    LibraryPage plexLibraryPage(String id, boolean television, String query, int offset, int limit, int sort) throws Exception {
        if (!validId(id)) throw new Rejected(404);
        String order = switch (sort) {
            case 1 -> "originallyAvailableAt:desc";
            case 2 -> "addedAt:desc";
            case 3 -> "titleSort:desc";
            default -> "titleSort:asc";
        };
        return plexLibraryPage(id, television, query, offset, limit, order);
    }

    private LibraryPage plexLibraryPage(String id, boolean television, String query, int offset, int limit,
                                        String order) throws Exception {
        String route = "/library/sections/" + id + "/all?type=" + (television ? "2" : "1") +
            "&sort=" + encode(order) + "&X-Plex-Container-Start=" + offset + "&X-Plex-Container-Size=" + limit +
            (query.isEmpty() ? "" : "&title=" + encode(query));
        JSONObject data = cataloguePage(route).optJSONObject("MediaContainer");
        if (data == null) throw new org.json.JSONException("Missing Plex library data.");
        JSONArray rows = array(data, "Metadata");
        List<JSONObject> items = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject item = plexBrowserCard(rows.optJSONObject(i));
            if (item != null) items.add(item);
        }
        int position = offset + rows.length();
        int total = data.optInt("totalSize", -1);
        boolean more = rows.length() > 0 && (total >= 0 ? position < total : rows.length() >= limit);
        return new LibraryPage(items, more ? position : -1);
    }

    LibraryPage browserSearch(String query, int offset, int limit) throws Exception {
        List<JSONObject> cards = new ArrayList<>();
        if (plex()) {
            JSONObject container = get("/hubs/search?query=" + encode(query) + "&limit=" + limit)
                .optJSONObject("MediaContainer");
            JSONArray hubs = array(container, "Hub");
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (int i = 0; i < hubs.length(); i++) {
                JSONObject hub = hubs.optJSONObject(i);
                String type = field(hub, "type");
                if (!"movie".equals(type) && !"show".equals(type) && !"episode".equals(type)) continue;
                JSONArray rows = array(hub, "Metadata");
                for (int row = 0; row < rows.length(); row++) {
                    JSONObject card = plexBrowserCard(rows.optJSONObject(row));
                    if (card != null && seen.add(card.optString("key"))) cards.add(card);
                }
            }
            return new LibraryPage(cards, -1);
        }
        JSONObject response = cataloguePage("/Items?userId=" + encode(user) +
            "&recursive=true&includeItemTypes=Movie,Series,Episode&searchTerm=" + encode(query) +
            "&startIndex=" + offset + "&limit=" + limit + "&enableTotalRecordCount=true");
        JSONArray rows = array(response, "Items");
        for (int i = 0; i < rows.length(); i++) {
            JSONObject card = jellyfinBrowserCard(rows.optJSONObject(i));
            if (card != null) cards.add(card);
        }
        int next = offset + rows.length();
        return new LibraryPage(cards, rows.length() > 0 && next < response.optInt("TotalRecordCount", next) ? next : -1);
    }

    JSONObject plexBrowserProgramme(String id) throws Exception {
        if (!id.matches("[0-9]{1,36}")) throw new Rejected(404);
        JSONArray results = array(get("/library/metadata/" + id).optJSONObject("MediaContainer"), "Metadata");
        JSONObject programme = plexBrowserCard(results.optJSONObject(0));
        if (programme == null || programme.optBoolean("tv") || "collection".equals(programme.optString("mediaType")) || !id.equals(programme.optString("itemId"))) throw new Rejected(404);
        return programme;
    }

    List<JSONObject> plexBrowserEpisodes(String series) throws Exception {
        if (!series.matches("[0-9]{1,36}")) throw new Rejected(404);
        List<JSONObject> episodes = new ArrayList<>();
        pages("/library/metadata/" + series + "/allLeaves", true, row -> {
            JSONObject card = plexBrowserCard(row);
            if (card != null && series.equals(card.optString("seriesId"))) episodes.add(card);
        });
        episodes.sort(java.util.Comparator.comparingInt((JSONObject item) -> item.optInt("season"))
            .thenComparingInt(item -> item.optInt("episode")));
        return episodes;
    }

    private JSONObject plexBrowserCard(JSONObject row) {
        String id = field(row, "ratingKey"), type = field(row, "type"), title = field(row, "title");
        if (!id.matches("[0-9]{1,36}") || title.isEmpty() ||
            !("movie".equals(type) || "show".equals(type) || "episode".equals(type) || "clip".equals(type) || "collection".equals(type))) return null;
        boolean episode = "episode".equals(type);
        String series = episode ? field(row, "grandparentRatingKey") : "";
        long duration = row.optLong("duration");
        int leafCount = row.optInt("leafCount");
        boolean watched = ("show".equals(type) || "season".equals(type)) && leafCount > 0 && row.has("viewedLeafCount")
            ? row.optInt("viewedLeafCount") >= leafCount : row.optInt("viewCount") > 0;
        long offset = row.optLong("viewOffset");
        return json("id", "media/" + id, "key", type + ":" + id, "itemId", id,
            "artId", series.matches("[0-9]{1,36}") ? series : id, "label", title, "title", title,
            "tv", "show".equals(type), "seriesId", series, "seriesTitle", episode ? field(row, "grandparentTitle") : "",
            "seasonArtId", field(row, "parentRatingKey"),
            "summary", field(row, "summary"), "rating", field(row, "contentRating"), "year", row.optInt("year"),
            "airDate", field(row, "originallyAvailableAt"), "watched", watched,
            "resolution", field(array(row, "Media").optJSONObject(0), "videoResolution"),
            "activityMs", row.optLong("lastViewedAt", row.optLong("viewedAt", 0)) * 1000,
            "durationMs", duration, "resumeMs", offset > 0 && (duration <= 0 || offset < duration) ? offset : 0,
            "season", row.optInt("parentIndex", -1), "episode", row.optInt("index", -1), "mediaType", type);
    }

    LibraryPage browserLibraryCollections(String id, int offset, int limit) throws Exception {
        if (!validId(id)) throw new Rejected(404);
        String path = plex() ? "/library/sections/" + id + "/collections?X-Plex-Container-Start=" + offset +
            "&X-Plex-Container-Size=" + limit : "/Items?userId=" + encode(user) +
            "&recursive=true&parentId=" + id + "&includeItemTypes=BoxSet&startIndex=" + offset + "&limit=" + limit;
        JSONObject response = cataloguePage(path);
        JSONObject container = plex() ? response.optJSONObject("MediaContainer") : response;
        if (container == null) throw new org.json.JSONException("Missing collection catalogue.");
        JSONArray rows = array(container, plex() ? "Metadata" : "Items");
        List<JSONObject> items = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            JSONObject card = plex() ? plexBrowserCard(row) : jellyfinBrowserCard(row);
            if (card != null && "collection".equals(card.optString("mediaType"))) items.add(card);
        }
        int position = offset + rows.length();
        int total = container.optInt(plex() ? "totalSize" : "TotalRecordCount", -1);
        boolean more = rows.length() > 0 && (total >= 0 ? position < total : rows.length() >= limit);
        return new LibraryPage(items, more ? position : -1);
    }

    List<JSONObject> jellyfinBrowserEpisodes(String id) throws Exception {
        if (!validId(id)) throw new Rejected(404);
        List<JSONObject> items = new ArrayList<>();
        pages("/Shows/" + id + "/Episodes?userId=" + encode(user) +
            "&fields=Overview&enableUserData=true", false, row -> {
                JSONObject card = jellyfinBrowserCard(row);
                if (card != null && id.equalsIgnoreCase(card.optString("seriesId"))) items.add(card);
            });
        items.sort(java.util.Comparator.comparingInt((JSONObject item) -> item.optInt("season"))
            .thenComparingInt(item -> item.optInt("episode")));
        return items;
    }

    List<JSONObject> jellyfinBrowserCollection(String id) throws Exception {
        if (!validId(id)) throw new Rejected(404);
        List<JSONObject> items = new ArrayList<>();
        pages("/Items?userId=" + encode(user) + "&parentId=" + id + "&fields=Overview&enableUserData=true",
            false, row -> {
                JSONObject card = jellyfinBrowserCard(row);
                if (card != null) items.add(card);
            });
        return items;
    }

    List<JSONObject> plexBrowserCollection(String id) throws Exception {
        if (!validId(id)) throw new Rejected(404);
        List<JSONObject> items = new ArrayList<>();
        pages("/library/metadata/" + id + "/children", true, row -> {
            JSONObject item = plexBrowserCard(row);
            if (item != null && !id.equals(item.optString("itemId"))) items.add(item);
        });
        return items;
    }

    List<JSONObject> jellyfinBrowserResume() throws Exception {
        String query = "?mediaTypes=Video&fields=Overview&enableUserData=true";
        List<JSONObject> result = new ArrayList<>();
        Row accept = row -> {
            JSONObject item = jellyfinBrowserCard(row);
            if (item != null && item.optLong("resumeMs") > 0) result.add(item);
        };
        try { pages("/UserItems/Resume" + query + "&userId=" + encode(user), false, accept); }
        catch (Rejected unavailable) {
            if (unavailable.status != 404) throw unavailable;
            result.clear();
            pages("/Users/" + encode(user) + "/Items/Resume" + query, false, accept);
        }
        return result;
    }

    List<JSONObject> jellyfinContinueWatching(List<JSONObject> resume) throws Exception {
        Map<String, JSONObject> watching = new LinkedHashMap<>();
        for (JSONObject item : resume) addWatching(watching, item);
        try {
            pages("/Shows/NextUp?userId=" + encode(user) + "&fields=Overview&enableUserData=true",
                false, item -> addWatching(watching, jellyfinBrowserCard(item)));
        } catch (Rejected unavailable) {
            if (unavailable.status != 404) throw unavailable;
        }
        return orderedWatching(watching);
    }

    JSONObject jellyfinBrowserProgramme(String id) throws Exception {
        if (!validId(id)) throw new Rejected(404);
        JSONObject item = jellyfinBrowserCard(get("/Items/" + id + "?userId=" + encode(user)));
        if (item == null || !id.equalsIgnoreCase(item.optString("itemId"))) throw new Rejected(404);
        return item;
    }

    private JSONObject jellyfinBrowserCard(JSONObject row) {
        String id = field(row, "Id"), type = field(row, "Type"), title = field(row, "Name");
        if (!validId(id) || title.isEmpty() || !(type.equals("Movie") || type.equals("Episode") || type.equals("Series") || type.equals("BoxSet"))) return null;
        boolean episode = type.equals("Episode");
        String series = episode ? field(row, "SeriesId") : "";
        long duration = row.optLong("RunTimeTicks") / 10000;
        JSONObject userData = row.optJSONObject("UserData");
        long position = userData == null ? 0 : userData.optLong("PlaybackPositionTicks") / 10000;
        return json("id", "media/" + id, "key", type + ":" + id, "itemId", id, "label", title, "title", title,
            "artId", validId(series) ? series : id, "seriesId", series, "seriesTitle", field(row, "SeriesName"),
            "seasonArtId", field(row, "SeasonId"),
            "season", row.optInt("ParentIndexNumber", -1), "episode", row.optInt("IndexNumber", -1),
            "summary", field(row, "Overview"), "rating", field(row, "OfficialRating"), "year", row.optInt("ProductionYear"),
            "airDate", field(row, "PremiereDate").split("T", 2)[0], "watched", userData != null && userData.optBoolean("Played"),
            "favourite", userData != null && userData.optBoolean("IsFavorite"),
            "activityMs", watchDate(field(userData, "LastPlayedDate")),
            "durationMs", duration, "resumeMs", position > 0 && position < duration ? position : 0,
            "tv", type.equals("Series"),
            "mediaType", switch (type) {
                case "Episode" -> "episode";
                case "Series" -> "show";
                case "BoxSet" -> "collection";
                default -> "movie";
            });
    }

    JSONObject browserEpisodeDetails(String series, String id) throws Exception {
        return browserLandingDetails(id, series);
    }

    JSONObject browserLandingDetails(String id, String series) throws Exception {
        if (!validId(id) || !series.isEmpty() && !validId(series)) throw new Rejected(404);
        JSONObject data = browserMetadata(id);
        JSONObject card = plex() ? plexBrowserCard(data) : jellyfinBrowserCard(data);
        if (card == null || !series.isEmpty() && !series.equalsIgnoreCase(card.optString("seriesId"))) throw new Rejected(404);
        JSONArray cast = browserPeople(data);
        boolean hasActors = false;
        for (int i = 0; i < cast.length(); i++)
            hasActors |= "actor".equals(field(cast.optJSONObject(i), "credit"));
        if (!hasActors && !series.isEmpty()) {
            try {
                JSONArray combined = browserPeople(browserMetadata(series));
                for (int i = 0; i < cast.length(); i++) combined.put(cast.getJSONObject(i));
                cast = combined;
            }
            catch (Exception ignored) { }
        }
        List<String> director = new ArrayList<>();
        JSONArray people = array(data, plex() ? "Director" : "People");
        for (int i = 0; i < people.length(); i++) {
            JSONObject person = people.optJSONObject(i);
            if (!plex() && !"Director".equalsIgnoreCase(field(person, "Type"))) continue;
            String name = field(person, plex() ? "tag" : "Name");
            if (!name.isEmpty()) director.add(name);
        }
        List<String> format = new ArrayList<>();
        JSONObject medium = array(data, "Media").optJSONObject(0);
        String resolution = field(medium, "videoResolution");
        if (!resolution.isEmpty()) format.add(resolution);
        String audio = field(medium, "audioCodec");
        if (!audio.isEmpty()) format.add(audio.toUpperCase(Locale.ROOT));
        JSONArray streams = plex() ? array(array(medium, "Part").optJSONObject(0), "Stream") : array(data, "MediaStreams");
        for (int i = 0; i < streams.length(); i++) {
            JSONObject stream = streams.optJSONObject(i);
            String kind = field(stream, "Type");
            String description = field(stream, "DisplayTitle");
            if ("Video".equals(kind) && !description.isEmpty()) format.add(description);
            if ("Audio".equals(kind) && !description.isEmpty() && !format.contains(description)) format.add(description);
            if ("Subtitle".equals(kind) || stream != null && stream.optInt("streamType") == 3) {
                format.add("Subtitles available");
                break;
            }
        }
        double score = data == null ? -1 : data.optDouble("CommunityRating", -1);
        return card.put("cast", cast).put("director", String.join(", ", director))
            .put("genres", genres(data, plex()))
            .put("tomatometerAudience", plex() ? plexAudienceScore(data) : -1)
            .put("reviewScores", plex() ? plexReviewScores(data) : score >= 0 && score <= 10
                ? String.format(Locale.ROOT, "%.1f/10", score) : "")
            .put("format", String.join("  \u00b7  ", format));
    }

    private static int plexAudienceScore(JSONObject data) {
        double score = -1;
        JSONArray ratings = array(data, "Rating");
        for (int i = 0; i < ratings.length(); i++) {
            JSONObject rating = ratings.optJSONObject(i);
            String image = field(rating, "image");
            if ("audience".equals(field(rating, "type")) && image.startsWith("rottentomatoes://image.rating."))
                score = rating.optDouble("value", -1);
        }
        if (score < 0 && field(data, "audienceRatingImage").startsWith("rottentomatoes://image.rating."))
            score = data.optDouble("audienceRating", -1);
        return score >= 0 && score <= 10 ? (int)Math.round(score * 10) : -1;
    }

    private static String genres(JSONObject data, boolean plex) {
        JSONArray values = array(data, plex ? "Genre" : "Genres");
        List<String> names = new ArrayList<>();
        for (int i = 0; i < values.length(); i++) {
            String name = plex ? field(values.optJSONObject(i), "tag") : values.optString(i);
            if (!name.isEmpty()) names.add(name);
        }
        return String.join(" · ", names);
    }

    private JSONArray browserPeople(JSONObject data) {
        JSONArray credits = new JSONArray();
        java.util.Set<String> seen = new java.util.HashSet<>();
        String[] sources = plex() ? new String[]{"Role", "Director", "Writer", "Producer"} :
            new String[]{"Actor", "GuestStar", "Director", "Writer", "Producer"};
        for (String type : sources) {
            JSONArray rows = array(data, plex() ? type : "People");
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (!plex() && !type.equalsIgnoreCase(field(row, "Type"))) continue;
                String name = field(row, plex() ? "tag" : "Name");
                String id = field(row, plex() ? "id" : "Id");
                String role = field(row, plex() ? "role" : "Role");
                String credit = switch (type) {
                    case "Role", "Actor", "GuestStar" -> "actor";
                    default -> type.toLowerCase(Locale.ROOT);
                };
                if (name.isEmpty() || !seen.add(name + "/" + role + "/" + credit)) continue;
                String origin = field(data, plex() ? "ratingKey" : "Id");
                String series = field(data, plex() ? "grandparentRatingKey" : "SeriesId");
                credits.put(json("id", id, "tagKey", field(row, "tagKey"), "name", name, "credit", credit,
                    "originId", validId(series) ? series : origin, "role", role.isEmpty() ?
                    (type.equals("Role") ? "Actor" : type.equals("GuestStar") ? "Guest star" : type) : role,
                    "thumb", field(row, plex() ? "thumb" : "PrimaryImageTag"),
                    "biography", field(row, plex() ? "summary" : "Overview")));
            }
        }
        return credits;
    }

    android.graphics.Bitmap browserPersonPhoto(JSONObject person) throws Exception {
        String thumb = field(person, "thumb");
        String id = field(person, "id");
        if (plex()) {
            if (thumb.matches("/library/metadata/[0-9]+/thumb(?:/[0-9]+)?") ||
                thumb.matches("https://metadata-static\\.plex\\.tv/[A-Za-z0-9_./%-]+"))
                return providerImage(browserImageTranscode(thumb, 192, 192, "jpg"),
                    false, 720, 1080, 192 * 1024, 192);
        } else if (validId(id)) {
            String tag = thumb.isEmpty() ? "" : "&tag=" + encode(thumb);
            return providerImage("/Items/" + id + "/Images/Primary?maxWidth=192&maxHeight=192&quality=85" + tag,
                false, 720, 1080, 192 * 1024, 192);
        }
        return null;
    }

    JSONObject browserPerson(JSONObject person) throws Exception {
        String id = field(person, "id");
        JSONArray films = new JSONArray(), television = new JSONArray();
        String tagKey = field(person, "tagKey");
        if (!validId(id) && !(plex() && tagKey.matches("[a-fA-F0-9]{24}")))
            return json("movies", films, "shows", television);
        Map<String, JSONObject> credits = new LinkedHashMap<>();
        String origin = field(person, "originId");
        if (validId(origin)) {
            try {
                JSONObject original = browserMetadata(origin);
                addPersonCredit(credits, plex() ? plexBrowserCard(original) : jellyfinBrowserCard(original),
                    field(person, "credit"));
            } catch (Exception unavailable) { if (unavailable instanceof InterruptedException) throw unavailable; }
        }
        boolean incomplete = false;
        if (plex()) {
            String personId = tagKey.matches("[a-fA-F0-9]{24}") ? tagKey : id;
            boolean resolved = false;
            try {
                pages("/library/people/" + personId + "/media", true, row ->
                    addPersonCredit(credits, plexBrowserCard(row), ""));
                resolved = true;
            } catch (Rejected unavailable) {
                if (unavailable.status != 400 && unavailable.status != 404) incomplete = true;
            } catch (java.io.IOException unavailable) { incomplete = true; }
            if (!resolved && validId(id)) {
            for (int type : new int[]{1, 2}) {
                for (String role : new String[]{"actor", "director", "writer", "producer"}) {
                    try {
                        pages("/library/all?type=" + type + "&" + role + "=" + encode(id), true, row -> {
                            JSONObject item = plexBrowserCard(row);
                            if (item != null && plexHasCredit(row, person, role)) {
                                JSONObject existing = credits.getOrDefault(item.optString("itemId"), item);
                                addCreditRole(existing, Character.toUpperCase(role.charAt(0)) + role.substring(1));
                                credits.putIfAbsent(item.optString("itemId"), existing);
                            }
                        });
                    } catch (Rejected unavailable) {
                        if (unavailable.status != 400 && unavailable.status != 404) incomplete = true;
                    }
                }
            }
            }
        } else {
            pages("/Items?userId=" + encode(user) + "&recursive=true&includeItemTypes=Movie,Series&fields=People,Overview" +
                "&personIds=" + encode(id), false, row -> {
                    JSONObject item = jellyfinBrowserCard(row);
                    if (item != null) {
                        JSONArray people = array(row, "People");
                        for (int i = 0; i < people.length(); i++) {
                            JSONObject credit = people.optJSONObject(i);
                            if (!id.equalsIgnoreCase(field(credit, "Id"))) continue;
                            addCreditRole(item, field(credit, "Type"));
                        }
                        credits.putIfAbsent(item.optString("itemId"), item);
                    }
                });
        }
        for (JSONObject item : credits.values()) {
            if ("movie".equals(item.optString("mediaType"))) films.put(item);
            else if ("show".equals(item.optString("mediaType"))) television.put(item);
        }
        return json("movies", films, "shows", television, "incomplete", incomplete);
    }

    private static void addPersonCredit(Map<String, JSONObject> credits, JSONObject item, String role) throws org.json.JSONException {
        if (item == null) return;
        String id = item.optString("itemId");
        JSONObject entry = credits.getOrDefault(id, item);
        if (!role.isEmpty()) addCreditRole(entry, Character.toUpperCase(role.charAt(0)) + role.substring(1));
        credits.putIfAbsent(id, entry);
    }

    JSONObject browserPersonBiography(JSONObject person, String plexAccount) throws Exception {
        String id = field(person, "id");
        String biography = field(person, "biography");
        String born = "", birthplace = "", wikipedia = "";
        if (plex()) {
            String tag = field(person, "tagKey");
            String key = tag.matches("[a-fA-F0-9]{24}") ? tag : validId(id) ? id : "";
            if (!key.isEmpty()) try {
                JSONObject container = get("/library/people/" + key).optJSONObject("MediaContainer");
                JSONObject details = array(container, "Directory").optJSONObject(0);
                if (details == null) details = array(container, "Metadata").optJSONObject(0);
                String summary = field(details, "summary");
                if (!summary.isEmpty()) biography = summary;
                born = field(details, "bornAt");
                if (born.isEmpty()) born = field(details, "birthDate");
                birthplace = field(details, "birthPlace");
                if (!tag.matches("[a-fA-F0-9]{24}")) tag = field(details, "tagKey");
            } catch (Rejected unavailable) {
                if (unavailable.status != 404) throw unavailable;
            }
            if (tag.matches("[a-fA-F0-9]{24}") && plexAccount != null && !plexAccount.isEmpty()) {
                JSONObject cloud = (JSONObject)request("https://discover.provider.plex.tv", "/library/people/" + tag,
                    "GET", null, headers("plex", device, plexAccount), false, 4000);
                JSONObject details = array(cloud.optJSONObject("MediaContainer"), "Metadata").optJSONObject(0);
                if (!field(details, "summary").isEmpty()) biography = field(details, "summary");
                if (!field(details, "bornAt").isEmpty()) born = field(details, "bornAt");
                if (!field(details, "birthPlace").isEmpty()) birthplace = field(details, "birthPlace");
            }
        } else if (validId(id)) {
            try {
                JSONObject details = get("/Persons/" + id + "?userId=" + encode(user));
                String overview = field(details, "Overview");
                if (!overview.isEmpty()) biography = overview;
                String date = field(details, "PremiereDate");
                if (date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}(?:T.*)?")) born = date.substring(0, 10);
                birthplace = array(details, "ProductionLocations").optString(0);
                if (biography.isEmpty() && !preview) {
                    JSONObject extract = wikipediaPersonExtract(array(details, "ExternalUrls"));
                    biography = field(extract, "extract");
                    wikipedia = field(extract, "fullurl");
                }
            } catch (Rejected unavailable) {
                if (unavailable.status != 404) throw unavailable;
            }
        }
        return json("biography", biography, "born", born, "birthplace", birthplace, "wikipedia", wikipedia);
    }

    private static JSONObject wikipediaPersonExtract(JSONArray links) {
        for (int i = 0; i < links.length(); i++) {
            String supplied = field(links.optJSONObject(i), "Url");
            try {
                java.net.URI article = java.net.URI.create(supplied);
                String path = article.getPath(), host = article.getHost();
                if (!"https".equals(article.getScheme()) || host == null || !host.matches("[a-z]{2,12}\\.wikipedia\\.org") ||
                    path == null || !path.startsWith("/wiki/") || path.length() <= 6 || article.getRawUserInfo() != null ||
                    article.getPort() != -1) continue;
                Object response = request("https://" + host,
                    "/w/api.php?action=query&format=json&formatversion=2&prop=extracts%7Cinfo&inprop=url" +
                    "&exintro=1&explaintext=1&exchars=800&titles=" + encode(path.substring(6)),
                    "GET", null, Map.of("User-Agent",
                        "ChannelCast/" + BuildConfig.VERSION_NAME + " (https://github.com/ninefingers12345/ChannelCast)"), false, 3000);
                if (response instanceof JSONObject json) {
                    JSONObject page = array(json.optJSONObject("query"), "pages").optJSONObject(0);
                    if (!field(page, "extract").isEmpty() && field(page, "fullurl").startsWith("https://" + host + "/wiki/"))
                        return page;
                }
            } catch (Exception unavailable) {
                if (Thread.currentThread().isInterrupted()) break;
            }
        }
        return new JSONObject();
    }

    private static void addCreditRole(JSONObject item, String role) throws org.json.JSONException {
        if (role.isEmpty()) return;
        String existing = field(item, "creditRole");
        if (existing.isEmpty()) item.put("creditRole", role);
        else if (!java.util.Arrays.asList(existing.split(" · ")).contains(role))
            item.put("creditRole", existing + " · " + role);
    }

    private static boolean plexHasCredit(JSONObject item, JSONObject person, String role) {
        String key = role.equals("actor") ? "Role" : Character.toUpperCase(role.charAt(0)) + role.substring(1);
        JSONArray tags = array(item, key);
        for (int i = 0; i < tags.length(); i++) {
            JSONObject tag = tags.optJSONObject(i);
            if (!field(person, "id").isEmpty() && field(person, "id").equals(field(tag, "id")) ||
                !field(person, "tagKey").isEmpty() && field(person, "tagKey").equals(field(tag, "tagKey"))) return true;
        }
        return false;
    }

    List<JSONObject> browserSimilarMovies(String id) throws Exception {
        if (!validId(id)) throw new Rejected(404);
        JSONObject response = get(plex() ? "/library/metadata/" + id + "/similar?count=24" :
            "/Items/" + id + "/Similar?userId=" + encode(user) + "&limit=24&fields=Overview");
        JSONArray rows = plex() ? array(response.optJSONObject("MediaContainer"), "Metadata") : array(response, "Items");
        Map<String, JSONObject> matches = new LinkedHashMap<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject card = plex() ? plexBrowserCard(rows.optJSONObject(i)) : jellyfinBrowserCard(rows.optJSONObject(i));
            if (card == null || !"movie".equals(card.optString("mediaType")) || id.equals(card.optString("itemId"))) continue;
            matches.putIfAbsent(card.optString("itemId"), card);
        }
        return new ArrayList<>(matches.values());
    }

    private JSONObject browserMetadata(String id) throws Exception {
        return plex() ? array(get("/library/metadata/" + id).optJSONObject("MediaContainer"), "Metadata").optJSONObject(0)
            : get("/Items/" + id + "?userId=" + encode(user));
    }

    synchronized void setBrowserWatched(String id, boolean watched) throws Exception {
        if (!validId(id)) throw new Rejected(404);
        JSONObject current = browserMetadata(id);
        if (current == null) throw new Rejected(404);
        JSONObject userData = current.optJSONObject("UserData");
        boolean alreadyWatched = plex() ? current.optInt("viewCount") > 0 :
            userData != null && userData.optBoolean("Played");
        long resume = plex() ? current.optLong("viewOffset") : userData == null ? 0 : userData.optLong("PlaybackPositionTicks");
        if (alreadyWatched == watched && resume == 0) return;
        if (plex()) {
            send("/:/" + (watched ? "scrobble" : "unscrobble") +
                "?identifier=com.plexapp.plugins.library&key=" + encode(id), "PUT", null);
        } else {
            setJellyfinBrowserFlag(id, watched, "UserPlayedItems", "PlayedItems");
        }
    }

    void setBrowserFavourite(String id, boolean favourite) throws Exception {
        if (plex() || !validId(id)) throw new Rejected(404);
        setJellyfinBrowserFlag(id, favourite, "UserFavoriteItems", "FavoriteItems");
    }


    private static final String PLEX_DISCOVER = "https://discover.provider.plex.tv";

    JSONArray browserWatchlist(String account) throws Exception {
        JSONArray items = new JSONArray();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int offset = 0; offset >= 0;) {
            LibraryPage page = plexWatchlistPage(account, offset, 50, null);
            int previous = seen.size();
            for (JSONObject card : page.items) if (seen.add(card.optString("watchlistKey"))) items.put(card);
            if (!page.items.isEmpty() && seen.size() == previous) break;
            offset = page.next;
        }
        return items;
    }

    LibraryPage plexWatchlistPage(String account, int offset, int limit, String fixture) throws Exception {
        if (!plex() || offset < 0 || limit < 1 || limit > 50) throw new IllegalArgumentException("Invalid Plex Watchlist page.");
        JSONObject response = (JSONObject) request(plexOrigin(PLEX_DISCOVER, fixture),
            "/library/sections/watchlist/all?X-Plex-Container-Start=" + offset + "&X-Plex-Container-Size=" + limit,
            "GET", null, headers("plex", device, account), BuildConfig.DEBUG);
        JSONObject container = response.optJSONObject("MediaContainer");
        if (container == null) throw new java.io.IOException("Plex returned an invalid Watchlist response.");
        JSONArray rows = array(container, "Metadata");
        List<JSONObject> items = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < rows.length(); i++) {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            JSONObject row = rows.optJSONObject(i);
            String key = field(row, "ratingKey"), type = field(row, "type"), title = field(row, "title");
            if (!key.matches("[a-fA-F0-9]{24}") || title.isEmpty() ||
                    !("movie".equals(type) || "show".equals(type)) || !seen.add(key)) continue;
            String guid = "plex://" + type + "/" + key;
            JSONObject item = null;
            try {
                JSONArray matches = array(get("/library/all?type=" + ("movie".equals(type) ? 1 : 2) +
                    "&guid=" + encode(guid)).optJSONObject("MediaContainer"), "Metadata");
                for (int j = 0; j < matches.length() && item == null; j++) {
                    JSONObject candidate = matches.optJSONObject(j);
                    if (guid.equals(field(candidate, "guid"))) item = plexBrowserCard(candidate);
                }
            } catch (InterruptedException cancelled) { throw cancelled; }
            catch (Exception unavailable) {
                // The cloud entry is still valid if the connected library cannot resolve it.
            }
            if (item == null) item = json("title", title, "label", title, "itemId", "discover:" + key,
                "mediaType", type, "year", row.optInt("year"), "watchlistUnavailable", true);
            item.put("watchlistKey", key);
            items.add(item);
        }
        int next = offset + rows.length();
        int total = container.optInt("totalSize", rows.length() < limit ? next : Integer.MAX_VALUE);
        return new LibraryPage(items, rows.length() == 0 || next >= total ? -1 : next);
    }
    String plexWatchlistRatingKey(String id) throws Exception {
        if (!plex() || !validId(id)) throw new Rejected(404);
        String guid = field(browserMetadata(id), "guid");
        if (!guid.matches("plex://(?:movie|show)/[a-fA-F0-9]{24}"))
            throw new IllegalStateException("This title has no matching Plex Discover identifier.");
        return guid.substring(guid.lastIndexOf('/') + 1);
    }

    void setBrowserWatchlist(String id, String account, boolean add) throws Exception {
        if (!plex()) throw new Rejected(404);
        String ratingKey = id.matches("[a-fA-F0-9]{24}") ? id : plexWatchlistRatingKey(id);
        request(PLEX_DISCOVER, "/actions/" + (add ? "addToWatchlist" : "removeFromWatchlist") +
            "?ratingKey=" + encode(ratingKey), "PUT", null, headers("plex", device, account), false);
    }
    void addBrowserPlaylistItem(String playlist, String item) throws Exception {
        if (!validId(playlist) || !validId(item)) throw new Rejected(404);
        if (plex()) {
            String machine = plexIdentity(origin, "/identity", device, token, preview);
            if (!machine.matches("[A-Za-z0-9-]{1,128}")) throw new IllegalStateException("Plex server identity unavailable.");
            String uri = "server://" + machine + "/com.plexapp.plugins.library/library/metadata/" + item;
            send("/playlists/" + playlist + "/items?uri=" + encode(uri), "PUT", null);
        } else {
            send("/Playlists/" + playlist + "/Items?ids=" + encode(item) + "&userId=" + encode(user), "POST", null);
        }
    }

    record BrowserActions(JSONArray audio, JSONArray subtitles, JSONArray trailers) {}

    BrowserActions browserActions(String id) throws Exception {
        if (!validId(id)) throw new Rejected(404);
        JSONObject data = browserMetadata(id);
        JSONObject part = array(array(data, "Media").optJSONObject(0), "Part").optJSONObject(0);
        JSONArray streams = array(plex() ? part : data, plex() ? "Stream" : "MediaStreams");
        if (!plex() && streams.length() == 0)
            streams = array(array(data, "MediaSources").optJSONObject(0), "MediaStreams");
        JSONArray audio = new JSONArray(), subtitles = new JSONArray(), trailers = new JSONArray();
        for (int i = 0; i < streams.length(); i++) {
            JSONObject stream = streams.optJSONObject(i);
            if (stream == null || stream.optBoolean("IsExternal") || plex() && !field(stream, "key").isEmpty()) continue;
            boolean sound = plex() ? stream.optInt("streamType") == 2 : "Audio".equals(field(stream, "Type"));
            boolean text = plex() ? stream.optInt("streamType") == 3 : "Subtitle".equals(field(stream, "Type"));
            if (!sound && !text) continue;
            JSONArray target = sound ? audio : subtitles;
            String language = field(stream, plex() ? "languageCode" : "Language");
            String title = field(stream, plex() ? "title" : "Title");
            String display = field(stream, plex() ? "displayTitle" : "DisplayTitle");
            if (display.isEmpty()) display = title.isEmpty() ?
                (sound ? "Audio track " : "Subtitle track ") + (target.length() + 1) : title;
            target.put(json("label", title, "name", display, "language", language, "ordinal", target.length()));
        }
        try {
            Object response = plex() ?
                array(get("/library/metadata/" + id + "/extras").optJSONObject("MediaContainer"), "Metadata") :
                request(origin, "/Items/" + id + "/LocalTrailers?userId=" + encode(user),
                    "GET", null, headers(kind, device, token), preview);
            JSONArray extras = response instanceof JSONArray entries ? entries : new JSONArray();
            for (int i = 0; i < extras.length(); i++) {
                JSONObject entry = extras.optJSONObject(i);
                if (entry == null || plex() && entry.optInt("extraType") != 1 &&
                    !"trailer".equalsIgnoreCase(field(entry, "subtype"))) continue;
                String extra = field(entry, plex() ? "ratingKey" : "Id");
                long duration = entry.optLong(plex() ? "duration" : "RunTimeTicks") / (plex() ? 1 : 10000);
                if (validId(extra) && !extra.equals(id)) {
                    String title = field(entry, plex() ? "title" : "Name");
                    trailers.put(json("id", "media/" + extra, "itemId", extra,
                        "title", title.isEmpty() ? "Trailer" : title, "durationMs", duration, "browserTrailer", true));
                }
            }
        } catch (Rejected unavailable) {
            if (unavailable.status != 404 && unavailable.status != 403) throw unavailable;
        }
        return new BrowserActions(audio, subtitles, trailers);
    }

    private void setJellyfinBrowserFlag(String id, boolean value, String current, String legacy) throws Exception {
        String method = value ? "POST" : "DELETE";
        try { send("/" + current + "/" + id + "?userId=" + encode(user), method, null); }
        catch (Rejected e) {
            if (e.status != 404) throw e;
            send("/Users/" + encode(user) + "/" + legacy + "/" + id, method, null);
        }
    }

    static final class BrowserArtwork {
        final android.graphics.Bitmap background, logo;
        final String summary;

        BrowserArtwork(android.graphics.Bitmap background, android.graphics.Bitmap logo, String summary) {
            this.background = background;
            this.logo = logo;
            this.summary = summary;
        }
    }

    BrowserArtwork browserHeroArtwork(String id, String still, int width) throws Exception {
        if (!validId(id)) return new BrowserArtwork(null, null, "");
        JSONObject row = plex() ? array(get("/library/metadata/" + id + "?includeImages=1")
            .optJSONObject("MediaContainer"), "Metadata").optJSONObject(0) :
            get("/Items/" + id + "?userId=" + encode(user));
        int height = width * 9 / 16;
        String background = "";
        String logo = "";
        if (plex()) {
            String art = plexBrowserImage(row, "background", "art");
            if (!art.isEmpty()) background = browserImageTranscode(art, width, height, "jpg");
            String clear = plexBrowserImage(row, "clearLogo", "clearLogo");
            if (!clear.isEmpty()) logo = browserImageTranscode(clear, 1024, 420, "png");
        } else {
            String tag = array(row, "BackdropImageTags").optString(0);
            if (!tag.isEmpty()) background = "/Items/" + id + "/Images/Backdrop/0?maxWidth=" + width +
                "&maxHeight=" + height + "&quality=88&tag=" + encode(tag);
            String clear = field(row == null ? null : row.optJSONObject("ImageTags"), "Logo");
            if (!clear.isEmpty()) logo = "/Items/" + id + "/Images/Logo?maxWidth=1024&maxHeight=420&tag=" + encode(clear);
        }
        android.graphics.Bitmap backgroundImage = null, logoImage = null;
        if (validId(still)) {
            try {
                int stillWidth = Math.min(width, 1280);
                int stillHeight = stillWidth * 9 / 16;
                String path = plex() ? browserImageTranscode("/library/metadata/" + still + "/thumb", stillWidth, stillHeight, "jpg")
                    : "/Items/" + still + "/Images/Primary?maxWidth=" + stillWidth + "&maxHeight=" + stillHeight;
                backgroundImage = providerImage(path, true, stillWidth, stillHeight, 1024 * 1024);
                if (backgroundImage != null && backgroundImage.getWidth() <= backgroundImage.getHeight())
                    backgroundImage = null;
            }
            catch (Exception ignored) { }
        }
        if (backgroundImage == null && !background.isEmpty()) try { backgroundImage = providerImage(background, true, width, height, 6 * 1024 * 1024); }
        catch (Exception ignored) { }
        if (!logo.isEmpty()) try { logoImage = providerImage(logo, false, 1024, 420, 1024 * 1024); }
        catch (Exception ignored) { }
        return new BrowserArtwork(backgroundImage, logoImage, field(row, plex() ? "summary" : "Overview"));
    }

    private String plexBrowserImage(JSONObject row, String type, String fieldName) {
        String path = field(row, fieldName);
        if (path.matches("/library/metadata/[0-9]+/(?:art|thumb|clearLogo)(?:/[0-9]+)?")) return path;
        JSONArray images = array(row, "Image");
        for (int i = 0; i < images.length(); i++) {
            JSONObject image = images.optJSONObject(i);
            String url = field(image, "url");
            if (type.equalsIgnoreCase(field(image, "type")) &&
                url.matches("/library/metadata/[0-9]+/(?:art|thumb|clearLogo)(?:/[0-9]+)?")) return url;
        }
        return "";
    }

    private String browserImageTranscode(String path, int width, int height, String format) {
        path += "?channelcastArtworkDay=" + MediaBrowser.artworkDay(System.currentTimeMillis());
        return "/photo/:/transcode?width=" + width + "&height=" + height +
            "&minSize=0&upscale=0&format=" + format + "&url=" + encode(path);
    }

    android.graphics.Bitmap browserThumbnail(String id, String itemId, boolean landscape, boolean episode) throws Exception {
        if (!validId(id)) return null;
        if (landscape) {
            String imageId = episode && validId(itemId) ? itemId : id;
            if (episode) {
                android.graphics.Bitmap still = stationPoster(imageId, 320, 180);
                if (still != null && still.getWidth() >= still.getHeight()) return still;
            }
            String path = plex() ? browserImageTranscode("/library/metadata/" + id + "/art", 384, 216, "jpg") :
                "/Items/" + id + "/Images/Backdrop/0?maxWidth=384&maxHeight=216&quality=85";
            if (!path.isEmpty()) {
                android.graphics.Bitmap backdrop = guideBackdrop(path);
                if (backdrop != null) return backdrop;
            }
        }
        if (plex()) {
            String thumb = "/library/metadata/" + id + "/thumb";
            try {
                JSONObject row = array(get("/library/metadata/" + id).optJSONObject("MediaContainer"), "Metadata").optJSONObject(0);
                String versioned = plexBrowserImage(row, "poster", "thumb");
                if (!versioned.isEmpty()) thumb = versioned;
            } catch (java.io.IOException | Rejected unavailable) {
                if (Thread.currentThread().isInterrupted()) return null;
            }
            String path = browserImageTranscode(thumb, 240, 360, "jpg");
            android.graphics.Bitmap bitmap = providerImage(path, false);
            if (bitmap != null) return bitmap;
        }
        return stationPoster(id, 240, 360);
    }

    private static String safePlexProfilePhoto(String value) {
        try {
            java.net.URI uri = new java.net.URI(value);
            String host = uri.getHost();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || uri.getRawUserInfo() != null ||
                uri.getRawQuery() != null || uri.getRawFragment() != null || (uri.getPort() != -1 && uri.getPort() != 443))
                return "";
            host = host.toLowerCase(Locale.ROOT);
            return (host.equals("plex.tv") || host.endsWith(".plex.tv")) && uri.getRawPath().startsWith("/") &&
                !uri.getRawPath().startsWith("//") ? uri.toASCIIString() : "";
        } catch (java.net.URISyntaxException invalid) { return ""; }
    }

    android.graphics.Bitmap browserProfilePhoto(String plexPhoto) throws Exception {
        if (plex()) {
            String safe = safePlexProfilePhoto(plexPhoto);
            if (safe.isEmpty()) return null;
            java.net.URI uri = java.net.URI.create(safe);
            HttpURLConnection connection = ServerAddress.open("https://" + uri.getHost().toLowerCase(Locale.ROOT),
                uri.getRawPath(), false);
            // Public profile artwork never receives server or Plex account credentials.
            return readProviderImage(connection, false, 512, 512, 256 * 1024, 96);
        }
        if (!validId(user)) return null;
        return providerImage("/Users/" + user + "/Images/Primary?maxWidth=96&maxHeight=96",
            false, 96, 96, 256 * 1024);
    }
    android.graphics.Bitmap stationPoster(String id) throws Exception {
        return stationPoster(id, 240, 360);
    }

    private final android.util.LruCache<String, PosterParents> miniPosterParents = new android.util.LruCache<>(48);
    private final android.util.LruCache<String, Boolean> missingSeriesPosters = new android.util.LruCache<>(32);

    static final class PosterParents {
        final String series, season;
        PosterParents(String series, String season) { this.series = series; this.season = season; }
    }

    PosterParents posterParents(String id) throws Exception {
        if (!validId(id)) return new PosterParents("", "");
        PosterParents cached = miniPosterParents.get(id);
        if (cached != null) return cached;
        JSONObject data = plex() ? array(get("/library/metadata/" + id).optJSONObject("MediaContainer"), "Metadata").optJSONObject(0)
            : get("/Items/" + id + "?userId=" + encode(user));
        PosterParents found = new PosterParents(field(data, plex() ? "grandparentRatingKey" : "SeriesId"),
            field(data, plex() ? "parentRatingKey" : "SeasonId"));
        miniPosterParents.put(id, found);
        return found;
    }

    android.graphics.Bitmap seriesPoster(String id) throws Exception {
        if (!validId(id) || missingSeriesPosters.get(id) != null) return null;
        android.graphics.Bitmap result = stationPoster(id, 100, 150);
        if (result == null && !Thread.currentThread().isInterrupted()) missingSeriesPosters.put(id, true);
        return result;
    }

    android.graphics.Bitmap stationPoster(String id, int width, int height) throws Exception {
        if (!validId(id)) return null;
        String path = plex() ? "/photo/:/transcode?width=" + width + "&height=" + height + "&minSize=1&url=" +
            encode("/library/metadata/" + id + "/thumb?channelcastArtworkDay=" + MediaBrowser.artworkDay(System.currentTimeMillis())) : "/Items/" + id + "/Images/Primary?maxWidth=" + width + "&maxHeight=" + height;
        return providerImage(path, false);
    }

    android.graphics.Bitmap guideBackdrop(String path) throws Exception {
        return providerImage(path, true);
    }

    private android.graphics.Bitmap providerImage(String path, boolean backdrop) throws Exception {
        return providerImage(path, backdrop, backdrop ? 960 : 720, backdrop ? 540 : 1080, 512 * 1024);
    }

    private android.graphics.Bitmap providerImage(String path, boolean backdrop, int width, int height, int maxBytes) throws Exception {
        return providerImage(path, backdrop, width, height, maxBytes, 0);
    }

    private android.graphics.Bitmap providerImage(String path, boolean backdrop, int width, int height, int maxBytes, int decodeSize) throws Exception {
        if (Thread.currentThread().isInterrupted()) return null;
        HttpURLConnection connection = ServerAddress.open(origin, path, preview);
        for (Map.Entry<String, String> header : headers(kind, device, token).entrySet())
            connection.setRequestProperty(header.getKey(), header.getValue());
        return readProviderImage(connection, backdrop, width, height, maxBytes, decodeSize);
    }

    private static android.graphics.Bitmap readProviderImage(HttpURLConnection connection, boolean backdrop,
            int width, int height, int maxBytes, int decodeSize) throws Exception {
        connection.setUseCaches(false);
        connection.setConnectTimeout(3500);
        connection.setReadTimeout(3500);
        try {
            if (connection.getResponseCode() != 200) return null;
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                for (int count; (count = input.read(buffer)) != -1;) {
                    if (Thread.currentThread().isInterrupted() || bytes.size() + count > maxBytes) return null;
                    bytes.write(buffer, 0, count);
                }
                byte[] image = bytes.toByteArray();
                android.graphics.BitmapFactory.Options options = new android.graphics.BitmapFactory.Options();
                options.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeByteArray(image, 0, image.length, options);
                if (options.outWidth <= 0 || options.outHeight <= 0 ||
                    options.outWidth > width || options.outHeight > height) return null;
                if (decodeSize > 0) {
                    options.inSampleSize = 1;
                    int largest = Math.max(options.outWidth, options.outHeight);
                    while (largest / options.inSampleSize > decodeSize) options.inSampleSize *= 2;
                }
                if (backdrop) options.inPreferredConfig = android.graphics.Bitmap.Config.RGB_565;
                options.inJustDecodeBounds = false;
                return android.graphics.BitmapFactory.decodeByteArray(image, 0, image.length, options);
            }
        } finally {
            connection.disconnect();
        }
    }

    JSONArray videoPlaylists() throws Exception {
        JSONArray result = new JSONArray();
        String directory = plex() ? "/playlists?playlistType=video" :
            "/Items?userId=" + encode(user) + "&recursive=true&includeItemTypes=Playlist";
        pages(directory, plex(), row -> {
            String id = field(row, plex() ? "ratingKey" : "Id");
            String title = field(row, plex() ? "title" : "Name");
            if (result.length() < 500 && validId(id) && !title.isEmpty() &&
                (!plex() || "video".equals(field(row, "playlistType")))) result.put(json("id", id, "name", title,
                    "smart", plex() && (row.optBoolean("smart") || row.optInt("smart") == 1)));
        });
        return result;
    }

    java.util.Set<String> videoPlaylistItems(String id) throws Exception {
        if (!validId(id)) throw new IllegalArgumentException("Invalid playlist identifier.");
        java.util.Set<String> result = new java.util.LinkedHashSet<>();
        String path = plex() ? "/playlists/" + id + "/items" : "/Playlists/" + id + "/Items?userId=" + encode(user);
        pages(path, plex(), row -> {
            String item = field(row, plex() ? "ratingKey" : "Id");
            if (validId(item) && result.size() < 10000) result.add(item);
        });
        return result;
    }

    String createJellyfinWatchlist() throws Exception {
        if (plex()) throw new Rejected(404);
        JSONArray playlists = videoPlaylists();
        for (int i = 0; i < playlists.length(); i++) {
            if ("Watchlist".equalsIgnoreCase(field(playlists.optJSONObject(i), "name")))
                throw new IllegalStateException("A Watchlist playlist already exists. Select it instead.");
        }
        JSONObject created = send("/Playlists", "POST", json("Name", "Watchlist", "UserId", user,
            "MediaType", "Video", "IsPublic", false));
        String id = field(created, "Id");
        if (!validId(id)) throw new IllegalStateException("Jellyfin did not return the created playlist.");
        return id;
    }

    LibraryPage jellyfinWatchlistPage(String playlist, int offset, int size) throws Exception {
        if (plex() || !validId(playlist)) throw new Rejected(404);
        JSONObject response = get("/Playlists/" + playlist + "/Items?userId=" + encode(user) +
            "&startIndex=" + offset + "&limit=" + size);
        JSONArray rows = array(response, "Items");
        List<JSONObject> cards = new ArrayList<>();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject card = jellyfinBrowserCard(rows.optJSONObject(i));
            if (card != null) cards.add(card);
        }
        int next = offset + rows.length();
        int total = response.optInt("TotalRecordCount", rows.length() >= size ? Integer.MAX_VALUE : next);
        return new LibraryPage(cards, rows.length() > 0 && next < total ? next : -1);
    }
    JSONArray jellyfinWatchlist(String playlist) throws Exception {
        if (plex() || !validId(playlist)) throw new Rejected(404);
        JSONArray result = new JSONArray();
        var seen = new java.util.HashSet<String>();
        pages("/Playlists/" + playlist + "/Items?userId=" + encode(user), false, row -> {
            JSONObject card = jellyfinBrowserCard(row);
            if (card != null && seen.add(card.optString("itemId"))) result.put(card);
        });
        return result;
    }

    void setJellyfinWatchlist(String playlist, String item, boolean add) throws Exception {
        if (plex() || !validId(playlist) || !validId(item)) throw new Rejected(404);
        List<String> entries = new ArrayList<>();
        boolean[] present = {false};
        pages("/Playlists/" + playlist + "/Items?userId=" + encode(user), false, row -> {
            if (!item.equalsIgnoreCase(field(row, "Id"))) return;
            present[0] = true;
            String entry = field(row, "PlaylistItemId");
            if (!entry.isEmpty()) entries.add(entry);
        });
        if (add && !present[0]) addBrowserPlaylistItem(playlist, item);
        if (!add && present[0]) {
            if (entries.isEmpty()) throw new IllegalStateException("Jellyfin did not provide playlist entry identifiers.");
            for (String entry : entries)
                send("/Playlists/" + playlist + "/Items?entryIds=" + encode(entry), "DELETE", null);
        }
    }
    String browserPlaylistCover(String id) throws Exception {
        if (!validId(id)) throw new Rejected(404);
        String path = plex() ? "/playlists/" + id + "/items?X-Plex-Container-Start=0&X-Plex-Container-Size=6" :
            "/Playlists/" + id + "/Items?userId=" + encode(user) + "&startIndex=0&limit=6";
        JSONObject response = get(path);
        JSONArray rows = plex() ? array(response.optJSONObject("MediaContainer"), "Metadata") : array(response, "Items");
        for (int i = 0; i < Math.min(rows.length(), 6); i++) {
            JSONObject entry = plex() ? plexBrowserCard(rows.optJSONObject(i)) : jellyfinBrowserCard(rows.optJSONObject(i));
            String art = field(entry, "artId");
            if (validId(art)) return art;
        }
        return "";
    }

    List<JSONObject> browserPlaylist(String id, java.util.Set<String> libraryTitles) throws Exception {
        if (!validId(id)) throw new Rejected(404);
        String path = plex() ? "/playlists/" + id + "/items" : "/Playlists/" + id + "/Items?userId=" + encode(user);
        List<JSONObject> result = new ArrayList<>();
        pages(path, plex(), row -> {
            JSONObject item = plex() ? plexBrowserCard(row) : jellyfinBrowserCard(row);
            if (item != null && (libraryTitles.contains(item.optString("itemId")) ||
                libraryTitles.contains(item.optString("seriesId")))) result.add(item);
        });
        return result;
    }

    private void addGroup(List<DirectSchedule.Group> groups, Map<String,DirectSchedule.Item> items,
                          Map<String,List<DirectSchedule.Item>> shows, String id, String name,
                          String type, String path) throws Exception {
        if (name.isEmpty() || groups.size() >= 500) return;
        List<DirectSchedule.Item> members = new ArrayList<>();
        try {
            pages(path, plex(), row -> {
                String memberId = field(row, plex() ? "ratingKey" : "Id");
                DirectSchedule.Item item = items.get(memberId);
                if (item != null) members.add(item);
                else {
                    String typeName = field(row, plex() ? "type" : "Type");
                    boolean season = typeName.equalsIgnoreCase("season");
                    String showId = season ? field(row, plex() ? "parentRatingKey" : "SeriesId") : memberId;
                    List<DirectSchedule.Item> episodes = shows.get(showId);
                    if (episodes != null && (season || typeName.equalsIgnoreCase(plex() ? "show" : "series"))) {
                        int number = row.optInt(plex() ? "index" : "IndexNumber", -1);
                        for (DirectSchedule.Item episode : episodes)
                            if (!season || episode.season == number) members.add(episode);
                    }
                }
            });
        } catch (Rejected error) {
            if (error.status == 404 || error.status == 403) return;
            throw error;
        }
        if (!members.isEmpty()) groups.add(new DirectSchedule.Group(type + ":" + id, name, type, members));
    }

    private DirectSchedule.Item item(JSONObject row, Map<String,JSONObject> series) {
        boolean tv = field(row, plex() ? "type" : "Type").equals(plex() ? "episode" : "Episode");
        String seriesId = tv ? field(row, plex() ? "grandparentRatingKey" : "SeriesId") : "";
        String id = field(row, plex() ? "ratingKey" : "Id");
        if (!validId(id) || (tv && !validId(seriesId))) return null;
        JSONObject parent = series.containsKey(seriesId) ? series.get(seriesId) : row;
        String seriesName = field(row, plex() ? "grandparentTitle" : "SeriesName");
        String title = field(row, plex() ? "title" : "Name");
        long duration = plex() ? row.optLong("duration") : row.optLong("RunTimeTicks") / 10000;
        String genres = tags(row, plex() ? "Genre" : "Genres") + tags(parent, plex() ? "Genre" : "Genres");
        if (!tv)
            for (String tag : tags(row, plex() ? "Label" : "Tags").split("\\|"))
                if (DirectSchedule.seasonalTag(tag) >= 0) genres += "|" + tag + "|";
        String studio = plex() ? field(parent, "network") : field(array(parent, "Studios").optJSONObject(0), "Name");
        if (plex() && studio.isEmpty()) studio = field(parent, "studio");
        studio = studio.trim();
        String rating = field(parent, plex() ? "contentRating" : "OfficialRating");
        int year = parent.optInt(plex() ? "year" : "ProductionYear");
        long added = plex() ? row.optLong("addedAt") * 1000 : date(field(row, "DateCreated"));
        DirectSchedule.Item item = new DirectSchedule.Item(id, title, seriesId, seriesName, genres, studio,
            tags(parent, plex() ? "Country" : "ProductionLocations"), rating, duration, added, year,
            row.optInt(plex() ? "parentIndex" : "ParentIndexNumber"), row.optInt(plex() ? "index" : "IndexNumber"));
        if (plex()) item.reviewScores = plexReviewScores(row);
        String key = plex() ? "summary" : "Overview";
        String summary = field(row, key);
        item.summary = (summary.isEmpty() ? field(parent, key) : summary).trim();
        if (item.summary.length() > 1000) item.summary = item.summary.substring(0, 1000);
        if (!tv) {
            item.resolution = movieResolution(row);
            String tmdb = field(row.optJSONObject("ProviderIds"), "Tmdb");
            if (plex()) {
                JSONArray guids = array(row, "Guid");
                for (int i = 0; i < guids.length(); i++) {
                    String guid = field(guids.optJSONObject(i), "id");
                    if (guid.startsWith("tmdb://")) { tmdb = guid.substring(7); break; }
                }
            }
            if (tmdb.matches("[1-9][0-9]{0,15}")) item.tmdbId = tmdb;
        }
        return item;
    }

    private String movieResolution(JSONObject row) {
        if (plex()) {
            JSONObject media = array(row, "Media").optJSONObject(0);
            if (media == null) return "";
            String label = field(media, "videoResolution").toLowerCase(Locale.ROOT);
            if (label.equals("4k")) return "4K";
            if (label.equals("sd")) return "SD";
            String dimensions = resolution(media.optInt("width"), media.optInt("height"));
            return dimensions.isEmpty() && label.matches("[0-9]{3,4}p?") ?
                label.replaceFirst("p?$", "p") : dimensions;
        }
        JSONArray streams = array(row, "MediaStreams");
        for (int i = 0; i < streams.length(); i++) {
            JSONObject stream = streams.optJSONObject(i);
            if ("Video".equals(field(stream, "Type")))
                return resolution(stream.optInt("Width"), stream.optInt("Height"));
        }
        return "";
    }

    static String resolution(int width, int height) {
        if (width >= 7500 || height >= 4320) return "8K";
        if (width >= 3800 || height >= 2160) return "4K";
        if (width >= 1900 || height >= 1080) return "1080p";
        if (width >= 1250 || height >= 720) return "720p";
        return height >= 350 ? "SD" : height > 0 ? height + "p" : "";
    }

    private static long date(String value) {
        try { return new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT).parse(value).getTime(); }
        catch (Exception ignored) { return 0; }
    }

    private static String tags(JSONObject row, String key) {
        JSONArray values = array(row, key);
        StringBuilder result = new StringBuilder("|");
        for (int i = 0; i < values.length(); i++) {
            JSONObject object = values.optJSONObject(i);
            String value = object == null ? values.optString(i, "") : field(object, "tag");
            result.append(value.trim().toLowerCase(Locale.ROOT).replace("|", "")).append('|');
        }
        return result.toString();
    }

    static String field(JSONObject row, String key) {
        return row == null || row.isNull(key) ? "" : row.optString(key, "");
    }

    JSONObject config() {
        return json("kind",kind,"origin",origin,"name",name,"user",user,"device",device,"plexRoute",plexRoute,
            "profileName",jellyfinProfileName);
    }

    static String plexReviewScores(JSONObject data) {
        if (data == null) return "";
        double imdb = -1;
        double tomatoes = -1;
        JSONArray ratings = array(data, "Rating");
        for (int i = 0; i < ratings.length(); i++) {
            JSONObject rating = ratings.optJSONObject(i);
            if (rating == null) continue;
            String source = field(rating, "image");
            double score = rating.optDouble("value", -1);
            if (!(score >= 0 && score <= 10)) continue;
            if ("imdb://image.rating".equals(source)) imdb = score;
            else if ("critic".equals(field(rating, "type")) && isTomatometer(source)) tomatoes = score;
        }
        String criticSource = field(data, "ratingImage");
        if (tomatoes < 0 && isTomatometer(criticSource)) tomatoes = data.optDouble("rating", -1);
        if (imdb < 0 && "imdb://image.rating".equals(criticSource)) imdb = data.optDouble("rating", -1);
        if (imdb < 0 && "imdb://image.rating".equals(field(data, "audienceRatingImage")))
            imdb = data.optDouble("audienceRating", -1);

        List<String> labels = new ArrayList<>(2);
        if (imdb >= 0 && imdb <= 10) labels.add(String.format(Locale.US, "IMDb %.1f/10", imdb));
        if (tomatoes >= 0 && tomatoes <= 10) labels.add("Rotten Tomatoes " + Math.round(tomatoes * 10) + "%");
        return String.join("  ·  ", labels);
    }

    private static boolean isTomatometer(String source) {
        return "rottentomatoes://image.rating.ripe".equals(source) ||
            "rottentomatoes://image.rating.rotten".equals(source);
    }

    JSONObject details(DirectSchedule.Item item, boolean expanded) throws Exception {
        JSONObject data;
        if (plex()) {
            data = array(get("/library/metadata/" + item.id).optJSONObject("MediaContainer"), "Metadata").optJSONObject(0);
        } else data = get("/Items/" + item.id + "?userId=" + encode(user));
        String summaryKey = plex() ? "summary" : "Overview";
        String summary = field(data, summaryKey);
        if (summary.isEmpty()) summary = item.summary;
        if (summary.isEmpty() && item.tv()) {
            summary = seriesSummaries.get(item.series);
            if (summary == null) {
                summary = "";
                try {
                    JSONObject parent = plex() ? array(get("/library/metadata/" + item.series).optJSONObject("MediaContainer"),
                        "Metadata").optJSONObject(0) : get("/Items/" + item.series + "?userId=" + encode(user));
                    summary = field(parent, summaryKey);
                    seriesSummaries.put(item.series, summary);
                } catch (Exception ignored) { }
            }
        }
        String art = plex() ? plexBackdrop(field(data, "art")) :
            jellyfinBackdrop(item.id, array(data, "BackdropImageTags").optString(0));
        String parentArt = !item.tv() ? "" : plex() ? plexBackdrop(field(data, "grandparentArt")) :
            jellyfinBackdrop(field(data, "ParentBackdropItemId"), array(data, "ParentBackdropImageTags").optString(0));
        JSONArray cast = expanded ? principalCast(data) : new JSONArray();
        String scores = plex() ? plexReviewScores(data) : "";
        boolean seriesScores = false;
        if (expanded && item.tv() && (cast.length() == 0 || plex() && scores.isEmpty())) {
            try {
                JSONObject parent = plex() ? array(get("/library/metadata/" + item.series).optJSONObject("MediaContainer"),
                    "Metadata").optJSONObject(0) : get("/Items/" + item.series + "?userId=" + encode(user));
                if (cast.length() == 0) cast = principalCast(parent);
                if (plex() && scores.isEmpty()) {
                    scores = plexReviewScores(parent);
                    seriesScores = !scores.isEmpty();
                }
            } catch (Exception ignored) { }
        }
        List<String> directors = new ArrayList<>();
        if (expanded && !item.tv()) {
            JSONArray people = array(data, plex() ? "Director" : "People");
            for (int i = 0; i < people.length(); i++) {
                JSONObject person = people.optJSONObject(i);
                if (!plex() && !"Director".equalsIgnoreCase(field(person, "Type"))) continue;
                String name = field(person, plex() ? "tag" : "Name");
                if (!name.isEmpty()) directors.add(name);
            }
        }
        return json("title",item.title,"series",item.seriesTitle,"season",item.season,"episode",item.episode,
            "rating",item.rating,"year",item.year,"summary",summary,"durationMs",item.duration,
            "genres",item.genres.replaceAll("[|]+", " ").trim(),"cast",cast,"director",android.text.TextUtils.join(", ", directors),"reviewScores",scores,"seriesScores",seriesScores,
            "mediaType",item.tv() ? "episode" : "movie",
            "backdrop",art,"parentBackdrop",parentArt,"backdropSeries",item.tv() ? item.series : "",
            "resolution",item.tv() ? "" : movieResolution(data == null ? new JSONObject() : data));
    }

    private JSONArray principalCast(JSONObject data) {
        JSONArray people = array(data, plex() ? "Role" : "People"), cast = new JSONArray();
        for (int i = 0; i < people.length() && cast.length() < 5; i++) {
            JSONObject person = people.optJSONObject(i);
            if (!plex() && !"Actor".equalsIgnoreCase(field(person, "Type"))) continue;
            String name = field(person, plex() ? "tag" : "Name");
            if (name.isEmpty()) continue;
            JSONObject actor = json("name", name, "role", field(person, plex() ? "role" : "Role"));
            try {
                String thumb = field(person, "thumb");
                String id = field(person, "Id");
                android.graphics.Bitmap bitmap = null;
                if (plex() && thumb.matches("/library/metadata/[0-9]+/thumb(?:/[0-9]+)?")) {
                    bitmap = providerImage("/photo/:/transcode?width=96&height=96&minSize=0&url=" + encode(thumb), false);
                } else if (!plex() && !field(person, "PrimaryImageTag").isEmpty()) {
                    bitmap = stationPoster(id, 96, 96);
                }
                if (bitmap != null) {
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    try { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 72, bytes); }
                    finally { bitmap.recycle(); }
                    if (bytes.size() <= 49152) actor.put("image", "data:image/jpeg;base64," +
                        android.util.Base64.encodeToString(bytes.toByteArray(), android.util.Base64.NO_WRAP));
                }
            } catch (Exception ignored) { }
            cast.put(actor);
        }
        return cast;
    }

    String seriesBackdrop(String id) throws Exception {
        if (!validId(id) || Thread.currentThread().isInterrupted()) return "";
        String stored = seriesBackdrops.get(id);
        if (stored != null) return stored;
        JSONObject series = plex() ? array(get("/library/metadata/" + id).optJSONObject("MediaContainer"), "Metadata").optJSONObject(0)
            : get("/Items/" + id + "?userId=" + encode(user));
        String path = plex() ? plexBackdrop(field(series, "art")) :
            jellyfinBackdrop(id, array(series, "BackdropImageTags").optString(0));
        seriesBackdrops.put(id, path);
        return path;
    }

    private static String plexBackdrop(String art) {
        if (!art.matches("/library/metadata/[0-9]+/art(?:/[0-9]+)?")) return "";
        return "/photo/:/transcode?width=960&height=540&minSize=0&upscale=0&format=jpg&url=" + encode(art);
    }

    private String jellyfinBackdrop(String id, String tag) {
        if (!validId(id) || tag.isEmpty() || tag.length() > 128) return "";
        return "/Items/" + id + "/Images/Backdrop/0?maxWidth=960&maxHeight=540&quality=82&format=Jpg&tag=" + encode(tag);
    }

    static final class Playback {
        final String path, session, item, source;
        final boolean conversion;
        final AudioOnlyDecision audioOnlyDecision;
        Playback(String path, String session, String item, String source, boolean conversion) {
            this(path, session, item, source, conversion, null);
        }
        Playback(String path, String session, String item, String source, boolean conversion, AudioOnlyDecision decision) {
            this.path = path; this.session = session; this.item = item; this.source = source; this.conversion = conversion;
            audioOnlyDecision = decision;
        }
    }

    record AudioOnlyDecision(String videoCodec, String resolution, AudioSelection originalAudio,
                             String audioCodec, String evidence) {}

    Playback play(String id, boolean conversion) throws Exception {
        if (!validId(id)) throw new IllegalArgumentException("Invalid programme identifier.");
        return play(id, conversion, 0);
    }

    Playback play(String id, boolean conversion, int profile) throws Exception {
        return play(id, conversion, profile, null);
    }

    Playback play(String id, boolean conversion, int profile, AudioSelection audio) throws Exception {
        if (!validId(id)) throw new IllegalArgumentException("Invalid programme identifier.");
        PlaybackPreset preset = PlaybackPreset.forId(profile);
        return plex() ? plexPlay(id, conversion, preset, audio) :
            jellyfinPlay(id, conversion, preset.height, preset.kbps);
    }

    record AudioSelection(String language, String codec, int channels, String label, int ordinal) {
        AudioSelection(String language, String codec, int channels) { this(language, codec, channels, "", -1); }
    }

    record FileVersion(String label, String report) {}

    String browserFileInformation(String id) throws Exception {
        return browserFileVersions(id).stream().map(FileVersion::report)
            .collect(java.util.stream.Collectors.joining("\n\n"));
    }

    List<FileVersion> browserFileVersions(String id) throws Exception {
        if (!validId(id)) throw new Rejected(404);
        JSONObject item = plex() ? array(get("/library/metadata/" + id).optJSONObject("MediaContainer"), "Metadata").optJSONObject(0) :
            get("/Users/" + encode(user) + "/Items/" + id + "?Fields=MediaSources%2CMediaStreams%2CPath");
        JSONArray versions = array(item, plex() ? "Media" : "MediaSources");
        if (versions.length() == 0 && !plex() && item != null) versions.put(item);
        List<FileVersion> files = new ArrayList<>();
        for (int i = 0; i < versions.length(); i++) {
            JSONObject version = versions.optJSONObject(i);
            if (version == null) continue;
            String name = field(version, plex() ? "videoResolution" : "Name");
            String label = "Media version " + (i + 1) + (name.isEmpty() ? "" : " · " + name);
            StringBuilder report = new StringBuilder(label);
            appendFileFields(report, version, plex() ?
                "Container:container,Duration (ms):duration,Bitrate (kbps):bitrate,Width:width,Height:height,Resolution:videoResolution,Aspect ratio:aspectRatio,Video frame rate:videoFrameRate" :
                "Name:Name,Container:Container,File size (bytes):Size,Bitrate (bps):Bitrate,Duration (ticks):RunTimeTicks,Path:Path");
            JSONArray parts = plex() ? array(version, "Part") : new JSONArray().put(version);
            if (plex()) report.append("\nMedia parts: ").append(parts.length());
            for (int j = 0; j < parts.length(); j++) {
                JSONObject part = parts.optJSONObject(j);
                if (plex()) {
                    report.append("\n\nPart ").append(j + 1);
                    appendFileFields(report, part, "File path:file,File size (bytes):size,Container:container,Duration (ms):duration");
                }
                JSONArray streams = array(part, plex() ? "Stream" : "MediaStreams");
                for (int k = 0; k < streams.length(); k++) {
                    JSONObject stream = streams.optJSONObject(k);
                    if (stream == null) continue;
                    String type = plex() ? switch (stream.optInt("streamType")) {
                        case 1 -> "Video"; case 2 -> "Audio"; case 3 -> "Subtitle"; default -> "";
                    } : stream.optString("Type");
                    if (!type.equalsIgnoreCase("video") && !type.equalsIgnoreCase("audio") &&
                        !type.equalsIgnoreCase("subtitle")) continue;
                    report.append("\n\n").append(type).append(" track ").append(k + 1);
                    appendFileFields(report, stream, plex() ?
                        "Codec:codec,Title:title,Language:language,Profile:profile,Level:level,Width:width,Height:height,Frame rate:frameRate,Bitrate (kbps):bitrate,Bit depth:bitDepth,Colour space:colorSpace,Colour primaries:colorPrimaries,Colour transfer:colorTrc,Dolby Vision profile:DOVIProfile,Scan type:scanType,Chroma:chromaSubsampling,Channels:channels,Channel layout:audioChannelLayout,Sample rate:samplingRate,Default:default,Forced:forced,SDH:hearingImpaired,External source:location" :
                        "Codec:Codec,Title:Title,Language:Language,Profile:Profile,Level:Level,Width:Width,Height:Height,Aspect ratio:AspectRatio,Frame rate:AverageFrameRate,Bitrate (bps):BitRate,Bit depth:BitDepth,Colour space:ColorSpace,Colour primaries:ColorPrimaries,Colour transfer:ColorTransfer,HDR:VideoRangeType,Dolby Vision profile:DvProfile,Interlaced:IsInterlaced,Channels:Channels,Channel layout:ChannelLayout,Sample rate:SampleRate,Default:IsDefault,Forced:IsForced,SDH:IsHearingImpaired,External:IsExternal");
                }
            }
            files.add(new FileVersion(label, report.toString()));
        }
        return files;
    }

    private static void appendFileFields(StringBuilder report, JSONObject value, String fields) {
        if (value == null) return;
        for (String entry : fields.split(",")) {
            int separator = entry.indexOf(':');
            String text = field(value, entry.substring(separator + 1));
            if (!text.isEmpty()) report.append('\n').append(entry, 0, separator).append(": ").append(text);
        }
    }

    record PlaybackChapter(String name, long startMs) {}

    List<PlaybackChapter> browserPlaybackChapters(String id) throws Exception {
        if (!validId(id)) throw new Rejected(404);
        JSONArray chapters;
        if (plex()) {
            JSONObject metadata = get("/library/metadata/" + id + "?includeChapters=1").optJSONObject("MediaContainer");
            chapters = array(array(metadata, "Metadata").optJSONObject(0), "Chapter");
        } else {
            chapters = array(get("/Users/" + encode(user) + "/Items/" + id + "?Fields=Chapters"), "Chapters");
        }
        java.util.TreeMap<Long, PlaybackChapter> ordered = new java.util.TreeMap<>();
        for (int i = 0; i < chapters.length() && i < 250; i++) {
            JSONObject chapter = chapters.optJSONObject(i);
            if (chapter == null) continue;
            long raw = chapter.optLong(plex() ? "startTimeOffset" : "StartPositionTicks", -1);
            if (raw < 0) continue;
            long position = plex() ? raw : raw / 10000;
            String name = field(chapter, plex() ? "tag" : "Name");
            ordered.putIfAbsent(position, new PlaybackChapter(name.trim().isEmpty() ? "Chapter " + (i + 1) : name, position));
        }
        return new ArrayList<>(ordered.values());
    }

    record PlaybackMarker(String type, long startMs, long endMs) {}

    List<PlaybackMarker> browserPlaybackMarkers(String id) throws Exception {
        if (!validId(id)) throw new Rejected(404);
        JSONArray markers;
        if (plex()) {
            JSONObject response = get("/library/metadata/" + id + "?includeMarkers=1");
            JSONObject item = array(response.optJSONObject("MediaContainer"), "Metadata").optJSONObject(0);
            markers = array(item, "Marker");
        } else {
            markers = array(get("/MediaSegments/" + id), "Items");
        }
        List<PlaybackMarker> result = new ArrayList<>();
        for (int i = 0; i < markers.length() && result.size() < 30; i++) {
            JSONObject marker = markers.optJSONObject(i);
            if (marker == null) continue;
            String type = field(marker, plex() ? "type" : "Type").toLowerCase(Locale.ROOT);
            if (type.equals("outro")) type = "credits";
            if (!type.equals("intro") && !type.equals("credits")) continue;
            long start = marker.optLong(plex() ? "startTimeOffset" : "StartTicks", -10000);
            long end = marker.optLong(plex() ? "endTimeOffset" : "EndTicks", -10000);
            if (!plex()) { start /= 10000; end /= 10000; }
            if (start >= 0 && end > start) result.add(new PlaybackMarker(type, start, end));
        }
        return result;
    }

    static final class AudioOnlyUnavailable extends IllegalStateException {
        AudioOnlyUnavailable(String reason) { super(reason); }
    }

    private static String audioCodec(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "audio/mp4a-latm", "aac" -> "aac";
            case "audio/ac3", "ac3" -> "ac3";
            case "audio/eac3", "audio/eac3-joc", "eac3" -> "eac3";
            case "audio/vnd.dts", "dts", "dca" -> "dts";
            case "audio/vnd.dts.hd", "audio/vnd.dts.uhd", "dtshd", "dts-hd", "dca-ma" -> "dtshd";
            case "audio/true-hd", "truehd" -> "truehd";
            case "audio/flac", "flac" -> "flac";
            case "audio/opus", "opus" -> "opus";
            default -> value;
        };
    }

    @androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
    private static JSONObject exactAudio(JSONArray tracks, boolean plex, AudioSelection selection)
            throws AudioOnlyUnavailable {
        JSONObject match = null;
        int best = Integer.MIN_VALUE, ordinal = -1;
        for (int i = 0; i < tracks.length(); i++) {
            JSONObject track = tracks.optJSONObject(i);
            if (track == null || !(plex ? track.optInt("streamType") == 2 :
                    "Audio".equalsIgnoreCase(field(track, "Type")))) continue;
            ordinal++;
            String codec = audioCodec(field(track, plex ? "codec" : "Codec"));
            String language = MainActivity.trackLanguage(field(track, plex ? "languageCode" : "Language"));
            boolean sameCodec = codec.equals(audioCodec(selection.codec())) ||
                "dts".equals(codec) && "dtshd".equals(audioCodec(selection.codec()));
            if (!sameCodec || !selection.language().isEmpty() && !selection.language().equals(language) ||
                selection.channels() > 0 && track.optInt(plex ? "channels" : "Channels", -1) != selection.channels()) continue;
            String title = field(track, plex ? "title" : "Title");
            boolean sameLabel = !selection.label().isEmpty() &&
                (selection.label().equalsIgnoreCase(title) ||
                 selection.label().equalsIgnoreCase(field(track, plex ? "displayTitle" : "DisplayTitle")));
            int score = (sameLabel ? 300 : 0) + (ordinal == selection.ordinal() ? 250 : 0) +
                (enabledFlag(track, plex ? "selected" : "IsDefault") ? 20 : 0) +
                (enabledFlag(track, plex ? "default" : "IsDefault") ? 10 : 0) -
                (title.toLowerCase(Locale.ROOT).contains("commentary") ? 50 : 0);
            if (score > best) { match = track; best = score; }
        }
        if (match == null) throw new AudioOnlyUnavailable("The selected audio track could not be matched on the server.");
        return match;
    }

    private static boolean enabledFlag(JSONObject stream, String key) {
        return stream.optBoolean(key) || stream.optInt(key) == 1;
    }

    Playback playAudioOnly(String id, AudioSelection selection) throws Exception {
        return playAudioOnly(id, selection, "");
    }

    Playback playAudioOnly(String id, AudioSelection selection, String originalPath) throws Exception {
        if (!validId(id)) throw new Rejected(404);
        return plex() ? plexAudioOnly(id, selection, originalPath) : jellyfinAudioOnly(id, selection);
    }

    private Playback plexAudioOnly(String id, AudioSelection selection, String originalPath) throws Exception {
        String metadata = "/library/metadata/" + id;
        JSONObject item = array(get(metadata).optJSONObject("MediaContainer"), "Metadata").optJSONObject(0);
        JSONArray versions = array(item, "Media");
        int mediaIndex = 0, partIndex = 0;
        if (originalPath.startsWith("/library/parts/")) {
            boolean found = false;
            for (int v = 0; v < versions.length() && !found; v++) {
                JSONArray parts = array(versions.optJSONObject(v), "Part");
                for (int p = 0; p < parts.length(); p++) {
                    if (!originalPath.equals(field(parts.optJSONObject(p), "key"))) continue;
                    mediaIndex = v;
                    partIndex = p;
                    found = true;
                    break;
                }
            }
            if (!found) throw new AudioOnlyUnavailable("The playing Plex media part is no longer available.");
        }
        JSONObject media = versions.optJSONObject(mediaIndex);
        JSONObject part = array(media, "Part").optJSONObject(partIndex);
        String audio = field(exactAudio(array(part, "Stream"), true, selection), "id");
        if (!audio.matches("[0-9]+")) throw new AudioOnlyUnavailable("Plex did not identify the selected audio track.");
        String video = field(media, "videoCodec");
        if (!video.matches("[a-zA-Z0-9]+")) throw new AudioOnlyUnavailable("Plex did not identify the original video codec.");
        String session = UUID.randomUUID().toString();
        String profile = "add-transcode-target(type=videoProfile&context=streaming&protocol=hls" +
            "&container=mpegts&videoCodec=" + video + "&audioCodec=aac)";
        String params = "?path=" + encode(metadata) + "&mediaIndex=" + mediaIndex + "&partIndex=" + partIndex +
            "&protocol=hls&directPlay=0&autoAdjustQuality=0" +
            "&directStream=1&directStreamAudio=0&audioStreamID=" + audio + "&subtitleStreamID=0&subtitles=none" +
            "&X-Plex-Client-Profile-Extra=" + encode(profile) + "&session=" + session +
            "&X-Plex-Session-Identifier=" + session;
        JSONObject decision = get("/video/:/transcode/universal/decision" + params).optJSONObject("MediaContainer");
        JSONObject decidedItem = array(decision, "Metadata").optJSONObject(0);
        JSONObject decidedMedia = array(decidedItem, "Media").optJSONObject(0);
        JSONArray streams = array(array(decidedMedia, "Part").optJSONObject(0), "Stream");
        boolean videoCopy = false, selectedAudioTranscode = false;
        for (int i = 0; i < streams.length(); i++) {
            JSONObject stream = streams.optJSONObject(i);
            if (stream == null) continue;
            String mode = field(stream, "decision");
            if (stream.optInt("streamType") == 1) {
                if (!"copy".equalsIgnoreCase(mode))
                    throw new AudioOnlyUnavailable("Plex cannot use this playback route without re-encoding video.");
                videoCopy = true;
            } else if (stream.optInt("streamType") == 2 && "transcode".equalsIgnoreCase(mode)) {
                if (!audio.equals(field(stream, "id")))
                    throw new AudioOnlyUnavailable("Plex selected a different audio track.");
                selectedAudioTranscode = true;
            }
        }
        if (!videoCopy || !selectedAudioTranscode)
            throw new AudioOnlyUnavailable("Plex did not confirm video copy and transcoding of the selected audio.");
        return new Playback("/video/:/transcode/universal/start.m3u8" + params, session, id, "", true,
            new AudioOnlyDecision(video, field(media, "videoResolution"), selection, "aac",
                "Plex decision: video copy, selected audio transcode; stream=" + audio +
                    "; media_index=" + mediaIndex + "; part_index=" + partIndex));
    }

    private Playback jellyfinAudioOnly(String id, AudioSelection selection) throws Exception {
        String endpoint = "/Items/" + id + "/PlaybackInfo?userId=" + encode(user);
        JSONObject probe = send(endpoint, "POST", json("AutoOpenLiveStream", false,
            "EnableDirectPlay", true, "EnableDirectStream", false, "EnableTranscoding", false));
        JSONObject original = array(probe, "MediaSources").optJSONObject(0);
        String source = field(original, "Id");
        JSONObject audio = exactAudio(array(original, "MediaStreams"), false, selection);
        int index = audio.optInt("Index", -1);
        if (!validId(source) || index < 0)
            throw new AudioOnlyUnavailable("Jellyfin did not identify the selected audio stream.");
        String video = "", sourceResolution = "";
        JSONArray originalStreams = array(original, "MediaStreams");
        for (int i = 0; i < originalStreams.length(); i++) {
            JSONObject stream = originalStreams.optJSONObject(i);
            if ("Video".equalsIgnoreCase(field(stream, "Type"))) {
                video = field(stream, "Codec");
                int width = stream.optInt("Width"), height = stream.optInt("Height");
                if (width > 0 && height > 0) sourceResolution = width + "x" + height;
                break;
            }
        }
        if (!video.matches("[a-zA-Z0-9]+")) throw new AudioOnlyUnavailable("Jellyfin did not identify the original video codec.");
        JSONObject profile = json("Name", "ChannelCast Audio Only", "TranscodingProfiles", new JSONArray()
            .put(json("Container", "ts", "Type", "Video", "Protocol", "hls", "Context", "Streaming",
                "VideoCodec", video, "AudioCodec", "aac", "MaxAudioChannels", "2")));
        JSONObject decision = send(endpoint, "POST", json("AutoOpenLiveStream", false, "EnableDirectPlay", false,
            "EnableDirectStream", true, "EnableTranscoding", true, "AllowVideoStreamCopy", true,
            "AllowAudioStreamCopy", false, "MediaSourceId", source, "AudioStreamIndex", index,
            "SubtitleStreamIndex", -1, "DeviceProfile", profile));
        String session = field(decision, "PlaySessionId");
        JSONArray sources = array(decision, "MediaSources");
        for (int i = 0; i < sources.length(); i++) {
            JSONObject row = sources.optJSONObject(i);
            if (!source.equals(field(row, "Id")) || session.isEmpty()) continue;
            String url = field(row, "TranscodingUrl");
            if (url.isEmpty()) continue;
            String path = cleanHlsPath(id, url);
            Map<String, String> params = new LinkedHashMap<>();
            String query = new URI(path).getRawQuery();
            if (query == null) continue;
            for (String parameter : query.split("&")) {
                String[] pair = parameter.split("=", 2);
                if (pair.length == 2) params.put(pair[0].toLowerCase(Locale.ROOT), URLDecoder.decode(pair[1], "UTF-8"));
            }
            if ("copy".equalsIgnoreCase(params.get("videocodec")) && "aac".equalsIgnoreCase(params.get("audiocodec")) &&
                "false".equalsIgnoreCase(params.get("allowaudiostreamcopy")) &&
                Integer.toString(index).equals(params.get("audiostreamindex")))
                return new Playback(path, session, id, source, true,
                    new AudioOnlyDecision(video, sourceResolution, selection, "aac",
                        "Jellyfin playback route: video copy, selected audio transcode"));
        }
        throw new AudioOnlyUnavailable("Jellyfin did not confirm that the original video would be copied.");
    }

    boolean probeOriginalMedia(String path) throws Exception {
        return probeOriginalMedia(path, "none");
    }

    boolean probeOriginalMedia(String path, String requestedRange) throws Exception {
        long offset = PlaybackRecovery.probeOffset(requestedRange);
        HttpURLConnection connection = openProbe(path);
        try {
            connection.setRequestProperty("Range", "bytes=" + offset + "-" + offset);
            int status = connection.getResponseCode();
            if (status != 206 && (status != 200 || offset != 0)) return false;
            if (status == 206 && !PlaybackRecovery.matchesProbeRange(connection.getHeaderField("Content-Range"), offset)) return false;
            try (java.io.InputStream input = connection.getInputStream()) {
                return input.read() >= 0;
            }
        } finally {
            connection.disconnect();
        }
    }

    void verifyOriginalMedia(String path) throws Exception {
        HttpURLConnection connection = openProbe(path);
        try {
            connection.setRequestProperty("Range", "bytes=0-0");
            int code = connection.getResponseCode();
            if (code != 200 && code != 206)
                throw new PlexRangeRequest.HttpFailure(code, connection.getHeaderField("Retry-After"));
            if (code == 206 && !PlaybackRecovery.matchesProbeRange(connection.getHeaderField("Content-Range"), 0))
                throw new java.io.IOException("Unexpected Plex media probe range");
            try (java.io.InputStream input = connection.getInputStream()) {
                if (input.read() < 0) throw new java.io.EOFException("Empty Plex media probe");
            }
        } finally {
            connection.disconnect();
        }
    }

    int probePlexIdentity() throws Exception {
        HttpURLConnection connection = openProbe("/identity");
        try { return connection.getResponseCode(); }
        finally { connection.disconnect(); }
    }

    private HttpURLConnection openProbe(String path) throws Exception {
        HttpURLConnection connection = ServerAddress.open(origin, path, preview);
        try { PlaybackRequest.track(connection); }
        catch (java.io.InterruptedIOException cancelled) { connection.disconnect(); throw cancelled; }
        connection.setConnectTimeout(3500);
        connection.setReadTimeout(3500);
        connection.setRequestMethod("GET");
        connection.setRequestProperty("Connection", "close");
        for (Map.Entry<String, String> header : headers(kind, device, token).entrySet())
            connection.setRequestProperty(header.getKey(), header.getValue());
        return connection;
    }

    private Playback plexPlay(String id, boolean conversion, PlaybackPreset preset, AudioSelection audio) throws Exception {
        String metadata = "/library/metadata/" + id;
        JSONObject item = array(get(metadata).optJSONObject("MediaContainer"), "Metadata").optJSONObject(0);
        JSONObject media = array(item, "Media").optJSONObject(0);
        String part = field(array(media, "Part").optJSONObject(0), "key");
        if (!part.matches("/library/parts/[0-9]+(?:/[0-9]+)?/[^?&#]+"))
            throw new Rejected(415);
        if (!conversion) return new Playback(part, "", id, "", false);
        String session = UUID.randomUUID().toString();
        String selectedAudio = audio == null ? "" : field(exactAudio(
            array(array(media, "Part").optJSONObject(0), "Stream"), true, audio), "id");
        if (audio != null && !selectedAudio.matches("[0-9]+"))
            throw new AudioOnlyUnavailable("Plex could not identify the current audio track for this quality.");
        String params = "?path=" + encode(metadata) + "&mediaIndex=0&partIndex=0&protocol=hls&directPlay=0&directStream=0" +
            (selectedAudio.isEmpty() ? "" : "&audioStreamID=" + selectedAudio) +
            "&videoResolution=" + preset.width + "x" + preset.height +
            "&maxVideoBitrate=" + preset.kbps + "&session=" + session;
        get("/video/:/transcode/universal/decision" + params);
        return new Playback("/video/:/transcode/universal/start.m3u8" + params, session, id, "", true);
    }

    private Playback jellyfinPlay(String id, boolean conversion, int height, int maxKbps) throws Exception {
        JSONObject body = json("AutoOpenLiveStream",false,"EnableDirectPlay",!conversion,"EnableDirectStream",!conversion,
            "EnableTranscoding",conversion,"AllowVideoStreamCopy",!conversion,"AllowAudioStreamCopy",!conversion);
        if (conversion) {
            body.put("MaxStreamingBitrate", maxKbps * 1000);
            body.put("DeviceProfile", json("Name","ChannelCast TV","MaxStreamingBitrate",maxKbps * 1000,
                "TranscodingProfiles",new JSONArray().put(json("Container","ts","Type","Video","Protocol","hls",
                    "Context","Streaming","VideoCodec","h264","AudioCodec","aac","MaxAudioChannels","2")),
                "CodecProfiles",new JSONArray().put(json("Type","Video","Codec","h264",
                    "Conditions",new JSONArray().put(json("Condition","LessThanEqual","Property","Height",
                        "Value",Integer.toString(height),"IsRequired",true))))));
        }
        JSONObject data = send("/Items/" + id + "/PlaybackInfo?userId=" + encode(user), "POST", body);
        JSONArray sources = array(data, "MediaSources");
        String session = field(data, "PlaySessionId");
        for (int i = 0; i < sources.length(); i++) {
            JSONObject source = sources.getJSONObject(i);
            String sourceId = field(source, "Id");
            if (!validId(sourceId) || source.optBoolean("RequiresOpening") || source.optBoolean("IsInfiniteStream")) continue;
            if (!conversion && source.optBoolean("SupportsDirectPlay") && "File".equals(field(source, "Protocol")))
                return new Playback("/Videos/" + id + "/stream?static=true&mediaSourceId=" + encode(sourceId) +
                    "&playSessionId=" + encode(session), session, id, sourceId, false);
            String target = field(source, "TranscodingUrl");
            if (conversion && source.optBoolean("SupportsTranscoding") && !session.isEmpty())
                return new Playback(cleanHlsPath(id, target), session, id, sourceId, true);
        }
        throw new Rejected(415);
    }

    private String cleanHlsPath(String id, String path) throws Exception {
        URI target = ServerAddress.requireSameOrigin(origin, new URI(origin).resolve(path).toString(), preview);
        String root = "/videos/" + id.toLowerCase(Locale.ROOT) + "/";
        String targetPath = target.getPath().toLowerCase(Locale.ROOT);
        if (!targetPath.equals(root + "master.m3u8") && !targetPath.equals(root + "main.m3u8"))
            throw new java.io.IOException("Jellyfin returned an unexpected playback address.");
        List<String> query = new ArrayList<>();
        if (target.getRawQuery() != null)
            for (String field : target.getRawQuery().split("&")) {
                String key = URLDecoder.decode(field.split("=",2)[0], "UTF-8");
                if (!key.equalsIgnoreCase("api_key")) query.add(field);
            }
        return target.getRawPath() + (query.isEmpty() ? "" : "?" + android.text.TextUtils.join("&", query));
    }

    void keepEncodingAlive(Playback play) throws Exception {
        if (!play.conversion || play.session.isEmpty()) return;
        if (plex()) get("/video/:/transcode/universal/ping?session=" + encode(play.session));
        else send("/Sessions/Playing/Ping?playSessionId=" + encode(play.session), "POST", null);
    }

    void stopEncoding(Playback play) throws Exception {
        if (!play.conversion || play.session.isEmpty()) return;
        if (plex()) get("/video/:/transcode/universal/stop?session=" + encode(play.session));
        else send("/Videos/ActiveEncodings?deviceId=" + encode(device) +
            "&playSessionId=" + encode(play.session), "DELETE", null);
    }

    void report(Playback play, long position, String event) throws Exception {
        if (plex()) {
            if (event.equals("stop") && play.conversion) {
                get("/video/:/transcode/universal/stop?session=" + encode(play.session));
            }
            return;
        }
        if (play.session.isEmpty()) return;
        String endpoint = event.equals("start") ? "" : event.equals("stop") ? "/Stopped" : "/Progress";
        send("/Sessions/Playing" + endpoint, "POST", json("ItemId",play.item,"MediaSourceId",play.source,
            "PlaySessionId",play.session,"PositionTicks",Math.max(0,position) * 10000,"IsPaused","paused".equals(event),
            "PlayMethod",play.conversion ? "Transcode" : "DirectPlay"));
    }
}
