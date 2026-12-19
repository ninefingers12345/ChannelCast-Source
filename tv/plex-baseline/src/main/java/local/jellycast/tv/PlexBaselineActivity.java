package local.jellycast.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.util.Log;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import org.json.JSONArray;
import org.json.JSONObject;

@androidx.media3.common.util.UnstableApi
public final class PlexBaselineActivity extends Activity {
    private static final String TAG = "PlexBaseline";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private final String device = UUID.randomUUID().toString();
    private LinearLayout form;
    private TextView status;
    private IndependentPlayback playback;
    private MpvComparison mpv;
    private static final int MPV_MODE = -91;
    private static final int SESSION_MODE = -90;
    private static final int[] CHUNK_MIB = {0, 8, 16, 32, -1, -8, -81, -82, SESSION_MODE, MPV_MODE};
    private java.util.concurrent.Future<?> httpRun;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        playback = new IndependentPlayback(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        int inset = (int)(32 * getResources().getDisplayMetrics().density);
        form.setPadding(inset, inset, inset, inset);
        status = new TextView(this);
        status.setTextSize(22);
        status.setText("Plex original-quality baseline");
        form.addView(status);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this);
        scroll.addView(form);
        setContentView(scroll);
        Button link = button("Link Plex account", () -> linkPlex());
        button("Connect to Jellyfin", this::showJellyfin);
        if (!recentReport().isEmpty()) {
            Button diagnostics = new Button(this);
            diagnostics.setText("View last playback error");
            diagnostics.setOnClickListener(view -> {
                String report = recentReport();
                if (report.isEmpty()) {
                    diagnostics.setEnabled(false);
                    status.setText("The previous report has expired.");
                } else showPlaybackReport(report, false);
            });
            form.addView(diagnostics);
        }
        link.requestFocus();
    }

    private String recentReport() {
        android.content.SharedPreferences saved = getPreferences(MODE_PRIVATE);
        String report = saved.getString("lastPlaybackReport", "");
        long recorded = saved.getLong("lastPlaybackReportAt", 0);
        long age = System.currentTimeMillis() - recorded;
        long installed;
        try { installed = getPackageManager().getPackageInfo(getPackageName(), 0).lastUpdateTime; }
        catch (android.content.pm.PackageManager.NameNotFoundException unavailable) { installed = Long.MAX_VALUE; }
        if (age >= 0 && age < 86400000L && recorded >= installed &&
                saved.getInt("lastPlaybackReportBuild", -1) == BuildConfig.VERSION_CODE) return report;
        saved.edit().remove("lastPlaybackReport").remove("lastPlaybackReportAt").remove("lastPlaybackReportBuild").apply();
        return "";
    }

    private Button button(String label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(view -> { button.setEnabled(false); action.run(); });
        form.addView(button);
        return button;
    }

    private void linkPlex() {
        network.execute(() -> {
            try {
                JSONObject pin = DirectProvider.plexPin(device, null);
                long id = Long.parseLong(DirectProvider.field(pin, "id"));
                String code = DirectProvider.field(pin, "code");
                if (!code.matches("[A-Za-z0-9]{4}")) throw new IllegalStateException("Invalid link response");
                runOnUiThread(() -> status.setText("Enter " + code + " at plex.tv/link"));
                poll(id, SystemClock.elapsedRealtime() + 180000);
            } catch (Exception error) { failure("Plex sign-in", error); }
        });
    }

    private void poll(long id, long deadline) {
        handler.postDelayed(() -> network.execute(() -> {
            try {
                if (SystemClock.elapsedRealtime() >= deadline) throw new IllegalStateException("Link expired");
                String token = DirectProvider.plexClaim(device, id, null);
                if (token.isEmpty()) { poll(id, deadline); return; }
                JSONArray resources = DirectProvider.plexServers(device, token, null);
                ArrayList<JSONObject> servers = new ArrayList<>();
                ArrayList<String> labels = new ArrayList<>();
                for (int i = 0; i < resources.length(); i++) {
                    JSONObject row = resources.optJSONObject(i);
                    if (row != null && DirectProvider.field(row, "provides").contains("server")) {
                        servers.add(row);
                        labels.add(DirectProvider.field(row, "name"));
                    }
                }
                if (servers.isEmpty()) throw new IllegalStateException("No Plex servers");
                runOnUiThread(() -> new AlertDialog.Builder(this).setTitle("Select Plex server")
                    .setItems(labels.toArray(new String[0]), (dialog, index) -> selectMedia(servers.get(index)))
                    .setOnCancelListener(dialog -> recreate()).show());
            } catch (Exception error) { failure("Plex server discovery", error); }
        }), 2000);
    }

    private EditText field(String hint, int type) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setSingleLine(true);
        field.setInputType(type);
        form.addView(field);
        return field;
    }

    private static final String[] MODES = {"Automatic", "Local direct only", "Remote direct only",
        "Plex Relay only", "Manual advertised route", "Manual server address"};
    private static final String[] TYPES = {"", "Plex local direct", "Plex remote direct", "Plex Relay", "", ""};

    private void selectMedia(JSONObject server) {
        form.removeAllViews();
        status.setText("Select one Plex item and route");
        form.addView(status);
        android.widget.Spinner mode = new android.widget.Spinner(this);
        mode.setAdapter(new android.widget.ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, MODES));
        form.addView(mode);
        android.widget.Spinner transportMode = new android.widget.Spinner(this);
        transportMode.setAdapter(new android.widget.ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
            new String[]{"Media3 + OkHttp", "Bounded 8 MiB", "Bounded 16 MiB", "Bounded 32 MiB", "Independent HTTP open range", "Independent HTTP 8 MiB ranges",
                "30 min range test · persistent", "30 min range test · fresh", "Plex session direct play (comparison)", "mpv direct play (comparison)"}));
        form.addView(transportMode);
        EditText custom = field("Server address for manual mode", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText item = field("Plex rating key from Get Info", InputType.TYPE_CLASS_NUMBER);
        EditText offset = field("Start offset in seconds (default 0)", InputType.TYPE_CLASS_NUMBER);
        EditText comparison = field("Second Plex rating key (optional health check)", InputType.TYPE_CLASS_NUMBER);
        EditText probeOffset = field("HTTP probe byte offset (default 0)", InputType.TYPE_CLASS_NUMBER);
        CheckBox local = new CheckBox(this);
        local.setText("Allow HTTP on the private local network");
        form.addView(local);
        button("Play original", () -> {
            String id = item.getText().toString().trim();
            String start = offset.getText().toString().trim();
            boolean allowLocal = local.isChecked();
            int selected = mode.getSelectedItemPosition();
            int chunkMiB = CHUNK_MIB[transportMode.getSelectedItemPosition()];
            String otherItem = comparison.getText().toString().trim();
            if (!id.matches("[0-9]{1,16}") || !start.matches("[0-9]{0,8}")) {
                form.getChildAt(form.getChildCount() - 2).setEnabled(true);
                status.setText("Enter a numeric rating key and starting position.");
                return;
            }
            long position = start.isEmpty() ? 0 : Long.parseLong(start) * 1000;
            if (selected == 0) {
                tune(server, id, position, allowLocal, null, MODES[selected], chunkMiB, otherItem);
                return;
            }
            if (selected == MODES.length - 1) {
                try {
                    String origin = ServerAddress.parse(custom.getText().toString().trim(), false);
                    if (origin.startsWith("http:") && !allowLocal)
                        throw new IllegalArgumentException("Local HTTP requires consent");
                    tune(server, id, position, allowLocal, new Route(origin,
                        DirectProvider.plexRouteForOrigin(server, origin, false)), MODES[selected], chunkMiB, otherItem);
                } catch (IllegalArgumentException invalid) {
                    status.setText("Enter an HTTPS address or allow private local HTTP.");
                    form.getChildAt(form.getChildCount() - 2).setEnabled(true);
                }
                return;
            }
            ArrayList<Route> routes = advertised(server, allowLocal);
            if (!TYPES[selected].isEmpty()) for (int i = routes.size() - 1; i >= 0; i--) {
                if (!TYPES[selected].equals(routes.get(i).type)) routes.remove(i);
            }
            if (routes.isEmpty()) {
                status.setText("No eligible connections for " + MODES[selected]);
                form.getChildAt(form.getChildCount() - 2).setEnabled(true);
                return;
            }
            String[] labels = new String[routes.size()];
            for (int i = 0; i < labels.length; i++) labels[i] = routes.get(i).label();
            new AlertDialog.Builder(this).setTitle("Lock playback to one route")
                .setItems(labels, (dialog, index) -> tune(server, id, position, allowLocal, routes.get(index), MODES[selected], chunkMiB, otherItem))
                .setOnCancelListener(dialog -> form.getChildAt(form.getChildCount() - 2).setEnabled(true)).show();
        });
        button("Audit advertised routes over HTTP", () -> {
            String id = item.getText().toString().trim();
            String requested = probeOffset.getText().toString().trim();
            boolean allowLocal = local.isChecked();
            if (!id.matches("[0-9]{1,16}") || !requested.matches("[0-9]{0,18}")) {
                status.setText("Enter a numeric rating key and byte offset.");
                form.getChildAt(form.getChildCount() - 1).setEnabled(true);
                return;
            }
            audit(server, id, requested.isEmpty() ? "none" : "bytes=" + requested + "-", allowLocal);
        });
        item.requestFocus();
    }

    private static final class Route {
        final String origin, type;

        Route(String origin, String type) { this.origin = origin; this.type = type; }

        String label() {
            java.net.URI uri = java.net.URI.create(origin);
            String host = uri.getHost();
            String hostType = host.endsWith(".plex.direct") ? "plex.direct" :
                ServerAddress.privateAddress(host) ? "private address" : "other hostname/address";
            int port = uri.getPort() == -1 ? ("https".equals(uri.getScheme()) ? 443 : 80) : uri.getPort();
            return type + " · " + uri.getScheme() + ":" + port + " · " + hostType +
                " · " + Integer.toHexString(origin.hashCode());
        }
    }

    private static ArrayList<Route> advertised(JSONObject server, boolean allowLocal) {
        JSONArray entries = DirectProvider.array(server, "connections");
        ArrayList<Route> routes = new ArrayList<>();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < entries.length(); i++) {
            JSONObject entry = entries.optJSONObject(i);
            String type = DirectProvider.plexRouteClass(entry);
            try {
                String origin = ServerAddress.parse(DirectProvider.field(entry, "uri"), false);
                if (origin.startsWith("http:") && (!allowLocal || server.optBoolean("httpsRequired") ||
                        !"Plex local direct".equals(type))) continue;
                if (seen.add(origin)) routes.add(new Route(origin, type));
            } catch (IllegalArgumentException invalid) { /* Unsupported URI. */ }
        }
        return routes;
    }

    private void tune(JSONObject server, String id, long position, boolean allowLocal, Route route, String mode, int chunkMiB, String otherItem) {
        status.setText("Checking selected Plex route…");
        network.execute(() -> {
            try {
                DirectProvider provider = (route == null
                    ? DirectProvider.plexConnect(server, device, null, allowLocal, "", chunkMiB == SESSION_MODE || chunkMiB == MPV_MODE)
                    : DirectProvider.plexConnectAt(server, device, route.origin, null)).provider;
                DirectProvider.Playback media = provider.play(id, false);
                String label = new Route(provider.origin, provider.plexRoute).label();
                Log.i(TAG, "selection=" + mode + " API=" + label + " media=" + label +
                    " eligible_routes=" + advertised(server, allowLocal).size() + " media_fallback=false");
                runOnUiThread(() -> { if (!isDestroyed()) play(provider, media, position, chunkMiB, otherItem); });
            } catch (Exception error) { failure("Plex original playback setup", error); }
        });
    }

    private void audit(JSONObject server, String id, String range, boolean allowLocal) {
        status.setText("Checking Plex identity, library access and selected media…");
        network.execute(() -> {
            ArrayList<Route> routes = advertised(server, allowLocal);
            int advertised = DirectProvider.array(server, "connections").length();
            StringBuilder result = new StringBuilder().append("Advertised: ").append(advertised)
                .append(" · Eligible unique origins: ").append(routes.size()).append('\n');
            for (Route route : routes) {
                if (Thread.currentThread().isInterrupted()) return;
                boolean api = false;
                String media = "not checked";
                try {
                    DirectProvider provider = DirectProvider.plexConnectAt(server, device, route.origin, null).provider;
                    api = true;
                    DirectProvider.Playback part = provider.play(id, false);
                    media = provider.probeOriginalMedia(part.path, range) ? "readable" : "rejected";
                } catch (Exception error) {
                    media = error instanceof DirectProvider.Rejected
                        ? "HTTP " + ((DirectProvider.Rejected)error).status : error.getClass().getSimpleName();
                }
                String row = route.label() + " · API " + (api ? "verified" : "unavailable") + " · media " + media;
                Log.i(TAG, "route_audit " + row);
                result.append('\n').append(row);
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                form.getChildAt(form.getChildCount() - 1).setEnabled(true);
                status.setText("Route audit complete");
                new AlertDialog.Builder(this).setTitle("Plex route audit").setMessage(result.toString())
                    .setNeutralButton("Copy", (dialog, which) -> {
                        android.content.ClipboardManager clipboard =
                            (android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
                        if (clipboard != null) clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Plex route audit", result));
                    }).setPositiveButton("Done", null).show();
            });
        });
    }
    private void showJellyfin() {
        form.removeAllViews();
        status.setText("Jellyfin original-quality baseline");
        form.addView(status);
        EditText origin = field("Server URL", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText user = field("Username", InputType.TYPE_CLASS_TEXT);
        EditText password = field("Password", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        EditText item = field("Jellyfin item ID", InputType.TYPE_CLASS_TEXT);
        EditText offset = field("Start offset in seconds", InputType.TYPE_CLASS_NUMBER);
        button("Play original", () -> {
            String server = origin.getText().toString().trim();
            String username = user.getText().toString();
            String secret = password.getText().toString();
            password.getText().clear();
            String id = item.getText().toString().trim();
            String start = offset.getText().toString().trim();
            network.execute(() -> {
                try {
                    if (!id.matches("[a-fA-F0-9]{32}") || !start.matches("[0-9]{0,8}"))
                        throw new IllegalArgumentException("Invalid item or start offset");
                    DirectProvider provider = new DirectProvider("jellyfin", server, "Jellyfin", "", device, "", false)
                        .jellyfinLogin(username, secret);
                    DirectProvider.Playback media = provider.play(id, false);
                    long position = start.isEmpty() ? 0 : Long.parseLong(start) * 1000;
                    runOnUiThread(() -> { if (!isDestroyed() && !isFinishing()) play(provider, media, position, 0, ""); });
                } catch (Exception error) { failure("Jellyfin original playback setup", error); }
            });
        });
        origin.requestFocus();
    }

    private void play(DirectProvider provider, DirectProvider.Playback media, long position, int chunkMiB, String otherItem) {
        if (chunkMiB == MPV_MODE) {
            mpv = new MpvComparison(this, provider, media, position, report -> {
                if (isFinishing() || isDestroyed()) return;
                storeReport(report);
                showPlaybackReport(report, true);
            });
            setContentView(mpv);
            return;
        }
        boolean plexSession = chunkMiB == SESSION_MODE;
        if (chunkMiB < 0 && !plexSession) {
            runIndependentHttp(provider, media, chunkMiB, otherItem);
            return;
        }
        setContentView(playback.start(provider, media, position, plexSession ? 0 : chunkMiB, plexSession, (report, failedOffset) -> {
            storeReport(report);
            AlertDialog dialog = showPlaybackReport(report + (provider.plex() ? "\n\nChecking the same endpoint…" : ""), true);
            if (!provider.plex()) return;
            network.execute(() -> {
                String completed = report + "\n\n" + PlexEndpointCheck.run(provider, media, failedOffset, otherItem);
                runOnUiThread(() -> {
                    if (getPreferences(MODE_PRIVATE).getString("lastPlaybackReport", "").equals(report))
                        storeReport(completed);
                    if (isDestroyed() || isFinishing()) return;
                    if (dialog.isShowing()) {
                        dialog.dismiss();
                        showPlaybackReport(completed, true);
                    }
                });
            });
        }));
    }

    private void storeReport(String report) {
        getPreferences(MODE_PRIVATE).edit().putString("lastPlaybackReport", report)
            .putLong("lastPlaybackReportAt", System.currentTimeMillis())
            .putInt("lastPlaybackReportBuild", BuildConfig.VERSION_CODE).apply();
    }

    private void runIndependentHttp(DirectProvider provider, DirectProvider.Playback media, int transportMode, String otherItem) {
        form.removeAllViews();
        status.setText("Starting independent HTTP at 3 Mbps from byte zero…");
        form.addView(status);
        button("Stop HTTP test", () -> { if (httpRun != null) httpRun.cancel(true); });
        httpRun = network.submit(() -> {
            IndependentHttpRun.Progress progress = message -> runOnUiThread(() -> {
                if (!isDestroyed() && !isFinishing()) status.setText(message);
            });
            String result = transportMode == -81 || transportMode == -82
                ? RangeTransportRun.run(provider, media, otherItem, transportMode == -82, progress)
                : IndependentHttpRun.run(provider, media, transportMode == -8, progress);
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                httpRun = null;
                getPreferences(MODE_PRIVATE).edit().putString("lastPlaybackReport", result)
                    .putLong("lastPlaybackReportAt", System.currentTimeMillis())
                    .putInt("lastPlaybackReportBuild", BuildConfig.VERSION_CODE).apply();
                showPlaybackReport(result, true);
            });
        });
    }

    private AlertDialog showPlaybackReport(String report, boolean failed) {
        return new AlertDialog.Builder(this).setTitle(failed ? "Playback stopped · HTTP diagnostics" : "Last playback error")
            .setMessage(report)
            .setNeutralButton("Copy report", (dialog, which) -> {
                android.content.ClipboardManager clipboard =
                    (android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
                if (clipboard != null) clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Playback Lab diagnostics", report));
                if (failed) recreate();
            }).setPositiveButton("Done", (dialog, which) -> { if (failed) recreate(); })
            .setOnCancelListener(dialog -> { if (failed) recreate(); }).show();
    }

    private void failure(String stage, Exception error) {
        Log.w(TAG, stage + " failed: " + error.getClass().getSimpleName());
        runOnUiThread(() -> {
            if (!isDestroyed() && !isFinishing()) new AlertDialog.Builder(this).setTitle(stage)
                .setMessage("Check server access, the selected route and media ID.")
                .setPositiveButton("Start over", (dialog, which) -> recreate()).show();
        });
    }

    @Override protected void onStop() {
        if (mpv != null) {
            mpv.stop();
            mpv = null;
        }
        if (httpRun != null) httpRun.cancel(true);
        playback.stop(IndependentPlayback.Release.ACTIVITY_BACKGROUND);
        super.onStop();
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        network.shutdownNow();
        playback.stop(IndependentPlayback.Release.ACTIVITY_DESTROYED);
        super.onDestroy();
    }
}
