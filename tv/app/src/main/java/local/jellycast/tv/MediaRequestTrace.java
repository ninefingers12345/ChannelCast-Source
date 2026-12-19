package local.jellycast.tv;

import android.os.SystemClock;
import java.net.InetSocketAddress;
import java.net.Proxy;
import okhttp3.Call;
import okhttp3.Connection;
import okhttp3.EventListener;

/** Per-call observations. No request URLs, headers or exception messages are retained. */
final class MediaRequestTrace extends EventListener {
    final long revision;
    final int transport;
    private boolean connectedDuringCall;
    private int connection;
    private long responseAt;
    private String success = "";
    private final long startedAt = SystemClock.elapsedRealtime();

    MediaRequestTrace(long revision, int transport) {
        this.revision = revision;
        this.transport = transport;
    }

    @Override public void connectStart(Call call, InetSocketAddress address, Proxy proxy) {
        connectedDuringCall = true;
    }

    @Override public void connectionAcquired(Call call, Connection value) {
        connection = System.identityHashCode(value);
    }

    @Override public void responseHeadersEnd(Call call, okhttp3.Response response) {
        responseAt = SystemClock.elapsedRealtime();
        if (response.isSuccessful()) {
            success = "status=" + response.code() + " range=" +
                PlaybackRecovery.safeRange(response.request().header("Range")) + connectionDetails();
        }
    }

    String connectionDetails() {
        return " transport=" + Integer.toHexString(transport) +
            " connection=" + Integer.toHexString(connection) +
            " connect_observed=" + connectedDuringCall;
    }

    String successDetails() {
        return success.isEmpty() ? "" : " previous_headers_ms_ago=" +
            (SystemClock.elapsedRealtime() - responseAt) + " previous_" + success;
    }

    long elapsedMs() {
        return SystemClock.elapsedRealtime() - startedAt;
    }
}
