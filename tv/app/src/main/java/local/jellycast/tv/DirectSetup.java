package local.jellycast.tv;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.InputType;
import android.widget.EditText;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
final class DirectSetup {
    private static final long SYNC_INTERVAL = 12L * 60 * 60 * 1000;
    private final MainActivity activity;
    private final SharedPreferences preferences;
    private final ExecutorService sync = Executors.newSingleThreadExecutor();
    private final String device;
    private final String plexFixture;
    private boolean refreshing;
    private String linkingAccount;
    private boolean checkingPlex;

    DirectSetup(MainActivity activity) {
        this.activity = activity;
        plexFixture = BuildConfig.DEBUG ? activity.getIntent().getStringExtra("jellycast.plexFixture") : null;
        preferences = activity.getSharedPreferences("jellycast-connections", Context.MODE_PRIVATE);
        String saved = preferences.getString("device", "");
        device = saved.isEmpty() ? UUID.randomUUID().toString() : saved;
        if (saved.isEmpty()) preferences.edit().putString("device",device).apply();
    }

    boolean hasActive() { return !preferences.getString("active", "").isEmpty(); }
    void selectManaged() { preferences.edit().remove("active").apply(); }

    private RememberedSession credentials(String id) {
        return new RememberedSession(activity.getSharedPreferences("jellycast-provider-" + id, Context.MODE_PRIVATE));
    }

    private RememberedSession plexAccount(String id) {
        return new RememberedSession(activity.getSharedPreferences("jellycast-plex-account-" + id, Context.MODE_PRIVATE));
    }

    void welcome() {
        activity.screen("Connect to ChannelCast", activity::finish);
        activity.heading("Choose where ChannelCast gets your channels.", TvTheme.DESCRIPTION, TvTheme.secondary());
        activity.button("Connect to Plex", this::plex).requestFocus();
        activity.button("Connect to Jellyfin", this::jellyfin);
        activity.button("Connect to ChannelCast Server", activity::connectManaged);
        for (String key : preferences.getAll().keySet()) {
            if (!key.startsWith("connection:")) continue;
            String id = key.substring("connection:".length());
            try {
                JSONObject connection = config(id);
                String name = connection.optString("name", "Media server");
                String provider = connection.optString("kind").equals("plex") ? "Plex" : "Jellyfin";
                activity.button(name + "  ·  " + provider, () -> open(id));
                activity.button("Remove " + name, () -> new AlertDialog.Builder(activity).setTitle("Remove " + name + "?")
                    .setMessage("Remove the saved sign-in and local channel guide for this connection.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Remove", (dialog, chosen) -> {
                        remove(id);
                        welcome();
                    }).show());
            } catch (Exception ignored) { }
        }
    }

    private JSONObject config(String id) throws Exception {
        if (!id.matches("[a-f0-9-]{36}")) throw new IllegalArgumentException("Unknown connection.");
        return new JSONObject(preferences.getString("connection:" + id, ""));
    }

    void restore() { open(preferences.getString("active", "")); }

    private void open(String id) {
        activity.screen("ChannelCast", this::welcome);
        activity.heading("Restoring your saved connection and channels…", TvTheme.DESCRIPTION, TvTheme.secondary());
        activity.button("Switch Connection", this::welcome);
        activity.button("Retry", () -> open(id));
        activity.startup("Restoring your channels…", 1200, reporter -> {
            JSONObject config = config(id);
            String origin = config.getString("origin");
            String token = credentials(id).read(origin);
            if (token == null) throw new IllegalStateException("This media server needs a new sign-in.");
            DirectProvider provider = new DirectProvider(config.getString("kind"), origin, config.getString("name"),
                config.getString("user"), device, token, BuildConfig.DEBUG);
            provider.restorePlexRoute(config.optString("plexRoute"));
            try { return new DirectGuide(activity, id, provider); }
            catch (android.database.sqlite.SQLiteException damaged) {
                activity.logGuideFailure("open", provider.kind, damaged);
                throw new IllegalStateException("The saved guide database could not be opened. ChannelCast kept it so your settings can be recovered.");
            }
        }, result -> {
            DirectGuide guide = (DirectGuide)result;
            if (guide.ready()) {
                activate(guide);
                if (guide.provider.plex()) checkSavedPlex(guide);
                else refreshIfNeeded(guide);
            } else recoverSavedGuide(guide);
        });
    }

    private void recoverSavedGuide(DirectGuide guide) {
        activity.screen("Recover programme guide", this::welcome);
        activity.heading("Rebuild the schedules using your saved " + (guide.provider.plex() ? "Plex" : "Jellyfin") +
            " libraries and channel definitions.", TvTheme.DESCRIPTION, TvTheme.secondary());
        Runnable retry = () -> activity.startup("Recovering your programme guide…", reporter -> {
            try {
                JSONArray selected = libraries(guide);
                if (selected.length() == 0)
                    throw new IllegalStateException("No saved library selection is available. Choose which libraries to include.");
                guide.refresh(selected, settings(guide), reporter);
                return guide;
            } catch (Exception error) {
                activity.logGuideFailure("recover", guide.provider.kind, error);
                throw new IllegalStateException(activity.guideFailureMessage(error, guide.provider.kind));
            }
        }, ready -> activate((DirectGuide)ready), "Scanning media libraries", "Creating channels and schedules",
            "Preparing your programme guide");
        activity.button("Retry recovery", retry).requestFocus();
        activity.button("Choose media libraries", () -> chooseLibraries(guide.provider));
        activity.button("Switch Connection", this::welcome);
        retry.run();
    }

