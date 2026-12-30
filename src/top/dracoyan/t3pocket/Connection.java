package top.dracoyan.t3pocket;

import java.io.IOException;
import android.util.Log;
import java.security.GeneralSecurityException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.SSLException;
import okhttp3.*;
import okio.ByteString;
import org.json.*;

import static top.dracoyan.t3pocket.I18n.t;
import static top.dracoyan.t3pocket.Wire.*;

/** One session per foreground connection. Never retry or queue commands across connections. */
final class Connection extends WebSocketListener {
    interface Listener {
        void authenticated(Connection sender, String environment, String token);
        void frame(Connection sender, JSONObject frame);
        void disconnected(Connection sender, String message, boolean canRetry);
        void boundedLoaded(Connection sender, Call call, JSONObject data);
        void boundedFallback(Connection sender, Call call, int status);
    }

    private final Listener listener;
    private final String origin;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final OkHttpClient client;
    private volatile WebSocket socket;
    private volatile String authToken = "";

    Connection(String origin, Listener listener, boolean legacy) throws GeneralSecurityException {
        this.origin = origin;
        this.listener = listener;
        OkHttpClient.Builder builder = new OkHttpClient.Builder()
                .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
                .connectTimeout(8, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
                .pingInterval(22, TimeUnit.SECONDS);
        if (legacy && origin.startsWith("https:")) Tls12.enable(builder);
        client = builder.build();
    }

    void start(final String expectedId, final String saved, final String code) {
        client.dispatcher().executorService().execute(new Runnable() {
            @Override public void run() {
                try {
                    connect(expectedId, saved, code);
                } catch (SSLException e) {
                    fail(t("无法验证 HTTPS 连接，请检查证书和系统时间",
                            "Cannot verify HTTPS connection. Check certificate and device clock"), false);
                } catch (java.net.UnknownHostException e) {
                    fail(t("域名解析失败，请核对公网地址和网络",
                            "DNS lookup failed. Check the server address and network"), !saved.isEmpty());
                } catch (IOException e) {
                    fail(origin.startsWith("http:")
                            ? t("局域网地址不可达，请核对 Wi-Fi 或改用公网地址",
                                    "LAN address unreachable. Check Wi-Fi or use the public URL")
                            : t("公网连接失败，请检查网络和电脑上的 T3 Connect",
                                    "Public connection failed. Check network and T3 Connect on your computer"),
                            !saved.isEmpty());
                } catch (JSONException e) {
                    fail(t("服务返回格式异常，请检查 T3 版本",
                            "Unexpected server response format. Check T3 version"), false);
                } catch (RuntimeException e) {
                    fail(t("无法建立连接，请重新配对", "Could not connect. Please pair again"), false);
                }
            }
        });
    }

    private void connect(String expectedId, String token, String code) throws IOException, JSONException {
        JSONObject env = fetch(new Request.Builder().url(origin + "/.well-known/t3/environment").build());
        if (closed.get()) return;
        if (env.optInt("orchestrationProtocolVersion") != 2) {
            fail(t("需要使用 T3 协议 v2 的服务端", "Requires a T3 server supporting protocol v2"), false);
            return;
        }
        String environment = env.getString("environmentId");
        if (!token.isEmpty() && !environment.equals(expectedId)) {
            fail(t("该地址对应的电脑已变更，请重新配对",
                    "The computer at this address changed. Please pair again"), false);
            return;
        }
        if (token.isEmpty()) {
            FormBody body = new FormBody.Builder()
                    .add("grant_type", "urn:ietf:params:oauth:grant-type:token-exchange")
                    .add("subject_token", code)
                    .add("subject_token_type", "urn:t3:params:oauth:token-type:environment-bootstrap")
                    .add("requested_token_type", "urn:ietf:params:oauth:token-type:access_token")
                    .add("client_label", "T3 Pocket").add("client_device_type", "mobile")
                    .add("client_os", "Android").build();
            JSONObject login = fetch(new Request.Builder().url(origin + "/oauth/token").post(body).build());
            if (closed.get()) return;
            if (!"Bearer".equals(login.optString("token_type"))) {
                fail(t("此环境需要另一种认证方式", "This environment requires a different auth method"), false);
                return;
            }
            token = login.getString("access_token");
            listener.authenticated(this, environment, token);
        }
        authToken = token;
        if (closed.get()) return;
        Request request = new Request.Builder().url(origin + "/api/auth/websocket-ticket/rpc")
                .header("Authorization", "Bearer " + token).post(RequestBody.create(null, new byte[0])).build();
        JSONObject result = fetch(request);
        if (closed.get()) return;
        HttpUrl ws = HttpUrl.parse(origin + "/ws").newBuilder()
                .addQueryParameter("orchestrationProtocol", "2")
                .addQueryParameter("wsTicket", result.getString("ticket")).build();
        socket = client.newWebSocket(new Request.Builder().url(ws).build(), this);
        if (closed.get()) socket.cancel();
    }

    private JSONObject fetch(Request request) throws IOException, JSONException {
        Response response = client.newCall(request).execute();
        try {
            if (!response.isSuccessful()) {
                int status = response.code();
                if (request.url().encodedPath().equals("/oauth/token")
                        && (status == 400 || status == 401 || status == 403)) {
                    fail(t("配对码未通过验证，请在电脑上生成新码",
                            "Pairing code rejected. Generate a new code on your computer"), false);
                } else if (status == 401 || status == 403) {
                    fail(I18n.httpDenied(status), false);
                } else {
                    fail(I18n.httpFailed(status), status >= 500);
                }
                throw new IOException();
            }
            if (response.body().source().request(256 * 1024)) throw new JSONException("Response too large");
            // Pairing and ticket responses need the same nesting guard as socket frames.
            return FrameReader.parseObject(response.body().charStream(), false);
        } finally {
            response.close();
        }
    }

    boolean send(JSONObject packet) {
        WebSocket ws = socket;
        return !closed.get() && ws != null && ws.send(packet.toString());
    }

    Call fetchBounded(String threadId) {
        String token = authToken;
        if (closed.get() || token.isEmpty() || threadId == null || threadId.isEmpty()
                || ".".equals(threadId) || "..".equals(threadId)) return null;
        HttpUrl base = HttpUrl.parse(origin);
        if (base == null) return null;
        HttpUrl url = base.newBuilder()
                .addPathSegments("api/orchestration/threads")
                .addPathSegment(threadId)
                .addPathSegment("bounded")
                .addQueryParameter("deferWork", "1")
                .addQueryParameter("deferTurns", "1")
                .addQueryParameter("compactTurnItems", "1")
                .addQueryParameter("compactItemBodies", "1")
                .addQueryParameter("pruneOffWindowMessages", "1")
                .addQueryParameter("historyGap", "1")
                .build();
        Request request = new Request.Builder()
                .url(url)
                .header("Authorization", "Bearer " + token)
                .header("x-t3-orchestration-protocol", "2")
                .build();
        Call call = client.newCall(request);
        call.enqueue(new Callback() {
            @Override public void onFailure(Call c, IOException e) {
                fallback(c, 0, "transport");
            }
            @Override public void onResponse(Call c, Response response) {
                try {
                    if (closed.get() || c.isCanceled()) return;
                    int status = response.code();
                    if (!response.isSuccessful() || response.body() == null) {
                        fallback(c, status, "http");
                        return;
                    }
                    JSONObject data = FrameReader.parseBounded(response.body().charStream(), 8 * 1024 * 1024);
                    if (!closed.get() && !c.isCanceled()) listener.boundedLoaded(Connection.this, c, data);
                } catch (IOException | JSONException | IllegalStateException e) {
                    fallback(c, response.code(), "body");
                } finally {
                    response.close();
                }
            }
        });
        return call;
    }

    private void fallback(Call call, int status, String stage) {
        if (closed.get() || call.isCanceled()) return;
        // Never log request URLs, headers, response bodies or exception messages.
        Log.w("T3Pocket", "event=bounded_failed stage=" + stage + " status=" + status);
        listener.boundedFallback(this, call, status);
    }

    void cancelCall(final Call call) {
        if (call == null || closed.get()) return;
        try {
            client.dispatcher().executorService().execute(() -> call.cancel());
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            // shutdown() has already cancelled the dispatcher's calls.
        }
    }

    @Override public void onOpen(WebSocket ws, Response response) {
        socket = ws;
        if (closed.get()) ws.cancel();
        else send(request("1", "subscribeShell", shell()));
    }

    @Override public void onMessage(WebSocket ws, ByteString bytes) {
        if (bytes.size() > 6 * 1024 * 1024)
            fail(t("数据量过大，请在电脑上打开该会话", "Message too large. Open this thread on your computer"), false);
        else onMessage(ws, bytes.utf8());
    }

    @Override public void onMessage(WebSocket ws, String raw) {
        if (closed.get()) return;
        if (raw.length() > 6 * 1024 * 1024) {
            fail(t("数据量过大，请在电脑上打开该会话", "Message too large. Open this thread on your computer"), false);
            return;
        }
        try {
            Object value = FrameReader.parse(raw);
            if (value instanceof JSONArray) {
                JSONArray batch = (JSONArray) value;
                for (int i = 0; i < batch.length(); ++i) receive(batch.getJSONObject(i));
            } else if (value instanceof JSONObject) receive((JSONObject) value);
            else throw new JSONException("frame");
        } catch (JSONException | IOException | IllegalStateException e) {
            fail(t("无法解析 T3 消息，请检查服务版本", "Unable to parse T3 message. Check server version"), false);
        }
    }

    private void receive(JSONObject frame) {
        String tag = str(frame, "_tag");
        if ("Ping".equals(tag)) send(obj("_tag", "Pong"));
        else if ("Defect".equals(tag)) fail(t("T3 服务返回异常", "T3 server returned an error"), false);
        else if ("Chunk".equals(tag) || "Exit".equals(tag)) listener.frame(this, frame);
    }

    @Override public void onClosing(WebSocket ws, int code, String reason) {
        ws.close(1000, null);
        fail(t("连接已关闭", "Connection closed"), true);
    }

    @Override public void onFailure(WebSocket ws, Throwable error, Response response) {
        fail(t("连接已断开", "Disconnected"), response == null || response.code() >= 500);
        if (response != null) response.close();
    }

    private void fail(String reason, boolean retry) {
        if (closed.compareAndSet(false, true)) {
            shutdown();
            listener.disconnected(this, reason, retry);
        }
    }

    void close() {
        if (closed.compareAndSet(false, true)) shutdown();
    }

    private void shutdown() {
        // Closing TLS sockets can perform network I/O on BB10, even for idle connections.
        ExecutorService worker = client.dispatcher().executorService();
        worker.execute(() -> {
            try {
                WebSocket ws = socket;
                if (ws != null) ws.cancel();
                client.dispatcher().cancelAll();
                client.connectionPool().evictAll();
            } finally {
                worker.shutdown();
            }
        });
    }
}
