package top.dracoyan.t3pocket;

import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.util.Log;
import java.security.GeneralSecurityException;
import java.util.Random;
import okhttp3.Call;
import org.json.*;

import static top.dracoyan.t3pocket.I18n.t;
import static top.dracoyan.t3pocket.Wire.*;

/** All mutable UI state is serialized through the Activity's main looper. */
final class Session implements Connection.Listener {
    interface Screen {
        void refresh();
        void alert(String message);
        void accepted(String createdThread);
        void unavailable(String reason);
    }

    final Inbox inbox = new Inbox();
    private final Handler main = new Handler();
    private final Random jitter = new Random();
    private final Screen screen;
    private final SharedPreferences prefs;
    private Connection connection;
    private Call boundedCall;
    private int nextId = 2, retries;
    private String recent = "", subscription = "", command = "";
    private String olderRequest = "";
    private Inbox.Older olderPage;
    private boolean creating, foreground;
    boolean online;
    String status = "";

    Session(SharedPreferences prefs, Screen screen) {
        this.prefs = prefs;
        this.screen = screen;
    }

    String address() { return prefs.getString("address", ""); }
    boolean paired() { return !prefs.getString("token", "").isEmpty(); }
    boolean pending() { return !command.isEmpty(); }
    boolean connecting() { return connection != null && !online; }
    boolean refreshingThread() { return boundedCall != null; }

    void foreground(boolean enabled) {
        foreground = enabled;
        if (enabled && paired()) reconnect();
        else if (!enabled) close();
    }

    void forget() {
        close();
        retries = 0;
        prefs.edit().remove("token").remove("environment").apply();
        inbox.clear();
        status = "";
    }

    void pair(String host, String code) {
        if (connecting()) return;
        forget();
        prefs.edit().putString("address", host).apply();
        connect(code);
    }

    void reconnect() {
        if (connecting() || pending()) return;
        retries = 0;
        restartConnection();
    }

    private void restartConnection() {
        if (!foreground || !paired()) return;
        close();
        connect("");
    }

    private void connect(String code) {
        status = t("连接中…", "Connecting...");
        try {
            connection = new Connection(address(), this, Build.VERSION.SDK_INT < 21);
            connection.start(prefs.getString("environment", ""), prefs.getString("token", ""), code);
            screen.refresh();
            main.postDelayed(connectTimeout, 30000);
        } catch (GeneralSecurityException e) {
            status = t("系统不支持所需的 TLS 连接", "Device does not support required TLS");
            screen.unavailable(status);
        }
    }

    private final Runnable retry = this::restartConnection;
    private final Runnable stable = () -> retries = 0;
    private final Runnable connectTimeout = () -> {
        if (connecting()) lost(t("连接超时", "Connection timed out"), true);
    };
    private final Runnable commandTimeout = () -> {
        if (pending()) lost(t("等待电脑确认超时", "Timed out waiting for computer"), true);
    };
    private final Runnable olderTimeout = this::onOlderTimeout;
    private final Runnable subscribe = () -> subscribeThread(-1L, "");
    private final Runnable readTimeout = () -> readFailed(t("读取会话超时", "Timed out loading thread"));

    private void onOlderTimeout() {
        clearOlderRequest();
        screen.alert(t("读取已搞定会话超时", "Timed out loading settled threads"));
        screen.refresh();
    }

    boolean loadingOlder() { return olderPage != null; }

    void loadOlder(String project) {
        Inbox.Older page = inbox.older(project);
        if (!online || loadingOlder() || page == null) return;
        page.requested = true;
        olderPage = page;
        olderRequest = String.valueOf(nextId++);
        if (!connection.send(request(olderRequest, "getOlderSettledThreads", page.request()))) {
            lost(t("连接已断开", "Disconnected"), true);
            return;
        }
        main.postDelayed(olderTimeout, 15000);
        screen.refresh();
    }

    private void clearOlderRequest() {
        main.removeCallbacks(olderTimeout);
        olderRequest = "";
        olderPage = null;
    }

    private void close() {
        clearDetail(false);
        clearOlderRequest();
        main.removeCallbacks(retry);
        main.removeCallbacks(stable);
        main.removeCallbacks(connectTimeout);
        main.removeCallbacks(commandTimeout);
        if (connection != null) connection.close();
        connection = null;
        online = false;
        if (pending()) {
            command = "";
            screen.alert(t("结果未确认，请核对电脑上的会话再重试",
                    "Result unconfirmed. Check the thread on your computer before retrying"));
        }
    }