    void plex() {
        linkingAccount = null;
        activity.screen("Connect to Plex", this::welcome);
        activity.heading("Use a phone or computer to link this TV to your Plex account.", TvTheme.DESCRIPTION, TvTheme.secondary());
        activity.button("Get a new code", this::plex).requestFocus();
        activity.load(() -> plexStage("pin_generation", () -> DirectProvider.plexPin(device,plexFixture)), result -> {
            JSONObject pin = (JSONObject)result;
            long id = pin.optLong("id");
            String code = DirectProvider.field(pin,"code");
            if (id <= 0 || !code.matches("[A-Za-z0-9]{4}")) {
                activity.message("Plex did not return an activation code.");
                return;
            }
            activity.heading("Go to plex.tv/link", TvTheme.TITLE, TvTheme.primary());
            activity.heading(code, TvTheme.HEADING, TvTheme.accent());
            long expires = android.os.SystemClock.elapsedRealtime() + Math.max(1, Math.min(1800, pin.optLong("expiresIn", 150))) * 1000;
            pollPlex(id, activity.screenGeneration(), expires);
        });
    }

    private void pollPlex(long pin, long screen, long expires) {
        if (screen != activity.screenGeneration() || activity.isFinishing()) return;
        if (android.os.SystemClock.elapsedRealtime() >= expires) { activity.message("The Plex code expired. Get a new code to try again."); return; }
        activity.load(() -> plexStage("pin_claim", () -> DirectProvider.plexClaim(device, pin, plexFixture)), value -> {
            String access = (String)value;
            if (access.isEmpty()) activity.after(2500, () -> pollPlex(pin, screen, expires));
            else {
                linkingAccount = access;
                activity.message("Plex approved the code. Verifying your account and finding servers…");
                activity.startup("Verifying your Plex connection…", reporter -> {
                    plexStage("account_validation", () -> {
                        DirectProvider.verifyPlexAccount(device, access, plexFixture);
                        return true;
                    });
                    return plexStage("server_discovery", () -> DirectProvider.plexServers(device, access, plexFixture));
                }, rows -> choosePlex((JSONArray)rows));
            }
        });
    }

    private interface PlexRequest<T> { T run() throws Exception; }

    private <T> T plexStage(String stage, PlexRequest<T> request) throws Exception {
        try {
            T result = request.run();
            if (!(result instanceof String) || !((String)result).isEmpty())
                DirectProvider.plexDiagnostic("plex_stage=" + stage + " result=ok");
            return result;
        } catch (Exception error) {
            int status = error instanceof DirectProvider.Rejected ? ((DirectProvider.Rejected)error).status : 0;
            DirectProvider.plexDiagnostic("plex_stage=" + stage + " result=" + error.getClass().getSimpleName() + " http=" + status);
            if (status == 401 || status == 403)
                throw new IllegalStateException("Plex rejected this sign-in. Get a new code and link the account again.");
            if (stage.equals("pin_claim") && (status == 404 || status == 410))
                throw new IllegalStateException("The Plex code expired. Get a new code and try again.");
            throw error;
        }
    }

    private void choosePlex(JSONArray resources) {
        activity.screen("Choose a Plex server", this::welcome);
        activity.heading("Plex account linked. Select the server that has your libraries.", TvTheme.DESCRIPTION, TvTheme.secondary());
        int count = 0;
        for (int i = 0; i < resources.length(); i++) {
            JSONObject server = resources.optJSONObject(i);
            if (!DirectProvider.field(server,"provides").contains("server")) continue;
            count++;
            activity.button(server.optString("name", "Plex server"), () -> connectPlex(server, resources));
        }
        if (count == 0) activity.message("Your Plex account has no available media servers.");
    }

    private String plexLanKey(JSONObject server) {
        return "plexAllowLocalHttp:" + DirectProvider.field(server, "clientIdentifier");
    }

