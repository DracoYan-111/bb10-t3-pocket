package top.dracoyan.t3pocket;

import android.content.SharedPreferences;
import android.os.Handler;
import java.lang.reflect.Proxy;
import okhttp3.Call;
import org.json.*;

import static top.dracoyan.t3pocket.Wire.obj;

public final class SessionChecks implements Session.Screen {
    private int alerts, accepted, unavailable, refreshes;
    private final Session session;

    private SessionChecks() {
        assert Handler.nextDelay() == -1 : "timer leaked from previous case";
        Connection.opened.clear();
        SharedPreferences prefs = (SharedPreferences) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{SharedPreferences.class},
                (proxy, method, args) -> {
                    if (!"getString".equals(method.getName())) throw new AssertionError(method);
                    return "token".equals(args[0]) ? "test-only" : args[1];
                });
        session = new Session(prefs, this);
        session.foreground(true);
    }

    public void refresh() { refreshes++; }
    public void alert(String message) { alerts++; }
    public void accepted(String thread) { accepted++; }
    public void unavailable(String reason) { unavailable++; }

    private Connection current() {
        return Connection.opened.get(Connection.opened.size() - 1);
    }

    private void chunk(String id, JSONObject data) {
        session.frame(current(), obj("_tag", "Chunk", "requestId", id, "values", new JSONArray().put(data)));
        Handler.advance(0);
    }

    private Connection snapshot() {
        assert session.connecting();
        chunk("1", obj("kind", "snapshot", "snapshot", obj("projects", new JSONArray(), "threads", new JSONArray())));
        assert session.online;
        return current();
    }

    private void reconnectAfter(int attempt) {
        long delay = Handler.nextDelay();
        assert delay >= (1500L << attempt) && delay <= (2250L << attempt) : delay;
        int before = Connection.opened.size();
        Handler.advance(delay - 1);
        assert Connection.opened.size() == before;
        Handler.advance(1);
        assert Connection.opened.size() == before + 1 && session.connecting();
    }

    private void staleResponse(int status) {
        Connection c = snapshot();
        session.watch("a");
        Call old = c.lastCall;
        // The worker has posted its result, but navigation wins before the main queue drains.
        session.boundedFallback(c, old, status);
        session.watch("b");
        assert old.isCanceled();
        Handler.advance(0);
        assert session.online && session.refreshingThread() && !c.closed;
        assert "b".equals(session.inbox.opened) && unavailable == 0;
        session.boundedFallback(c, c.lastCall, status);
        Handler.advance(0);
        assert c.closed && !session.online && unavailable == 1;
        assert session.status.contains(String.valueOf(status)) && Handler.nextDelay() == -1;
    }

    private void chunkFlowControl() {
        Connection c = snapshot();
        session.watch("a");
        session.boundedLoaded(c, c.lastCall, obj("projection",
                obj("thread", obj("id", "a"), "messages", new JSONArray())));
        Handler.advance(0);
        String stream = c.sent.get(c.sent.size() - 1).getString("id");
        session.watch("b");
        int before = c.sent.size();
        // A late snapshot must be acknowledged without replacing the active thread.
        session.frame(c, obj("_tag", "Chunk", "requestId", stream, "values", new JSONArray()
                .put(obj("kind", "snapshot", "projection", obj("thread", obj("id", "a"),
                        "messages", new JSONArray())))));
        assert c.sent.size() == before : "ack before main queue consumption";
        Handler.advance(0);
        assert c.sent.size() == before + 1;
        assert "Ack".equals(c.sent.get(before).getString("_tag"));
        assert stream.equals(c.sent.get(before).getString("requestId"));
        assert "b".equals(session.inbox.opened) && session.refreshingThread();
        assert session.inbox.readError.isEmpty() && session.online;
        session.foreground(false);
    }

    private static JSONObject messageUpdate(String role, String text) {
        JSONObject payload = obj("threadId", "a", "id", "m", "role", role, "text", text);
        return obj("kind", "event", "event", obj("type", "message.updated", "payload", payload));
    }

    private void duplicateUpdates() {
        Connection c = snapshot();
        session.watch("a");
        session.boundedLoaded(c, c.lastCall, obj("snapshotSequence", 10, "eventLogId", "log",
                "projection", obj("thread", obj("id", "a"), "messages", new JSONArray())));
        Handler.advance(0);
        String stream = c.sent.get(c.sent.size() - 1).getString("id");
        chunk(stream, obj("kind", "synchronized"));
        chunk(stream, messageUpdate("assistant", "hello"));
        int before = refreshes;
        int sent = c.sent.size();
        chunk(stream, messageUpdate("assistant", "hello"));
        assert refreshes == before : "duplicate triggered a repaint";
        assert c.sent.size() == sent + 1;
        JSONObject ack = c.sent.get(sent);
        assert "Ack".equals(ack.getString("_tag")) && stream.equals(ack.getString("requestId"));
        chunk(stream, messageUpdate("assistant", "hello world"));
        assert refreshes == before + 1;
        chunk(stream, messageUpdate("user", "hello world"));
        assert refreshes == before + 2 && session.inbox.timeline().size() == 1;
        session.foreground(false);
    }

    private void readTimeout() {
        Connection c = snapshot();
        session.watch("a");
        Handler.advance(24999);
        assert session.refreshingThread() && session.inbox.readError.isEmpty();
        Handler.advance(1);
        assert c.lastCall.isCanceled() && !session.refreshingThread();
        assert !session.inbox.readError.isEmpty() && session.online;
        session.boundedFallback(c, c.lastCall, 403);
        Handler.advance(0);
        assert session.online && unavailable == 0;
        session.refreshThread();
        session.boundedFallback(c, c.lastCall, 404);
        Handler.advance(0);
        assert c.sent.get(c.sent.size() - 1).getString("tag").equals("orchestration.getThreadProjection");
        Handler.advance(3000);
        String stream = c.sent.get(c.sent.size() - 1).getString("id");
        Handler.advance(44999);
        assert session.inbox.readError.isEmpty();
        Handler.advance(1);
        assert !session.inbox.readError.isEmpty() && session.online;
        JSONObject interrupt = c.sent.get(c.sent.size() - 1);
        assert "Interrupt".equals(interrupt.getString("_tag")) && stream.equals(interrupt.getString("requestId"));
        session.foreground(false);
    }

    private static JSONObject success(String id) {
        return obj("_tag", "Exit", "requestId", id, "exit", obj("_tag", "Success", "value", obj()));
    }

    private void commandTimeout() {
        Connection old = snapshot();
        session.submit(obj("type", "test"), false);
        JSONObject sent = old.sent.get(old.sent.size() - 1);
        assert "orchestration.dispatchCommand".equals(sent.getString("tag"));
        String id = sent.getString("id");
        Handler.advance(24999);
        assert session.pending() && alerts == 0;
        Handler.advance(1);
        assert old.closed && !session.pending() && alerts == 1 && accepted == 0;
        reconnectAfter(0);
        Connection fresh = snapshot();
        assert fresh.sent.size() == 1 && "Ack".equals(fresh.sent.get(0).getString("_tag"));
        assert "1".equals(fresh.sent.get(0).getString("requestId"));
        session.submit(obj("type", "next"), false);
        JSONObject nextCommand = fresh.sent.get(1);
        assert "next".equals(nextCommand.getJSONObject("payload").getString("type"));
        String next = nextCommand.getString("id");
        session.frame(old, success(id));
        session.disconnected(old, "late failure", true);
        Handler.advance(0);
        assert session.pending() && session.online && accepted == 0;
        Handler.advance(24999);
        session.frame(fresh, success(next));
        Handler.advance(1);
        assert !session.pending() && session.online && accepted == 1 && alerts == 1;
        Handler.advance(60000);
        assert fresh.sent.size() == 2 && Connection.opened.size() == 2;
        session.foreground(false);
    }

    private void retryLimit() {
        for (int attempt = 0; attempt <= 5; attempt++) {
            Connection c = snapshot();
            int sent = c.sent.size();
            chunk("1", obj("kind", "snapshot-required"));
            assert c.closed && c.sent.size() == sent : "ack after disconnect";
            if (attempt < 5) reconnectAfter(attempt);
        }
        Handler.advance(120000);
        assert unavailable == 1 && Connection.opened.size() == 6 && Handler.nextDelay() == -1;
    }

    private void stableReset() {
        snapshot();
        chunk("1", obj("kind", "snapshot-required"));
        reconnectAfter(0);
        snapshot();
        Handler.advance(29999);
        chunk("1", obj("kind", "snapshot-required"));
        reconnectAfter(1);
        snapshot();
        Handler.advance(30000);
        chunk("1", obj("kind", "snapshot-required"));
        reconnectAfter(0);
        session.foreground(false);
    }

    private void connectTimeout() {
        Connection first = current();
        Handler.advance(29999);
        assert session.connecting() && !first.closed;
        Handler.advance(1);
        assert first.closed && !session.connecting();
        reconnectAfter(0);
        Handler.advance(30000);
        session.foreground(false);
        Handler.advance(60000);
        assert Connection.opened.size() == 2 && Handler.nextDelay() == -1;
    }

    public static void main(String[] args) {
        new SessionChecks().staleResponse(401);
        new SessionChecks().staleResponse(403);
        new SessionChecks().chunkFlowControl();
        new SessionChecks().duplicateUpdates();
        new SessionChecks().readTimeout();
        new SessionChecks().commandTimeout();
        new SessionChecks().retryLimit();
        new SessionChecks().stableReset();
        new SessionChecks().connectTimeout();
        System.out.println("OK: stale 401/403, chunk acknowledgements, read and command deadlines, late success, no replay, retry cap, stable reset, connect timeout and background cancellation");
    }
}