    private void lost(String reason, boolean canRetry) {
        close();
        status = reason;
        if (foreground && canRetry && paired() && retries < 5) {
            // Spread reconnects after a relay outage, including repeated snapshot requests.
            int delay = (1500 + jitter.nextInt(751)) << retries++;
            Log.i("T3Pocket", "event=reconnect attempt=" + retries + " delay_ms=" + delay);
            main.postDelayed(retry, delay);
            status = t("等待重连…", "Reconnecting...");
            screen.refresh();
        } else {
            screen.unavailable(reason);
        }
    }

    @Override public void disconnected(Connection source, String message, boolean retryable) {
        main.post(() -> { if (source == connection) lost(message, retryable); });
    }

    @Override public void authenticated(Connection source, String env, String token) {
        main.post(() -> {
            if (source == connection)
                prefs.edit().putString("environment", env).putString("token", token).apply();
        });
    }

    private void clearDetail(boolean interrupt) {
        main.removeCallbacks(subscribe);
        main.removeCallbacks(readTimeout);
        if (boundedCall != null) {
            if (connection != null) connection.cancelCall(boundedCall);
            boundedCall = null;
        }
        if (interrupt && online) {
            if (!recent.isEmpty()) connection.send(obj("_tag", "Interrupt", "requestId", recent));
            if (!subscription.isEmpty()) connection.send(obj("_tag", "Interrupt", "requestId", subscription));
        }
        recent = subscription = "";
    }

    void watch(String id) {
        clearDetail(true);
        inbox.open(id);
        startWatch(id);
    }

    void refreshThread() {
        if (pending() || refreshingThread()) return;
        if (!online || inbox.opened.isEmpty()) {
            reconnect();
            return;
        }
        clearDetail(true);
        inbox.prepareReload();
        startWatch(inbox.opened);
        screen.refresh();
    }

    private void startWatch(String id) {
        if (!online || id.isEmpty()) return;
        // Prefer gzipped HTTP bounded snapshot + incremental WebSocket resume so
        // large threads over the public relay avoid megabytes of uncompressed WS frames.
        boundedCall = connection.fetchBounded(id);
        if (boundedCall != null) {
            main.postDelayed(readTimeout, 25000);
            return;
        }
        watchViaSocket(id);
    }

    private void watchViaSocket(String id) {
        if (!online || id.isEmpty() || !id.equals(inbox.opened)) return;
        // The stream snapshot can contain megabytes of tool output. Fetch text
        // first, then open the live stream even if the fast request stalls.
        recent = String.valueOf(nextId++);
        if (!connection.send(request(recent, "getThreadProjection", recentMessages(id)))) {
            lost(t("打开会话失败", "Failed to open thread"), true);
            return;
        }
        main.postDelayed(subscribe, 3000);
    }

    private void subscribeThread(long afterSequence, String eventLogId) {
        if (!online || inbox.opened.isEmpty() || !subscription.isEmpty()) return;
        boolean incremental = afterSequence >= 0 && !eventLogId.isEmpty();
        subscription = String.valueOf(nextId++);
        JSONObject payload = incremental
                ? Wire.threadResume(inbox.opened, afterSequence, eventLogId)
                : Wire.thread(inbox.opened);
        if (!connection.send(request(subscription, "subscribeThread", payload))) {
            lost(t("打开会话失败", "Failed to open thread"), true);
            return;
        }
        main.postDelayed(readTimeout, incremental ? 20000 : 45000);
    }

    @Override public void boundedLoaded(Connection source, Call call, JSONObject data) {
        main.post(() -> {
            if (source != connection || call != boundedCall || !online) return;
            boundedCall = null;
            main.removeCallbacks(readTimeout);
            try {
                if (!inbox.projection(data.getJSONObject("projection"), data.optBoolean("hasMoreHistory"))) {
                    watchViaSocket(inbox.opened);
                    return;
                }
                long seq = data.optLong("snapshotSequence", -1L);
                String logId = str(data, "eventLogId");
                screen.refresh();
                subscribeThread(seq, logId);
            } catch (JSONException e) {
                watchViaSocket(inbox.opened);
            }
        });
    }

    @Override public void boundedFallback(Connection source, Call call, int statusCode) {
        main.post(() -> {
            if (source != connection || call != boundedCall || !online) return;
            // A late denial from a previous thread must not close the current one.
            if (statusCode == 401 || statusCode == 403) {
                lost(I18n.httpDenied(statusCode), false);
                return;
            }
            boundedCall = null;
            main.removeCallbacks(readTimeout);
            watchViaSocket(inbox.opened);
        });
    }

    private void readFailed(String reason) {
        clearDetail(true);
        inbox.failRead(reason);
        screen.refresh();
    }

    private void recentResult(JSONObject exit) {
        recent = "";
        main.removeCallbacks(subscribe);
        boolean loaded = false;
        if ("Success".equals(str(exit, "_tag"))) {
            try {
                loaded = inbox.projection(exit.getJSONObject("value"), true);
            } catch (JSONException ignored) {
                // Older servers can still supply the subscription snapshot.
            }
        }
        if (subscription.isEmpty()) main.postDelayed(subscribe, loaded ? 180 : 0);
    }