    private void connectPlex(JSONObject server, JSONArray resources) {
        activity.screen(server.optString("name", "Plex server"), () -> choosePlex(resources));
        String identity = DirectProvider.field(server, "clientIdentifier");
        String lanKey = plexLanKey(server);
        Runnable automatic = () -> {
            activity.message("Checking the server addresses provided by Plex…");
            String account = linkingAccount;
            boolean allowLocalHttp = preferences.getBoolean(lanKey, false);
            activity.startup("Connecting to Plex…", reporter -> {
                reporter.update(server.optString("name", "Plex server"), 0, 0);
                JSONArray refreshed = plexStage("server_discovery",
                    () -> DirectProvider.plexServers(device, account, plexFixture));
                for (int i = 0; i < refreshed.length(); i++) {
                    JSONObject candidate = refreshed.optJSONObject(i);
                    if (!identity.isEmpty() && identity.equals(DirectProvider.field(candidate, "clientIdentifier")))
                        return DirectProvider.plexConnect(candidate, device, plexFixture, allowLocalHttp);
                }
                throw new IllegalStateException("This server is no longer listed for your Plex account. Go back and choose a server again.");
            }, this::plexLibraries);
        };
        activity.button("Retry automatic connection", automatic);
        if (!server.optBoolean("httpsRequired") && !preferences.getBoolean(lanKey, false)) {
            activity.button("Allow HTTP on my local network", () -> new android.app.AlertDialog.Builder(activity)
                .setTitle("Allow local HTTP for this Plex server?")
                .setMessage("Use this on a trusted home network. Local HTTP is unencrypted. Remote connections still require HTTPS.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Allow and retry", (dialog, which) -> {
                    preferences.edit().putBoolean(lanKey, true).apply();
                    automatic.run();
                }).show());
        }
        activity.button("Connection diagnostics", () -> activity.plexConnectionDiagnostics(null));
        activity.button("Reauthorise Plex", this::plex);
        activity.button("Enter server address manually", () -> {
            activity.screen("Plex server address", () -> connectPlex(server, resources));
            activity.heading("Enter the address for the Plex server you selected, including its port.",
                TvTheme.DESCRIPTION, TvTheme.secondary());
            EditText address = activity.input("http://192.168.1.10:32400", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
            activity.button("Connect", () -> {
                String input = address.getText().toString();
                activity.startup("Connecting to Plex…", reporter -> {
                    try { return DirectProvider.plexConnectAt(server, device, input, plexFixture); }
                    catch (IllegalArgumentException invalid) { throw new IllegalStateException(invalid.getMessage()); }
                }, value -> {
                    DirectProvider.Connected connection = (DirectProvider.Connected)value;
                    if (connection.provider.origin.startsWith("http://"))
                        preferences.edit().putBoolean(lanKey, true).apply();
                    plexLibraries(value);
                });
            });
            address.requestFocus();
        }).requestFocus();
        automatic.run();
    }

    private void plexLibraries(Object value) {
        DirectProvider.Connected connected = (DirectProvider.Connected)value;
        String account = linkingAccount;
        if (account != null) {
            activity.load(() -> {
                for (String key : preferences.getAll().keySet()) {
                    if (!key.startsWith("connection:")) continue;
                    String id = key.substring("connection:".length());
                    JSONObject previous = config(id);
                    if (!"plex".equals(previous.optString("kind")) || !connected.provider.user.equals(previous.optString("user"))) continue;
                    String oldOrigin = previous.optString("origin");
                    String oldAccess = credentials(id).read(oldOrigin);
                    String oldAccount = plexAccount(id).read("https://plex.tv");
                    if (!connected.provider.token.equals(oldAccess) && !account.equals(oldAccount)) continue;
                    DirectGuide existing = new DirectGuide(activity, id, connected.provider);
                    if (!existing.ready()) continue;
                    savePlexEndpoint(id, connected.provider, account);
                    return existing;
                }
                return null;
            }, existing -> {
                if (existing == null) showLibraries(connected.provider, connected.libraries);
                else { linkingAccount = null; activate((DirectGuide)existing); }
            });
            return;
        }
        showLibraries(connected.provider, connected.libraries);
    }

    private void savePlexEndpoint(String id, DirectProvider provider, String account) {
        if (!credentials(id).save(provider.origin, provider.token))
            throw new IllegalStateException("The TV could not save the Plex connection securely.");
        if (!preferences.edit().putString("connection:" + id, provider.config().toString()).commit())
            throw new IllegalStateException("The TV could not save the Plex address.");
        plexAccount(id).save("https://plex.tv", account);
    }

    DirectProvider alternativePlaybackEndpoint(DirectGuide guide, String failingOrigin) throws Exception {
        String account = plexAccount(guide.connection).read("https://plex.tv");
        if (account == null) return null;
        JSONArray resources = DirectProvider.plexServers(device, account, plexFixture);
        for (int i = 0; i < resources.length(); i++) {
            JSONObject server = resources.optJSONObject(i);
            if (server == null || !guide.provider.user.equals(DirectProvider.field(server, "clientIdentifier"))) continue;
            return DirectProvider.plexConnect(server, device, plexFixture,
                guide.provider.origin.startsWith("http://") || preferences.getBoolean(plexLanKey(server), false),
                failingOrigin).provider;
        }
        return null;
    }

    private void checkSavedPlex(DirectGuide guide) {
        if (checkingPlex) return;
        checkingPlex = true;
        sync.execute(() -> {
            DirectProvider recovered = null;
            String account = plexAccount(guide.connection).read("https://plex.tv");
            try {
                guide.provider.libraries();
            } catch (Exception unavailable) {
                if (account != null) try {
                    JSONArray resources = DirectProvider.plexServers(device, account, plexFixture);
                    for (int i = 0; i < resources.length(); i++) {
                        JSONObject server = resources.optJSONObject(i);
                        if (guide.provider.user.equals(DirectProvider.field(server, "clientIdentifier"))) {
                            recovered = DirectProvider.plexConnect(server, device, plexFixture,
                                guide.provider.origin.startsWith("http://") ||
                                preferences.getBoolean(plexLanKey(server), false)).provider;
                            break;
                        }
                    }
                } catch (Exception ignored) { }
            }
            DirectProvider next = recovered;
            activity.runOnUiThread(() -> {
                checkingPlex = false;
                if (next == null) refreshIfNeeded(guide);
                else if (activity.canReconnectDirect(guide)) {
                    sync.execute(() -> {
                        try {
                            DirectGuide updated = new DirectGuide(activity, guide.connection, next);
                            savePlexEndpoint(guide.connection, next, account);
                            activity.runOnUiThread(() -> {
                                if (activity.canReconnectDirect(guide)) activate(updated);
                            });
                        } catch (Exception ignored) { }
                    });
                }
            });
        });
    }

    private void jellyfin() {
        activity.screen("Connect to Jellyfin", this::welcome);
        EditText address = activity.input("Jellyfin server address", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        activity.button("Continue", () -> jellyfinSignIn(address.getText().toString()));
        activity.button("Find servers on this network", () -> activity.load(DirectProvider::discoverJellyfin, result -> {
            JSONArray choices = (JSONArray)result;
            if (choices.length() == 0) activity.message("No Jellyfin servers found. Enter the server address to continue.");
            for (int i = 0; i < choices.length(); i++) {
                JSONObject row = choices.optJSONObject(i);
                activity.button(row.optString("name") + "  ·  " + row.optString("address"),
                    () -> jellyfinSignIn(row.optString("address")));
            }
        }));
        address.requestFocus();
    }

    private void jellyfinSignIn(String url) {
        DirectProvider candidate;
        try { candidate = new DirectProvider("jellyfin",url,"Jellyfin","",device,"",BuildConfig.DEBUG); }
        catch (IllegalArgumentException error) { activity.message(error.getMessage()); return; }
        activity.screen("Sign in to Jellyfin", this::jellyfin);
        EditText username = activity.input("Username", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_NORMAL);
        EditText password = activity.input("Password", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        activity.button("Sign in", () -> {
            String name = username.getText().toString().trim();
            String secret = password.getText().toString();
            password.setText("");
            activity.startup("Connecting to Jellyfin…", reporter -> candidate.jellyfinLogin(name,secret),
                value -> chooseLibraries((DirectProvider)value));
        });
        activity.button("Use Quick Connect", () -> activity.startup("Connecting to Jellyfin…", reporter -> candidate.quickConnect(),
            value -> showQuickConnect(candidate,(JSONObject)value)));
        username.requestFocus();
    }

    private void showQuickConnect(DirectProvider server, JSONObject challenge) {
        String code = DirectProvider.field(challenge,"Code"), secret = DirectProvider.field(challenge,"Secret");
        if (code.isEmpty() || secret.isEmpty()) { activity.message("Quick Connect is unavailable on this server."); return; }
        activity.screen("Jellyfin Quick Connect", () -> jellyfinSignIn(server.origin));
        activity.heading("In Jellyfin, open Quick Connect and enter this code.", TvTheme.DESCRIPTION, TvTheme.secondary());
        activity.heading(code, TvTheme.HEADING, TvTheme.accent());
        pollJellyfin(server,secret,activity.screenGeneration(),80);
    }

    private void pollJellyfin(DirectProvider server, String secret, long screen, int remaining) {
        if (screen != activity.screenGeneration() || activity.isFinishing()) return;
        if (remaining <= 0) { activity.message("Go back to get a new Quick Connect code."); return; }
        activity.load(() -> server.quickReady(secret) ? server.quickLogin(secret) : null, value -> {
            if (value == null) activity.after(2500, () -> pollJellyfin(server,secret,screen,remaining - 1));
            else chooseLibraries((DirectProvider)value);
        });
    }

    private void chooseLibraries(DirectProvider provider) {
        activity.screen("Choose media libraries", this::welcome);
        Runnable retrieve = () -> activity.startup("Retrieving media libraries…", reporter -> {
            reporter.update(provider.name, 0, 0);
            return provider.libraries();
        }, value -> showLibraries(provider, (JSONArray)value));
        activity.button("Retry library discovery", retrieve).requestFocus();
        activity.button("Switch connection", this::welcome);
        retrieve.run();
    }

    private void showLibraries(DirectProvider provider, JSONArray libraries) {
            activity.screen("Choose media libraries", this::welcome);
            if (libraries.length() == 0) {
                activity.message("This account has no film or TV libraries.");
                return;
            }
            String[] names = new String[libraries.length() + 2];
            boolean[] defaults = new boolean[names.length];
            for (int i = 0; i < libraries.length(); i++) {
                JSONObject library = libraries.optJSONObject(i);
                names[i] = library.optString("name") + (library.optBoolean("tv") ? "  ·  TV" : "  ·  Films");
                defaults[i] = true;
            }
            names[libraries.length()] = "Discover playlists now";
            names[libraries.length() + 1] = "Discover collections now";
            activity.heading("Playlist and collection discovery can take longer. You can enable either later in Automatic channel rules.",
                TvTheme.DESCRIPTION, TvTheme.secondary());
            TvSelection.show(activity, "Choose media libraries", names, defaults, "Build channels", true, checked -> {
                JSONArray selected = new JSONArray();
                for (int i = 0; i < libraries.length(); i++) if (checked[i]) selected.put(libraries.optJSONObject(i));
                if (selected.length() == 0) {
                    activity.message("Choose at least one media library.");
                    showLibraries(provider, libraries);
                    return;
                }
                build(provider, selected, checked[libraries.length()], checked[libraries.length() + 1]);
            }, this::welcome);
    }

    private void build(DirectProvider provider, JSONArray libraries, boolean playlists, boolean collections) {
        activity.screen("Building your channels", () -> chooseLibraries(provider));
        String identity = provider.kind + "/" + provider.origin + "/" + provider.user;
        if (provider.plex()) identity += "/" + UUID.nameUUIDFromBytes(provider.token.getBytes(StandardCharsets.UTF_8));
        String id = UUID.nameUUIDFromBytes(identity.getBytes(StandardCharsets.UTF_8)).toString();
        String account = provider.plex() ? linkingAccount : null;
        boolean firstSetup = !preferences.contains("connection:" + id);
        activity.startup("Building your channels…", reporter -> {
            DirectGuide guide = new DirectGuide(activity,id,provider);
            DirectSchedule.Settings rules = settings(guide);
            if (firstSetup) {
                rules.starterChannels = true;
                rules.playlists = playlists;
                rules.collections = collections;
                guide.cache.set("rules", DirectProvider.json("playlists", playlists, "collections", collections).toString());
            }
            guide.refresh(libraries, rules, reporter);
            if (guide.directory().length() == 0) throw new IllegalStateException(
                "There is not enough matching content. Try selecting more libraries.");
            return guide;
        }, result -> {
            DirectGuide guide = (DirectGuide)result;
            if (firstSetup) chooseStarterChannels(guide, libraries, account);
            else finishSetup(guide, libraries, account, null);
        }, "Scanning media libraries", "Creating channels and schedules", "Preparing your programme guide");
        activity.button("Choose libraries again", () -> chooseLibraries(provider)).requestFocus();
    }

    private void chooseStarterChannels(DirectGuide guide, JSONArray libraries, String account) {
        activity.screen("Choose starter channels", () -> chooseLibraries(guide.provider));
        activity.heading("Choose which channels appear in your guide. You can change these later in Manage Channels.",
            TvTheme.DESCRIPTION, TvTheme.secondary());
        java.util.Map<String,List<JSONObject>> groups = new java.util.LinkedHashMap<>();
        String[] categories = {DirectSchedule.LIVE_CHANNELS, "Movie genres", "TV genres", "Playlist", "Collection", "Networks", "Seasonal", "Categories", "Series"};
        String[] labels = {DirectSchedule.SMART_CHANNELS_LABEL, "Movie genres", "TV genres", "Playlists", "Collections", "Networks", "Seasonal", "Categories", "Series"};
        for (String category : categories) groups.put(category, new ArrayList<>());
        java.util.Set<String> selected = new java.util.HashSet<>();
        JSONArray directory = guide.directory();
        for (int i = 0; i < directory.length(); i++) {
            JSONObject channel = directory.optJSONObject(i);
            String category = channel.optString("category");
            List<JSONObject> group = groups.get(category);
            (group == null ? groups.get("Categories") : group).add(channel);
            if (channel.optBoolean("defaultStarter")) selected.add(channel.optString("id"));
        }
        activity.button("Open TV guide", () -> {
            if (selected.isEmpty()) { activity.message("Select at least one starter channel."); return; }
            finishSetup(guide, libraries, account, new java.util.HashSet<>(selected));
        }).requestFocus();
        for (int i = 0; i < categories.length; i++) {
            List<JSONObject> group = groups.get(categories[i]);
            if (group.isEmpty()) continue;
            java.util.Collections.sort(group, (left, right) -> left.optString("name").compareToIgnoreCase(right.optString("name")));
            String label = labels[i];
            android.widget.Button button = activity.button(starterGroupLabel(label, group, selected), () -> {});
            button.setOnClickListener(view -> {
                String[] names = new String[group.size()];
                boolean[] included = new boolean[group.size()];
                for (int row = 0; row < group.size(); row++) {
                    JSONObject channel = group.get(row);
                    names[row] = channel.optString("name");
                    included[row] = selected.contains(channel.optString("id"));
                }
                TvSelection.show(activity, label, names, included, "Confirm selection", false, checked -> {
                        for (int row = 0; row < group.size(); row++) {
                            String id = group.get(row).optString("id");
                            if (checked[row]) selected.add(id);
                            else selected.remove(id);
                        }
                        button.setText(starterGroupLabel(label, group, selected));
                    }, null);
            });
        }
    }

    private String starterGroupLabel(String label, List<JSONObject> channels, java.util.Set<String> selected) {
        int count = 0;
        for (JSONObject channel : channels) if (selected.contains(channel.optString("id"))) count++;
        return label + "  ·  " + count + " of " + channels.size() + " selected";
    }

    private void finishSetup(DirectGuide guide, JSONArray libraries, String account, java.util.Set<String> selected) {
        DirectProvider provider = guide.provider;
        String id = guide.connection;
        activity.screen("Saving your channels", () -> chooseLibraries(provider));
        activity.startup("Saving your channels…", reporter -> {
            if (!credentials(id).save(provider.origin,provider.token)) throw new IllegalStateException(
                "The TV could not save the connection securely.");
            if (selected != null) guide.saveStarterChannels(selected);
            guide.cache.set("libraries",libraries.toString());
            if (!preferences.edit().putString("connection:" + id,provider.config().toString()).commit())
                throw new IllegalStateException("The TV could not save this connection.");
            if (account != null) plexAccount(id).save("https://plex.tv", account);
            return guide;
        }, result -> { linkingAccount = null; activate((DirectGuide)result); });
    }

    private void activate(DirectGuide guide) {
        preferences.edit().putString("active",guide.connection).apply();
        activity.connectDirect(guide);
        monitor(guide);
    }

    private void monitor(DirectGuide guide) {
        activity.after(60 * 60 * 1000, () -> {
            if (!activity.usesDirect(guide) || activity.isFinishing()) return;
            refreshIfNeeded(guide);
            monitor(guide);
        });
    }

    private JSONArray libraries(DirectGuide guide) throws Exception {
        return new JSONArray(guide.cache.value("libraries","[]"));
    }

    private DirectSchedule.Settings settings(DirectGuide guide) {
        DirectSchedule.Settings settings = new DirectSchedule.Settings();
        settings.starterChannels = Boolean.parseBoolean(guide.cache.value("starterChannels", "false"));
        try {
            JSONObject config = new JSONObject(guide.cache.value("rules","{}"));
            settings.series = Math.max(1, config.optInt("series",4));
            settings.films = Math.max(1, config.optInt("films",10));
            settings.playlistFilms = Math.max(1, config.optInt("playlistFilms",4));
            settings.singleSeries = config.optBoolean("singleSeries");
            settings.playlists = config.optBoolean("playlists",true);
            settings.collections = config.optBoolean("collections",true);
            settings.order = config.optString("order","shuffle");
        } catch (Exception ignored) { }
        return settings;
    }

    private void refreshIfNeeded(DirectGuide guide) {
        if (activity.isFinishing()) return;
        long synced = Long.parseLong(guide.cache.value("synced","0"));
        if (System.currentTimeMillis() - synced >= SYNC_INTERVAL && activity.canRefreshDirect(guide))
            update(guide, false);
    }

    void resume(DirectGuide guide) {
        // SQLite and refresh preparation stay on the maintenance executor.
        sync.execute(() -> {
            long synced = Long.parseLong(guide.cache.value("synced","0"));
            if (System.currentTimeMillis() - synced >= SYNC_INTERVAL)
                activity.runOnUiThread(() -> {
                    if (!activity.isFinishing() && activity.usesDirect(guide)) update(guide, false);
                });
        });
    }

    void update(DirectGuide guide, boolean manual) {
        if (!manual && !activity.canRefreshDirect(guide)) return;
        syncLibraries(guide, null, manual);
    }

    void manage(DirectGuide guide) {
        if (guide == null) return;
        long synced = Long.parseLong(guide.cache.value("synced","0"));
        String time = synced > 0 ? java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(synced)) : "Never";
        new AlertDialog.Builder(activity).setTitle("Manage channels  ·  Synced " + time)
            .setItems(new String[]{"Channel names and visibility","Guide filters","Generation and scheduling","Refresh catalogue",DirectSchedule.SMART_CHANNELS_LABEL},
                (dialog, choice) -> {
                    if (choice == 0) chooseChannel(guide, false);
                    else if (choice == 1) filters(guide);
                    else if (choice == 2) configureRules(guide);
                    else if (choice == 3) update(guide,true);
                    else chooseChannel(guide, true);
                }).show();
    }

    private void filters(DirectGuide guide) {
        JSONArray rows = guide.directory();
        List<String> choices = new ArrayList<>();
        choices.add("All channels");
        choices.add("Favourites");
        for (int i = 0; i < rows.length(); i++) {
            String category = rows.optJSONObject(i).optString("category");
            if (!choices.contains(category)) choices.add(category);
        }
        String saved = Boolean.parseBoolean(guide.cache.value("guideFavourites", "false")) ? "Favourites" :
            guide.cache.value("guideCategory","");
        String[] labels = choices.toArray(new String[0]);
        int smart = choices.indexOf(DirectSchedule.LIVE_CHANNELS);
        if (smart >= 0) labels[smart] = DirectSchedule.SMART_CHANNELS_LABEL;
        new AlertDialog.Builder(activity).setTitle("Guide filters")
            .setSingleChoiceItems(labels, Math.max(0,choices.indexOf(saved)), (dialog, choice) -> {
                guide.cache.set("guideFavourites",Boolean.toString(choice == 1));
                guide.cache.set("guideCategory",choice <= 1 ? "" : choices.get(choice));
                dialog.dismiss();
                activity.directUpdated(guide);
            }).setNegativeButton("Cancel",null).show();
    }

    String syncSummary(DirectGuide guide) {
        long synced = Long.parseLong(guide.cache.value("synced", "0"));
        String date = synced == 0 ? "Never" : java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(synced));
        return guide.provider.name + "\nLast successful sync: " + date +
            (refreshing ? "\nSynchronising now" : "\nNo sync in progress");
    }

    void chooseChannel(DirectGuide guide, boolean liveOnly) {
        JSONArray directory = guide.directory(), rows = new JSONArray();
        for (int i = 0; i < directory.length(); i++) {
            JSONObject row = directory.optJSONObject(i);
            String category = row.optString("category");
            if (liveOnly ? category.equals(DirectSchedule.LIVE_CHANNELS) || category.equals("Dynamic") || row.optBoolean("seasonal") :
                row.optBoolean("generated", true)) rows.put(row);
        }
        if (rows.length() == 0) { notify("No Smart Channels match your library yet."); return; }
        String[] names = new String[rows.length()];
        for (int i = 0; i < names.length; i++) {
            JSONObject row = rows.optJSONObject(i);
            names[i] = (row.optBoolean("favourite") ? "★  " : "") + row.optString("name") +
                (row.optBoolean("enabled", true) ? "" : "  ·  Hidden");
        }
        new AlertDialog.Builder(activity).setTitle(liveOnly ? DirectSchedule.SMART_CHANNELS_LABEL : "Manage Generated Channels").setItems(names, (dialog, choice) -> {
            JSONObject row = rows.optJSONObject(choice);
            android.widget.LinearLayout fields = new android.widget.LinearLayout(activity);
            fields.setOrientation(android.widget.LinearLayout.VERTICAL);
            EditText name = new EditText(activity);
            name.setSingleLine(true);
            name.setText(row.optString("name"));
            fields.addView(name);
            android.widget.CheckBox enabled = new android.widget.CheckBox(activity);
            enabled.setText("Show in guide");
            enabled.setChecked(row.optBoolean("enabled",true));
            fields.addView(enabled);
            android.widget.CheckBox favourite = new android.widget.CheckBox(activity);
            favourite.setText("Favourite");
            favourite.setChecked(row.optBoolean("favourite"));
            fields.addView(favourite);
            android.widget.CheckBox moveFirst = check(fields,"Move to top",false);
            String id = row.optString("id");
            boolean playlist = "Playlist".equals(row.optString("category"));
            boolean television = row.optBoolean("television");
            String[] modes = playlist ? new String[]{"source","random"} : television ?
                new String[]{"shuffle","sequential","chronological","random"} : new String[]{"random","chronological"};
            String[] orderLabels = playlist ? new String[]{"Original playlist order","Random playlist order"} : television ?
                new String[]{"Shuffle shows and episodes","Shuffle shows, sequential episodes","Chronological","Fully random"} :
                new String[]{"Random","Chronological"};
            android.widget.Spinner programmeOrder = new android.widget.Spinner(activity);
            programmeOrder.setContentDescription("Programme order");
            programmeOrder.setAdapter(new android.widget.ArrayAdapter<>(activity,
                android.R.layout.simple_spinner_dropdown_item, orderLabels));
            int initialOrder = Math.max(0, java.util.Arrays.asList(modes).indexOf(guide.channelOrder(id)));
            programmeOrder.setSelection(initialOrder);
            fields.addView(programmeOrder);
            android.widget.Button add = new android.widget.Button(activity);
            add.setAllCaps(false);
            add.setText("Add programmes from library");
            fields.addView(add);
            AlertDialog[] editor = new AlertDialog[1];
            add.setOnClickListener(view -> {
                editor[0].dismiss();
                findGeneratedAdditions(guide, row);
            });
            android.widget.Button restore = new android.widget.Button(activity);
            restore.setAllCaps(false);
            restore.setText("Restore source programmes");
            fields.addView(restore);
            restore.setOnClickListener(view -> new AlertDialog.Builder(activity)
                .setTitle("Restore source programmes?")
                .setMessage("This resets the included programmes and removes manual additions from this channel.")
                .setNegativeButton("Cancel", null).setPositiveButton("Restore", (popup, confirmed) -> {
                    editor[0].dismiss();
                    activity.load(() -> { guide.restoreGeneratedContent(id); return id; },
                        result -> { activity.directUpdated(guide); notify("Source programmes restored."); });
                }).show());
            editor[0] = new AlertDialog.Builder(activity).setTitle("Channel settings").setView(fields).setNegativeButton("Cancel",null)
                .setNeutralButton("Edit programmes", (popup, button) -> editGeneratedContent(guide, row))
                .setPositiveButton("Save", (popup, button) -> {
                    String newName = name.getText().toString().trim();
                    guide.configure(row.optString("id"),newName.isEmpty() ? row.optString("name") : newName,
                        enabled.isChecked(),favourite.isChecked(),moveFirst.isChecked());
                    String selectedOrder = modes[programmeOrder.getSelectedItemPosition()];
                    if (programmeOrder.getSelectedItemPosition() != initialOrder && !selectedOrder.equals(guide.channelOrder(id))) {
                        activity.refreshChannelSchedules(id, selectedOrder);
                    } else activity.directUpdated(guide);
                }).show();
        }).show();
    }

    private void findGeneratedAdditions(DirectGuide guide, JSONObject channel) {
        EditText query = new EditText(activity);
        query.setSingleLine(true);
        query.setHint("Title or series name");
        String id = channel.optString("id");
        new AlertDialog.Builder(activity).setTitle("Find compatible programmes").setView(query)
            .setNegativeButton("Cancel", null).setPositiveButton("Search", (dialog, choice) ->
                activity.load(() -> guide.compatibleGeneratedContent(id, query.getText().toString()), value -> {
                    JSONArray matches = (JSONArray)value;
                    if (matches.length() == 0) {
                        notify("No compatible programmes matched that title.");
                        findGeneratedAdditions(guide, channel);
                        return;
                    }
                    String[] labels = new String[matches.length()];
                    for (int i = 0; i < labels.length; i++) labels[i] = matches.optJSONObject(i).optString("title");
                    TvSelection.show(activity, "Add programmes", labels, new boolean[labels.length], "Add selected", true,
                        selected -> activity.load(() -> {
                            guide.addGeneratedContent(id, matches, selected);
                            return id;
                        }, result -> {
                            activity.directUpdated(guide);
                            notify("Channel programmes saved.");
                        }), () -> findGeneratedAdditions(guide, channel));
                })).show();
    }

    private void editGeneratedContent(DirectGuide guide, JSONObject channel) {
        String id = channel.optString("id");
        activity.load(() -> guide.generatedContent(id), value -> {
            JSONArray items = (JSONArray)value;
            if (items.length() == 0) {
                notify("Edit custom stations in the station builder.");
                return;
            }
            String[] labels = new String[items.length()];
            boolean[] included = new boolean[items.length()];
            for (int i = 0; i < items.length(); i++) {
                labels[i] = items.optJSONObject(i).optString("title");
                included[i] = items.optJSONObject(i).optBoolean("included");
            }
            TvSelection.show(activity, channel.optString("name"), labels, included, "Save programmes", true, selected ->
                activity.load(() -> {
                    guide.saveGeneratedContent(id, items, selected);
                    return id;
                }, result -> {
                    activity.directUpdated(guide);
                    notify("Channel programmes saved.");
                }), () -> chooseChannel(guide, false));
        });
    }

    interface LibraryChoices {
        void show(String[] labels, boolean[] selected, TvSelection.Confirm save);
    }

    void loadLibraryChoices(DirectGuide guide, LibraryChoices callback, java.util.function.Consumer<String> error) {
        if (refreshing) {
            error.accept("A library update is already running.");
            return;
        }
        sync.execute(() -> {
            try {
                JSONArray available = guide.provider.libraries();
                JSONArray saved = libraries(guide);
                java.util.Set<String> selectedIds = new java.util.HashSet<>();
                for (int i = 0; i < saved.length(); i++) selectedIds.add(saved.getJSONObject(i).getString("id"));
                String[] labels = new String[available.length()];
                boolean[] selected = new boolean[available.length()];
                for (int i = 0; i < labels.length; i++) {
                    JSONObject row = available.getJSONObject(i);
                    labels[i] = row.optString("name");
                    selected[i] = selectedIds.contains(row.optString("id"));
                }
                activity.runOnUiThread(() -> {
                    if (!activity.usesDirect(guide) || activity.isFinishing()) return;
                    if (labels.length == 0) {
                        error.accept("No accessible media libraries.");
                        return;
                    }
                    callback.show(labels, selected, checked -> {
                        JSONArray next = new JSONArray();
                        java.util.Set<String> nextIds = new java.util.HashSet<>();
                        for (int i = 0; i < checked.length; i++) if (checked[i]) {
                            JSONObject library = available.optJSONObject(i);
                            next.put(library);
                            nextIds.add(library.optString("id"));
                        }
                        if (next.length() == 0) { notify("Select at least one library."); return; }
                        if (!nextIds.equals(selectedIds)) syncLibraries(guide, next, true);
                    });
                });
            } catch (Exception unavailable) {
                activity.runOnUiThread(() -> error.accept("Could not load media libraries."));
            }
        });
    }

    private void syncLibraries(DirectGuide guide, JSONArray choice, boolean manual) {
        if (refreshing || !activity.usesDirect(guide)) return;
        refreshing = true;
        if (manual) notify("Synchronising media libraries…");
        sync.execute(() -> {
            try {
                guide.refresh(choice == null ? libraries(guide) : choice, settings(guide));
                if (choice != null) guide.cache.set("libraries", choice.toString());
                activity.runOnUiThread(() -> {
                    refreshing = false;
                    activity.directUpdated(guide);
                    if (manual) notify("Libraries synchronised.");
                });
            } catch (Exception error) {
                activity.runOnUiThread(() -> {
                    refreshing = false;
                    activity.logGuideFailure("sync", guide.provider.kind, error);
                    if (manual && activity.usesDirect(guide)) activity.showGuideRefreshFailure(error, guide.provider.kind,
                        () -> syncLibraries(guide, choice, true));
                });
            }
        });
    }

    void configureRules(DirectGuide guide) {
        android.widget.LinearLayout fields = new android.widget.LinearLayout(activity);
        fields.setOrientation(android.widget.LinearLayout.VERTICAL);
        android.widget.ScrollView scroll = new android.widget.ScrollView(activity);
        scroll.addView(fields);
        AlertDialog.Builder dialog = new AlertDialog.Builder(activity).setTitle("Automatic channel rules")
            .setView(scroll).setNegativeButton("Cancel", null);
        showRuleFields(guide, fields, (label, action) -> {
            if ("Restore defaults".equals(label)) dialog.setNeutralButton(label, (popup, button) -> action.run());
            else dialog.setPositiveButton(label, (popup, button) -> action.run());
        }, () -> {});
        dialog.show();
    }

    void showRuleFields(DirectGuide guide, android.widget.LinearLayout fields,
                        java.util.function.BiConsumer<String, Runnable> action, Runnable done) {
        DirectSchedule.Settings saved = settings(guide);
        EditText series = number(fields, "Minimum TV series", saved.series);
        EditText films = number(fields, "Minimum films", saved.films);
        EditText playlists = number(fields, "Minimum playlist films", saved.playlistFilms);
        android.widget.CheckBox single = check(fields, "Single-series channels", saved.singleSeries);
        android.widget.CheckBox includePlaylists = check(fields, "Playlist channels", saved.playlists);
        android.widget.CheckBox includeCollections = check(fields, "Collection channels", saved.collections);
        String[] modes = {"shuffle","sequential","chronological","random","source"};
        android.widget.Spinner order = new android.widget.Spinner(activity);
        order.setContentDescription("Programme order");
        order.setAdapter(new android.widget.ArrayAdapter<>(activity, android.R.layout.simple_spinner_dropdown_item,
            new String[]{"Shuffle series and episodes","Shuffle series, sequential episodes","Chronological","Fully random","Source order"}));
        order.setSelection(Math.max(0, java.util.Arrays.asList(modes).indexOf(saved.order)));
        fields.addView(order);
        action.accept("Save and refresh", () -> {
            guide.cache.set("rules", DirectProvider.json("series", readNumber(series, saved.series),
                "films", readNumber(films, saved.films), "playlistFilms", readNumber(playlists, saved.playlistFilms),
                "singleSeries", single.isChecked(), "playlists", includePlaylists.isChecked(),
                "collections", includeCollections.isChecked(), "order", modes[order.getSelectedItemPosition()]).toString());
            update(guide, true);
            done.run();
        });
        action.accept("Restore defaults", () -> {
            guide.cache.set("rules", "{}");
            update(guide, true);
            done.run();
        });
    }

    private EditText number(android.widget.LinearLayout fields, String label, int value) {
        android.widget.TextView title = new android.widget.TextView(activity);
        title.setText(label);
        fields.addView(title);
        EditText input = new EditText(activity);
        input.setContentDescription(label);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setText(Integer.toString(value));
        fields.addView(input);
        return input;
    }

    private android.widget.CheckBox check(android.widget.LinearLayout fields, String label, boolean value) {
        android.widget.CheckBox input = new android.widget.CheckBox(activity);
        input.setText(label);
        input.setChecked(value);
        fields.addView(input);
        return input;
    }

    private int readNumber(EditText input, int fallback) {
        try { return Math.max(1,Math.min(500,Integer.parseInt(input.getText().toString()))); }
        catch (NumberFormatException ignored) { return fallback; }
    }

    private void notify(String message) {
        android.widget.Toast.makeText(activity,message,android.widget.Toast.LENGTH_LONG).show();
    }

    void signOut(DirectGuide guide) {
        credentials(guide.connection).clear();
        plexAccount(guide.connection).clear();
        selectManaged();
        if (!guide.provider.plex()) sync.execute(() -> {
            try { guide.provider.send("/Sessions/Logout","POST",null); }
            catch (Exception ignored) { }
        });
    }

    private void remove(String id) {
        credentials(id).clear();
        plexAccount(id).clear();
        preferences.edit().remove("connection:" + id).apply();
        if (id.equals(preferences.getString("active",""))) selectManaged();
        activity.deleteDatabase("jellycast-direct-" + id + ".sqlite");
    }

    void close() { sync.shutdown(); }
}
