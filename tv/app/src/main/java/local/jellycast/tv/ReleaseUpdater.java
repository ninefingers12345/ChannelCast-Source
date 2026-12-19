package local.jellycast.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import javax.net.ssl.HttpsURLConnection;

final class ReleaseUpdater {
    private static final String APK = "ChannelCast-TV.apk";
    private final Activity activity;
    private final String endpoint = "https://github.com/" + BuildConfig.UPDATE_REPOSITORY + "/releases/latest/download/";
    private String pendingChecksum;

    ReleaseUpdater(Activity activity) { this.activity = activity; }

    void check() {
        if (BuildConfig.UPDATE_REPOSITORY.isEmpty()) return;
        new Thread(() -> {
            try {
                ByteArrayOutputStream manifest = new ByteArrayOutputStream();
                download("channelcast-update.json", manifest, 16384);
                JSONObject release = new JSONObject(manifest.toString(StandardCharsets.UTF_8.name()));
                int versionCode = release.getInt("versionCode");
                if (!BuildConfig.APPLICATION_ID.equals(release.getString("packageId"))
                        || versionCode <= BuildConfig.VERSION_CODE) return;
                String version = release.getString("versionName");
                String sha = release.getString("sha256");
                if (!version.matches("[0-9]+\\.[0-9]+\\.[0-9]+") || !sha.matches("[a-f0-9]{64}")) return;
                onScreen(() -> new AlertDialog.Builder(activity)
                    .setTitle("ChannelCast " + version + " is available")
                    .setMessage("Download the update and open the TV’s package installer?")
                    .setNegativeButton("Later", null)
                    .setPositiveButton("Update", (dialog, which) -> install(sha, versionCode)).show());
            } catch (Exception ignored) {
                // An unavailable update service must not interrupt viewing.
            }
        }, "jellycast-update-check").start();
    }

    private int pendingVersionCode;

    private void install(String sha, int versionCode) {
        if (Build.VERSION.SDK_INT >= 26 && !activity.getPackageManager().canRequestPackageInstalls()) {
            try {
                pendingChecksum = sha;
                pendingVersionCode = versionCode;
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName())));
                notifyUser("Allow installs for ChannelCast, then return to continue.");
            } catch (RuntimeException error) {
                pendingChecksum = null;
                notifyUser("Install this update with Downloader.");
            }
            return;
        }
        notifyUser("Downloading ChannelCast update…");
        new Thread(() -> {
            File directory = new File(activity.getCacheDir(), "updates");
            File apk = new File(directory, APK);
            try {
                if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException();
                byte[] actual;
                try (OutputStream output = new FileOutputStream(apk)) {
                    actual = download(APK, output, 128L * 1024 * 1024);
                }
                StringBuilder digest = new StringBuilder();
                for (byte value : actual) digest.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
                if (!sha.contentEquals(digest)) throw new IOException("Checksum mismatch");
                verifyPackage(apk, versionCode);
                onScreen(() -> {
                    try {
                        Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".updates", apk);
                        activity.startActivity(new Intent(Intent.ACTION_VIEW)
                                .setDataAndType(uri, "application/vnd.android.package-archive")
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                    } catch (RuntimeException error) {
                        notifyUser("The package installer could not open. Install the update with Downloader.");
                    }
                });
            } catch (Exception error) {
                apk.delete();
                onScreen(() -> notifyUser("ChannelCast could not download and verify the update."));
            }
        }, "jellycast-update-download").start();
    }

    void resume() {
        if (pendingChecksum == null) return;
        String checksum = pendingChecksum;
        pendingChecksum = null;
        if (Build.VERSION.SDK_INT >= 26 && activity.getPackageManager().canRequestPackageInstalls()) {
            install(checksum, pendingVersionCode);
        }
    }

    @SuppressWarnings("deprecation") // Match the original signer on API 23 and later.
    private void verifyPackage(File apk, int versionCode) throws Exception {
        PackageManager packages = activity.getPackageManager();
        PackageInfo update = packages.getPackageArchiveInfo(apk.getPath(), PackageManager.GET_SIGNATURES);
        PackageInfo current = packages.getPackageInfo(activity.getPackageName(), PackageManager.GET_SIGNATURES);
        if (update == null || !activity.getPackageName().equals(update.packageName) || update.versionCode != versionCode
                || current.signatures == null || !Arrays.equals(current.signatures, update.signatures)) {
            throw new IOException("Unexpected update package identity");
        }
    }

    private byte[] download(String asset, OutputStream output, long limit) throws Exception {
        URL url = new URL(endpoint + asset);
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (int redirect = 0; redirect < 5; redirect++) {
            String host = url.getHost();
            if (!"https".equals(url.getProtocol()) || !(host.equals("github.com")
                    || host.equals("release-assets.githubusercontent.com") || host.equals("objects.githubusercontent.com")))
                throw new IOException("Unexpected release asset origin");
            HttpsURLConnection connection = (HttpsURLConnection) url.openConnection();
            try {
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(10000);
                connection.setReadTimeout(20000);
                int status = connection.getResponseCode();
                if (status >= 300 && status < 400) {
                    url = new URL(url, connection.getHeaderField("Location"));
                    continue;
                }
                if (status != 200) throw new IOException("Release asset unavailable");
                try (InputStream input = connection.getInputStream()) {
                    byte[] block = new byte[16384];
                    long received = 0;
                    for (int count; (count = input.read(block)) != -1;) {
                        received += count;
                        if (received > limit) throw new IOException("Release asset is too large");
                        output.write(block, 0, count);
                        digest.update(block, 0, count);
                    }
                }
                return digest.digest();
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("Too many release redirects");
    }

    private void onScreen(Runnable action) {
        activity.runOnUiThread(() -> {
            if (!activity.isDestroyed() && !activity.isFinishing()) action.run();
        });
    }

    private void notifyUser(String message) {
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show();
    }
}
