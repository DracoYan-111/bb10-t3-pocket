package top.dracoyan.t3pocket;

import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.List;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import org.json.JSONObject;

/** Record the transport boundary. Calls serve as identity tokens and are never executed. */
final class Connection {
    interface Listener {
        void authenticated(Connection source, String env, String token);
        void frame(Connection source, JSONObject frame);
        void disconnected(Connection source, String reason, boolean retry);
        void boundedLoaded(Connection source, Call call, JSONObject data);
        void boundedFallback(Connection source, Call call, int status);
    }

    static final List<Connection> opened = new ArrayList<>();
    private static final OkHttpClient client = new OkHttpClient();
    final List<JSONObject> sent = new ArrayList<>();
    Call lastCall;
    boolean closed;

    Connection(String address, Listener listener, boolean legacy) throws GeneralSecurityException {}

    void start(String env, String token, String code) { opened.add(this); }
    void close() { closed = true; }
    void cancelCall(Call call) { call.cancel(); }

    Call fetchBounded(String id) {
        lastCall = client.newCall(new Request.Builder().url("https://example.invalid/" + id).build());
        return lastCall;
    }

    boolean send(JSONObject packet) {
        assert !closed : "send after close";
        sent.add(packet);
        return true;
    }
}
