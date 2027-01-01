package local.jellycast.tv;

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
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable guideMonitor;

    DirectSetup(MainActivity activity) {
        this.activity = activity;
        plexFixture = BuildConfig.DEBUG ? activity.getIntent().getStringExtra("jellycast.plexFixture") : null;
        preferences = activity.getSharedPreferences("jellycast-connections", Context.MODE_PRIVATE);
        String saved = preferences.getString("device", "");
        device = saved.isEmpty() ? UUID.randomUUID().toString() : saved;
        if (saved.isEmpty()) preferences.edit().putString("device",device).apply();
    }

    boolean hasActive() { return !preferences.getString("active", "").isEmpty(); }
    void selectManaged() {
        cancelGuideMonitor();
        preferences.edit().remove("active").apply();
    }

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
                boolean homeProfile = preferences.contains("plexHomeGroup:" + id) || preferences.contains("plexHomeMember:" + id);
                if (homeProfile && "Plex".equals(provider)) {
                    activity.button("Reauthorise " + name + " · " + provider, this::plex);
                } else activity.button(name + "  ·  " + provider, () -> open(id));
                activity.button("Remove " + name, () -> TvTheme.dialog(activity).setTitle("Remove " + name + "?")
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
        activity.startupConnection("Restoring your channels…", 1200, reporter -> {
            return restoreSavedConnection(id, false);
        }, result -> {
            DirectGuide guide = (DirectGuide)result;
            if (guide.ready()) {
                activate(guide);
                // Let the saved guide render before starting catalogue or route checks.
                activity.after(1500, () -> {
                    if (!activity.usesDirect(guide) || activity.isFinishing()) return;
                    if (guide.provider.plex()) checkSavedPlex(guide);
                    else resume(guide);
                });
            } else if (activity.startsInMediaBrowser()) {
                activate(guide);
                activity.after(1500, () -> {
                    if (activity.canRefreshDirect(guide)) syncLibraries(guide, null, false);
                });
            } else recoverSavedGuide(guide);
        });
    }

    private DirectGuide restoreSavedConnection(String id, boolean verifyProfile) throws Exception {
        JSONObject config = config(id);
        String origin = config.getString("origin");
        String token = credentials(id).read(origin);
        if (token == null) throw new IllegalStateException("This media server needs a new sign-in.");
        DirectProvider provider = new DirectProvider(config.getString("kind"), origin, config.getString("name"),
            config.getString("user"), device, token, BuildConfig.DEBUG);
        provider.restorePlexRoute(config.optString("plexRoute"));
        provider.jellyfinProfileName = config.optString("profileName");
        if (verifyProfile) provider.verifyJellyfinProfile();
        try { return new DirectGuide(activity, id, provider); }
        catch (android.database.sqlite.SQLiteException damaged) {
            activity.logGuideFailure("open", provider.kind, damaged);
            throw new IllegalStateException("The saved guide database could not be opened. ChannelCast kept it so your settings can be recovered.");
        }
    }

    android.app.AlertDialog showBrowserAccounts(DirectGuide current) {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        for (String key : new java.util.TreeSet<>(preferences.getAll().keySet())) {
            if (!key.startsWith("connection:")) continue;
            String id = key.substring("connection:".length());
            if (id.equals(current.connection)) continue;
            try {
                JSONObject saved = config(id);
                String name = saved.optString("name", "Media server");
                String origin = saved.getString("origin");
                if (current.provider.plex() || !"jellyfin".equals(saved.optString("kind")) || !credentials(id).hasStoredLogin()) continue;
                String profile = saved.optString("profileName").strip();
                String identifier = saved.optString("user");
                String hint = profile.isEmpty() && name.equals(current.provider.name) && identifier.length() >= 4
                    ? " · …" + identifier.substring(identifier.length() - 4) : "";
                labels.add((profile.isEmpty() ? name : profile + " · " + name) + " · " +
                    android.net.Uri.parse(origin).getHost() + hint);
                actions.add(() -> activity.load(() -> restoreSavedConnection(id, true), result -> {
                    if (!activity.usesDirect(current)) return;
                    DirectGuide guide = (DirectGuide)result;
                    preferences.edit().putString("active", guide.connection).apply();
                    activity.connectBrowserAccount(guide);
                    monitor(guide);
                }));
            } catch (Exception invalid) { /* Ignore invalid stored connection entries. */ }
        }
        if (current.provider.plex()) {
            labels.add("Switch Plex Home profile");
            actions.add(() -> showPlexHome(current));
        }
        labels.add("Add another account");
        actions.add(() -> { if (current.provider.plex()) plex(); else jellyfinSignIn(current.provider.origin); });
        labels.add("Sign out");
        actions.add(() -> TvTheme.dialog(activity).setTitle("Sign out of " + current.provider.name + "?")
            .setNegativeButton("Cancel", null).setPositiveButton("Sign out", (dialog, which) -> activity.signOut()).show());
        return activity.showBrowserAccountMenu(browserProfileName(current), labels, actions);
    }

    String browserProfileName(DirectGuide guide) {
        if (!guide.provider.plex() && !guide.provider.jellyfinProfileName.isBlank()) return guide.provider.jellyfinProfileName;
        return preferences.getString("plexHomeLabel:" + guide.connection, guide.provider.name);
    }

    String browserProfilePhoto(DirectGuide guide) {
        return preferences.getString("plexHomePhoto:" + guide.connection, "");
    }
    String browserProfileScope(DirectGuide guide) {
        String group = preferences.getString("plexHomeGroup:" + guide.connection, guide.connection);
        return group.equals(guide.connection) ? "" : ":profile:" + guide.connection;
    }

    private void showPlexHome(DirectGuide current) {
        activity.load(() -> {
            String account = plexAccount(current.connection).read("https://plex.tv");
            if (account == null) throw new IllegalStateException("Reconnect Plex to use Plex Home.");
            return DirectProvider.plexHomeMembers(device, account, plexFixture);
        }, result -> {
            if (!activity.usesDirect(current)) return;
            List<String> labels = new ArrayList<>();
            List<Runnable> actions = new ArrayList<>();
            for (Object value : (List<?>)result) {
                DirectProvider.PlexHomeMember member = (DirectProvider.PlexHomeMember)value;
                labels.add(member.title() + (member.managed() ? " · Managed" : "") + (member.protectedPin() ? " · PIN" : ""));
                actions.add(() -> choosePlexHome(current, member));
            }
            if (labels.isEmpty()) activity.message("Plex found no available Home profiles.");
            else activity.showBrowserAccountMenu("Plex Home", labels, actions)
                .setOnCancelListener(ignored -> { if (activity.usesDirect(current)) showBrowserAccounts(current); });
        });
    }

    private void choosePlexHome(DirectGuide current, DirectProvider.PlexHomeMember member) {
        if (!member.protectedPin()) {
            switchPlexProfile(current, member, "");
            return;
        }
        EditText pin = new EditText(activity);
        pin.setSingleLine(true);
        pin.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pin.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(4)});
        pin.setHint("Four-digit PIN");
        var dialog = TvTheme.dialog(activity).setTitle(member.title()).setView(pin)
            .setNegativeButton("Cancel", null).setPositiveButton("Switch", null).create();
        dialog.show();
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(ignored -> {
            String code = pin.getText().toString();
            if (!code.matches("[0-9]{4}")) { pin.setError("Enter four digits"); return; }
            pin.setText("");
            dialog.dismiss();
            switchPlexProfile(current, member, code);
        });
        dialog.setOnDismissListener(ignored -> pin.setText(""));
        pin.requestFocus();
    }

    private void switchPlexProfile(DirectGuide current, DirectProvider.PlexHomeMember member, String pin) {
        activity.load(() -> {
            String account = plexAccount(current.connection).read("https://plex.tv");
            if (account == null) throw new IllegalStateException("Reconnect Plex to switch Home profiles.");
            String group = preferences.getString("plexHomeGroup:" + current.connection, current.connection);
            String original = preferences.getString("plexHomeMember:" + group, "");
            if (original.isEmpty()) original = DirectProvider.plexHomeIdentity(device, account, plexFixture);
            String nextToken;
            try { nextToken = DirectProvider.switchPlexHome(device, account, member, pin, plexFixture); }
            catch (DirectProvider.Rejected rejected) {
                if (member.protectedPin() && (rejected.status == 401 || rejected.status == 403))
                    throw new IllegalStateException("Plex rejected the PIN or sign-in. Try again.");
                throw rejected;
            }
            JSONArray servers = DirectProvider.plexServers(device, nextToken, plexFixture);
            DirectProvider.Connected match = null;
            for (int i = 0; i < servers.length(); i++) {
                JSONObject server = servers.optJSONObject(i);
                if (!current.provider.user.equals(DirectProvider.field(server, "clientIdentifier"))) continue;
                match = DirectProvider.plexConnect(server, device, plexFixture,
                    preferences.getBoolean(plexLanKey(server), false) || current.provider.origin.startsWith("http://"));
                break;
            }
            if (match == null) throw new IllegalStateException("This Plex profile cannot access the current server.");
            String id = original.equals(member.id()) ? group :
                UUID.nameUUIDFromBytes(("plex-home:" + group + ":" + member.id()).getBytes(StandardCharsets.UTF_8)).toString();
            DirectGuide guide = new DirectGuide(activity, id, match.provider);
            if (guide.browserLibraries().length() == 0) guide.cache.set("libraries", match.libraries.toString());
            if (!preferences.edit().putString("plexHomeMember:" + group, original)
                .putString("plexHomeGroup:" + id, group).putString("plexHomeLabel:" + id, member.title())
                .putString("plexHomePhoto:" + id, member.photo()).commit())
                throw new IllegalStateException("The TV could not save the Plex Home profile.");
            savePlexEndpoint(id, match.provider, nextToken);
            return guide;
        }, result -> {
            if (!activity.usesDirect(current)) return;
            DirectGuide guide = (DirectGuide)result;
            preferences.edit().putString("active", guide.connection).apply();
            activity.connectBrowserAccount(guide);
            monitor(guide);
            if (!guide.ready()) activity.after(1500, () -> {
                if (activity.canRefreshDirect(guide)) syncLibraries(guide, null, false);
            });
        });
    }
    private void recoverSavedGuide(DirectGuide guide) {
        activity.startupConnection("Recovering your programme guide…", 200, reporter -> {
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
    }

    void plex() { plex(plexFixture == null); }

    private void plex(boolean scan) {
        linkingAccount = null;
        activity.screen("Connect to Plex", this::welcome);
        activity.heading(scan ? "Scan with your phone, then approve ChannelCast on Plex." :
            "Open plex.tv/link on a phone or computer and enter the code.", TvTheme.DESCRIPTION, TvTheme.secondary());
        activity.button("Get a new code", () -> plex(scan)).requestFocus();
        activity.button(scan ? "Use a manual code" : "Scan a QR code", () -> plex(!scan));
        activity.load(() -> plexStage("pin_generation", () -> DirectProvider.plexPin(device, plexFixture, scan)), result -> {
            JSONObject pin = (JSONObject)result;
            long id = pin.optLong("id");
            String code = DirectProvider.field(pin, "code");
            if (id <= 0 || !code.matches(scan ? "[A-Za-z0-9_-]{4,256}" : "[A-Za-z0-9]{4}")) {
                activity.message("Plex did not return a valid activation code.");
                return;
            }
            if (scan) {
                String url = "https://app.plex.tv/auth#?clientID=" + android.net.Uri.encode(device) +
                    "&code=" + android.net.Uri.encode(code) + "&context%5Bdevice%5D%5Bproduct%5D=ChannelCast";
                showPlexQr(url);
            } else {
                activity.heading(code, TvTheme.HEADING, TvTheme.accent());
            }
            long expires = android.os.SystemClock.elapsedRealtime() +
                Math.max(1, Math.min(1800, pin.optLong("expiresIn", 150))) * 1000;
            pollPlex(id, activity.screenGeneration(), expires);
        });
    }

    private void showPlexQr(String url) {
        activity.load(() -> {
            var qr = new com.google.zxing.qrcode.QRCodeWriter().encode(url, com.google.zxing.BarcodeFormat.QR_CODE, 360, 360);
            int width = qr.getWidth(), height = qr.getHeight();
            int[] pixels = new int[width * height];
            for (int y = 0; y < height; y++)
                for (int x = 0; x < width; x++)
                    pixels[y * width + x] = qr.get(x, y) ? android.graphics.Color.BLACK : android.graphics.Color.WHITE;
            return android.graphics.Bitmap.createBitmap(pixels, width, height, android.graphics.Bitmap.Config.ARGB_8888);
        }, result -> {
            android.widget.ImageView image = new android.widget.ImageView(activity);
            image.setContentDescription("Plex sign-in QR code");
            image.setImageBitmap((android.graphics.Bitmap)result);
            int size = Math.round(185 * activity.getResources().getDisplayMetrics().density);
            var box = new android.widget.LinearLayout.LayoutParams(size, size);
            box.topMargin = Math.round(16 * activity.getResources().getDisplayMetrics().density);
            image.setLayoutParams(box);
            activity.addSetupControl(image);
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
            activity.button("Allow HTTP on my local network", () -> TvTheme.dialog(activity)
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
                    String homeRoot = preferences.getString("plexHomeGroup:" + id, id);
                    if (!homeRoot.equals(id)) continue;
                    JSONObject previous = config(id);
                    if (!"plex".equals(previous.optString("kind")) || !connected.provider.user.equals(previous.optString("user"))) continue;
                    String oldOrigin = previous.optString("origin");
                    String oldAccess = credentials(id).read(oldOrigin);
                    String oldAccount = plexAccount(id).read("https://plex.tv");
                    if (!connected.provider.token.equals(oldAccess) && !account.equals(oldAccount)) continue;
                    String homeMember = preferences.getString("plexHomeMember:" + id, "");
                    if (!homeMember.isEmpty() && !homeMember.equals(DirectProvider.plexHomeIdentity(device, account, plexFixture)))
                        continue;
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
        if (!plexAccount(id).save("https://plex.tv", account))
            throw new IllegalStateException("The TV could not save the Plex account securely.");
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

    String browserPlexAccount(DirectGuide guide) {
        return guide.provider.plex() ? plexAccount(guide.connection).read("https://plex.tv") : null;
    }

    boolean browserHasPlexWatchlist(DirectGuide guide) {
        return guide.provider.plex() && plexAccount(guide.connection).read("https://plex.tv") != null;
    }

    void setBrowserPlexWatchlist(DirectGuide guide, String item, boolean add) throws Exception {
        String account = plexAccount(guide.connection).read("https://plex.tv");
        if (account == null) throw new IllegalStateException("Reconnect your Plex account to use Watchlist.");
        guide.provider.setBrowserWatchlist(item, account, add);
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
        activity.startupConnection("Retrieving media libraries…", 200, reporter -> {
            reporter.update(provider.name, 0, 0);
            return provider.libraries();
        }, value -> showLibraries(provider, (JSONArray)value));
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
        String[] categories = {"Movie genres", "TV genres", "Playlist", "Collection", "Networks", "Seasonal", "Categories", "Series"};
        String[] labels = {"Movie genres", "TV genres", "Playlists", "Collections", "Networks", "Seasonal", "Categories", "Series"};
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
        cancelGuideMonitor();
        guideMonitor = () -> {
            if (!activity.usesDirect(guide) || activity.isFinishing()) return;
            refreshIfNeeded(guide);
            monitor(guide);
        };
        main.postDelayed(guideMonitor, 60 * 60 * 1000);
    }

    private void cancelGuideMonitor() {
        if (guideMonitor != null) main.removeCallbacks(guideMonitor);
        guideMonitor = null;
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

    static final String[] GENERATED_SETTINGS = {"Channel names and visibility", "Guide filters",
        "Generation and scheduling", "Refresh catalogue"};

    void manage(DirectGuide guide) {
        if (guide != null) activity.new SettingsPanels(guide, 0).show();
    }

    void generatedSettings(MainActivity.SettingsPanels panel, DirectGuide guide, int category) {
        switch (category) {
            case 0 -> generatedChannels(panel, guide);
            case 1 -> filters(panel, guide);
            case 2 -> showRuleFields(guide, panel.fields(), panel::row, () -> panel.redraw(true));
            case 3 -> {
                panel.text(syncSummary(guide));
                panel.row("Refresh catalogue", () -> {
                    update(guide, true);
                    panel.redraw(true);
                });
            }
        }
    }

    private void filters(MainActivity.SettingsPanels panel, DirectGuide guide) {
        JSONArray rows = guide.directory();
        List<String> choices = new ArrayList<>();
        choices.add("All channels");
        choices.add("Favourites");
        for (int i = 0; i < rows.length(); i++) {
            String category = rows.optJSONObject(i).optString("category");
            if (!category.isEmpty() && !choices.contains(category)) choices.add(category);
        }
        String saved = Boolean.parseBoolean(guide.cache.value("guideFavourites", "false")) ? "Favourites" :
            guide.cache.value("guideCategory", "");
        int current = Math.max(0, choices.indexOf(saved));
        for (int i = 0; i < choices.size(); i++) {
            int index = i;
            String choice = choices.get(i);
            String label = choice;
            panel.row(panel.choice(label, index == current), () -> {
                guide.cache.set("guideFavourites", Boolean.toString(index == 1));
                guide.cache.set("guideCategory", index <= 1 ? "" : choice);
                activity.directUpdated(guide);
                panel.redraw(true);
            });
        }
    }

    String syncSummary(DirectGuide guide) {
        long synced = Long.parseLong(guide.cache.value("synced", "0"));
        String date = synced == 0 ? "Never" : java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(synced));
        return guide.provider.name + "\nLast successful sync: " + date +
            (refreshing ? "\nSynchronising now" : "\nNo sync in progress");
    }

    private void generatedChannels(MainActivity.SettingsPanels panel, DirectGuide guide) {
        JSONArray directory = guide.directory();
        List<JSONObject> sorted = new ArrayList<>();
        for (int i = 0; i < directory.length(); i++) {
            JSONObject channel = directory.optJSONObject(i);
            if (channel != null) sorted.add(channel);
        }
        sorted.sort((left, right) -> {
            int name = ChannelOrdering.compareNames(left.optString("name"), right.optString("name"));
            return name != 0 ? name : left.optString("id").compareTo(right.optString("id"));
        });
        for (JSONObject channel : sorted) {
            String name = channel.optString("name");
            panel.row((channel.optBoolean("favourite") ? "★  " : "") + name +
                (channel.optBoolean("enabled", true) ? "" : "  ·  Hidden"),
                () -> panel.open(name, () -> editGeneratedChannel(panel, guide, channel)));
        }
        if (sorted.isEmpty()) panel.text("No channels available.");
    }

    private void editGeneratedChannel(MainActivity.SettingsPanels panel, DirectGuide guide, JSONObject channel) {
        android.widget.LinearLayout fields = panel.fields();
        EditText name = new EditText(activity);
        name.setSingleLine(true);
        name.setTextColor(TvTheme.primary());
        name.setContentDescription("Channel name");
        name.setText(channel.optString("name"));
        fields.addView(name);
        android.widget.CheckBox enabled = check(fields, "Show in guide", channel.optBoolean("enabled", true));
        android.widget.CheckBox favourite = check(fields, "Favourite", channel.optBoolean("favourite"));
        android.widget.CheckBox moveFirst = check(fields, "Move to top", false);
        String id = channel.optString("id");
        boolean playlist = "Playlist".equals(channel.optString("category"));
        boolean television = channel.optBoolean("television");
        String[] modes = playlist ? new String[]{"source","random"} : television ?
            new String[]{"shuffle","sequential","chronological","random"} : new String[]{"random","chronological"};
        String[] labels = playlist ? new String[]{"Original playlist order","Random playlist order"} : television ?
            new String[]{"Shuffle shows and episodes","Shuffle shows, sequential episodes","Chronological","Fully random"} :
            new String[]{"Random","Chronological"};
        int initialOrder = Math.max(0, java.util.Arrays.asList(modes).indexOf(guide.channelOrder(id)));
        android.widget.Spinner order = new android.widget.Spinner(activity);
        order.setContentDescription("Programme order");
        order.setAdapter(new android.widget.ArrayAdapter<>(activity, android.R.layout.simple_spinner_dropdown_item, labels));
        order.setSelection(initialOrder);
        fields.addView(order);
        panel.row("Save channel settings", () -> {
            String newName = name.getText().toString().trim();
            guide.configure(id, newName.isEmpty() ? channel.optString("name") : newName,
                enabled.isChecked(), favourite.isChecked(), moveFirst.isChecked());
            String selectedOrder = modes[order.getSelectedItemPosition()];
            if (order.getSelectedItemPosition() != initialOrder && !selectedOrder.equals(guide.channelOrder(id)))
                activity.refreshChannelSchedules(id, selectedOrder);
            else activity.directUpdated(guide);
            panel.onBackPressed();
        });
        if (!channel.optBoolean("generated", true)) return;
        panel.row("Edit programmes", () -> openGeneratedSelection(panel, guide, channel, null));
        panel.row("Add programmes from library", () -> panel.open("Find compatible programmes", () -> {
            EditText query = new EditText(activity);
            query.setSingleLine(true);
            query.setTextColor(TvTheme.primary());
            query.setHintTextColor(TvTheme.secondary());
            query.setHint("Title or series name");
            panel.fields().addView(query);
            panel.row("Search", () -> openGeneratedSelection(panel, guide, channel, query.getText().toString()));
        }));
        panel.row("Restore source programmes", () -> panel.open("Restore source programmes?", () -> {
            panel.text("This resets the included programmes and removes manual additions from this channel.");
            panel.row("Cancel", panel::onBackPressed);
            panel.row("Restore", () -> {
                Object page = panel.pageKey();
                activity.load(() -> { guide.restoreGeneratedContent(id); return id; }, result -> {
                    activity.directUpdated(guide);
                    notify("Source programmes restored.");
                    if (panel.displaying(page)) panel.onBackPressed();
                });
            });
        }));
    }

    private void openGeneratedSelection(MainActivity.SettingsPanels panel, DirectGuide guide,
                                        JSONObject channel, String query) {
        String id = channel.optString("id");
        boolean adding = query != null;
        JSONArray[] entries = {null};
        boolean[][] selected = {null};
        panel.open(adding ? "Add programmes" : "Edit programmes", () -> {
            if (entries[0] == null) {
                panel.text("Loading programmes…");
                return;
            }
            if (entries[0].length() == 0) {
                panel.text(adding ? "No compatible programmes matched that title." : "No generated programmes to edit.");
                panel.row("Back", panel::onBackPressed);
                return;
            }
            for (int i = 0; i < entries[0].length(); i++) {
                int index = i;
                panel.row(panel.choice(entries[0].optJSONObject(i).optString("title"), selected[0][i]), () -> {
                    selected[0][index] = !selected[0][index];
                    panel.redraw(true);
                });
            }
            panel.row("Select all", () -> { java.util.Arrays.fill(selected[0], true); panel.redraw(true); });
            panel.row("Clear selection", () -> { java.util.Arrays.fill(selected[0], false); panel.redraw(true); });
            panel.row(adding ? "Add selected" : "Save programmes", () -> {
                boolean any = false;
                for (boolean value : selected[0]) any |= value;
                if (!any) { notify("Select at least one programme."); return; }
                boolean[] saved = selected[0].clone();
                Object page = panel.pageKey();
                activity.load(() -> {
                    if (adding) guide.addGeneratedContent(id, entries[0], saved);
                    else guide.saveGeneratedContent(id, entries[0], saved);
                    return id;
                }, result -> {
                    activity.directUpdated(guide);
                    notify("Channel programmes saved.");
                    if (panel.displaying(page)) {
                        panel.onBackPressed();
                        if (adding) panel.onBackPressed();
                    }
                });
            });
        });
        Object page = panel.pageKey();
        activity.load(() -> adding ? guide.compatibleGeneratedContent(id, query) : guide.generatedContent(id), result -> {
            if (!panel.displaying(page)) return;
            entries[0] = (JSONArray)result;
            selected[0] = new boolean[entries[0].length()];
            if (!adding) for (int i = 0; i < selected[0].length; i++)
                selected[0][i] = entries[0].optJSONObject(i).optBoolean("included");
            panel.redraw(true);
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

    boolean isRefreshing() { return refreshing; }

    private void syncLibraries(DirectGuide guide, JSONArray choice, boolean manual) {
        if (!activity.usesDirect(guide)) return;
        if (refreshing || activity.guideRefreshRunning()) {
            if (manual) notify("A guide or library update is already running.");
            return;
        }
        refreshing = true;
        if (manual) activity.showGuideProgress("Checking for library updates…");
        sync.execute(() -> {
            try {
                guide.refresh(choice == null ? libraries(guide) : choice, settings(guide), (stage, complete, total) -> {
                    if (manual && (complete == 0 || complete == total || complete % 100 == 0))
                        activity.runOnUiThread(() -> {
                            if (activity.usesDirect(guide)) activity.showGuideProgress(stage);
                        });
                });
                if (choice != null) guide.cache.set("libraries", choice.toString());
                activity.runOnUiThread(() -> {
                    refreshing = false;
                    activity.directUpdated(guide);
                    if (manual && activity.usesDirect(guide)) {
                        activity.showGuideProgress("Libraries synchronised.");
                        notify("Libraries synchronised.");
                    }
                });
            } catch (Exception error) {
                activity.runOnUiThread(() -> {
                    refreshing = false;
                    activity.logGuideFailure("sync", guide.provider.kind, error);
                    if (manual && activity.usesDirect(guide)) {
                        activity.showGuideProgress(activity.guideFailureMessage(error, guide.provider.kind));
                        activity.showGuideRefreshFailure(error, guide.provider.kind, () -> syncLibraries(guide, choice, true));
                    }
                });
            }
        });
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
        String[] modes = {"shuffle","sequential","chronological","random","source","unique"};
        android.widget.Spinner order = new android.widget.Spinner(activity);
        order.setContentDescription("Programme order");
        order.setAdapter(new android.widget.ArrayAdapter<>(activity, android.R.layout.simple_spinner_dropdown_item,
            new String[]{"Shuffle series and episodes","Shuffle series, sequential episodes","Chronological","Fully random","Source order","Shuffle without repeats"}));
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

    void close() {
        cancelGuideMonitor();
        sync.shutdown();
    }
}