    private boolean detailEvent(JSONObject data) {
        try {
            String kind = str(data, "kind");
            if ("synchronized".equals(kind)) {
                main.removeCallbacks(readTimeout);
                recent = "";
                return true;
            }
            boolean changed = inbox.detail(data);
            if ("snapshot".equals(kind)) {
                if (!changed) {
                    readFailed(t("返回的会话不匹配", "Thread response mismatch"));
                    return false;
                }
                main.removeCallbacks(readTimeout);
                // A delayed preview must never replace the full snapshot.
                recent = "";
            }
            return changed;
        } catch (JSONException e) {
            readFailed(t("无法解析会话数据", "Unable to parse thread data"));
            return false;
        }
    }

    void submit(JSONObject action, boolean launch) {
        if (!online || pending()) return;
        creating = launch;
        command = String.valueOf(nextId++);
        if (!connection.send(request(command, launch ? "launchThread" : "dispatchCommand", action))) {
            lost(t("连接已断开", "Disconnected"), true);
            return;
        }
        main.postDelayed(commandTimeout, 25000);
        screen.refresh();
    }

    @Override public void frame(Connection sender, JSONObject packet) {
        main.post(() -> {
            if (sender != connection) return;
            try {
                String id = str(packet, "requestId");
                if (id.isEmpty()) return;
                if ("Exit".equals(str(packet, "_tag"))) {
                    exit(id, packet.getJSONObject("exit"));
                } else {
                    boolean changed = consumeChunk(sender, id, packet);
                    // Ack even discarded chunks, but never advance a stream across reconnects.
                    if (sender != connection) return;
                    if (!sender.send(obj("_tag", "Ack", "requestId", id))) {
                        lost(t("连接已断开", "Disconnected"), true);
                        return;
                    }
                    if (!changed) return;
                }
                screen.refresh();
            } catch (JSONException e) {
                lost(t("会话格式不兼容，请检查 T3 版本", "Incompatible thread format. Check T3 version"), false);
            }
        });
    }

    private boolean consumeChunk(Connection sender, String id, JSONObject packet) throws JSONException {
        boolean shell = "1".equals(id);
        if (!shell && !subscription.equals(id)) return false;
        JSONArray values = packet.getJSONArray("values");
        boolean changed = false;
        for (int i = 0; sender == connection && i < values.length(); ++i) {
            if (shell) {
                shellEvent(values.getJSONObject(i));
                changed = true;
            } else if (subscription.equals(id)) {
                changed |= detailEvent(values.getJSONObject(i));
            } else break;
        }
        return changed;
    }

    private void shellEvent(JSONObject data) throws JSONException {
        if ("snapshot-required".equals(str(data, "kind"))) {
            lost(t("需要重新同步", "Resynchronization required"), true);
            return;
        }
        inbox.shell(data);
        if (!online && "snapshot".equals(str(data, "kind"))) {
            online = true;
            // A snapshot followed immediately by a disconnect is still a failed attempt.
            main.postDelayed(stable, 30000);
            status = t("已连接", "Connected");
            main.removeCallbacks(connectTimeout);
            if (!inbox.opened.isEmpty()) watch(inbox.opened);
        }
    }

    private void exit(String id, JSONObject exit) throws JSONException {
        if ("1".equals(id)) {
            lost(failure(exit), false);
        } else if (id.equals(olderRequest)) {
            Inbox.Older page = olderPage;
            clearOlderRequest();
            if (inbox.older(page.project) != page) return;
            if (!"Success".equals(str(exit, "_tag"))) {
                screen.alert(failure(exit));
                return;
            }
            try {
                inbox.addOlder(page, exit.getJSONObject("value"));
            } catch (JSONException e) {
                screen.alert(t("无法读取已搞定会话", "Failed to load settled threads"));
            }
        } else if (id.equals(recent)) {
            recentResult(exit);
        } else if (id.equals(subscription)) {
            subscription = "";
            readFailed(t("会话同步已中断", "Thread sync interrupted"));
        } else if (id.equals(command)) {
            main.removeCallbacks(commandTimeout);
            command = "";
            if (!"Success".equals(str(exit, "_tag"))) {
                screen.alert(failure(exit));
                return;
            }
            String newId = "";
            if (creating) {
                JSONObject value = exit.getJSONObject("value");
                newId = value.getString("threadId");
                JSONObject t = value.getJSONObject("projection").getJSONObject("thread");
                if (inbox.thread(newId) == null) inbox.addLaunched(t);
            }
            screen.accepted(newId);
        }
    }
}
