package top.dracoyan.t3pocket;

import java.lang.reflect.Field;
import java.net.Socket;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.ConnectionPool;
import okhttp3.OkHttpClient;
import okhttp3.internal.Internal;
import okhttp3.internal.connection.RealConnection;
import org.json.*;
import static top.dracoyan.t3pocket.Wire.*;

public final class Checks {
    private static void rejects(String address) {
        try { base(address); throw new AssertionError(address); }
        catch (IllegalArgumentException expected) { }
    }
    private static void rejectsPair(String address, String code) {
        try { new Pairing(address, code); throw new AssertionError("invalid pairing accepted"); }
        catch (IllegalArgumentException expected) { }
    }
    // BB10's TLS socket writes on close. Exercise the actual OkHttp eviction path
    // with a local recording socket and no host, credentials or network traffic.
    private static void checkCloseThread() throws Exception {
        Connection connection = new Connection("https://example.invalid", null, false);
        Field clientField = Connection.class.getDeclaredField("client");
        clientField.setAccessible(true);
        OkHttpClient client = (OkHttpClient) clientField.get(connection);
        ConnectionPool pool = client.connectionPool();
        AtomicReference<Thread> closedBy = new AtomicReference<>();
        Socket idle = new Socket() {
            @Override public void close() {
                assert closedBy.compareAndSet(null, Thread.currentThread());
            }
        };
        synchronized (pool) {
            Internal.instance.put(pool, RealConnection.testConnection(pool, null, idle, System.nanoTime()));
        }
        Thread caller = Thread.currentThread();
        connection.close();
        connection.close();
        assert client.dispatcher().executorService().awaitTermination(5, TimeUnit.SECONDS);
        assert closedBy.get() != null : "pooled socket was not closed";
        assert closedBy.get() != caller : "connection pool closed a socket on the caller thread";
        assert pool.connectionCount() == 0;
    }

    private static void checkSettled() throws Exception {
        Inbox state = new Inbox();
        String before = "2026-05-01T00:00:00.000Z", at = "2026-04-30T00:00:00.000Z";
        JSONArray projects = new JSONArray().put(obj("id","p")).put(obj("id","q"));
        JSONArray recent = new JSONArray()
                .put(obj("id","active","projectId","p","status","completed"))
                .put(obj("id","done","projectId","p","settledOverride","settled"))
                .put(obj("id","other","projectId","q","settledAt",at));
        JSONArray counts = new JSONArray().put(obj("projectId","p","count",PAGE_SIZE + 1));
        JSONObject snapshot = obj("kind","snapshot","snapshot",obj("projects",projects,"threads",recent,
                "olderSettled",obj("before",before,"counts",counts)));
        state.shell(snapshot);
        assert state.rows("p",false).size() == 1;
        assert state.rows("p",false).get(0).getString("id").equals("active");
        assert state.rows("p",true).size() == 1;
        assert state.settledCount("p") == PAGE_SIZE + 2;
        assert state.settledCount("q") == 1 && state.older("q") == null;
        assert state.projectCounts().get("p") == PAGE_SIZE + 3;
        assert state.projectCounts().get("q") == 1;
        assert !Inbox.settled(obj("settledAt",at,"unsettledAt",before));

        Inbox.Older page = state.older("p");
        assert page.request().getJSONObject("before").getString("settledAt").equals(before);
        assert page.request().getJSONArray("projectIds").getString(0).equals("p");
        JSONArray batch = new JSONArray();
        for (int i = 0; i < PAGE_SIZE; ++i)
            batch.put(obj("id","old"+i,"projectId","p","settledAt",at));
        state.addOlder(page, obj("threads",batch));
        state.shell(obj("kind","snapshot","resolvedRepositoryIdentityRoots",new JSONArray(),
                "snapshot",obj("projects",projects,"threads",new JSONArray())));
        assert state.remaining("p") == 1 && state.settledCount("p") == PAGE_SIZE + 2;
        assert state.projectCounts().get("p") == PAGE_SIZE + 3;
        JSONObject cursor = page.request().getJSONObject("before");
        assert cursor.getString("settledAt").equals(at);
        assert cursor.getString("threadId").equals("old"+(PAGE_SIZE-1));

        state.shell(obj("kind","thread.updated","thread",
                obj("id","old0","projectId","p","settledOverride","active","settledAt",at)));
        state.addOlder(page, obj("threads",new JSONArray().put(batch.get(0))
                .put(obj("id","last","projectId","p","settledAt",at))));
        assert state.older("p") == null && state.rows("p",false).size() == 2;
        assert state.settledCount("p") == PAGE_SIZE + 1;
        assert state.rows("p",true).size() == PAGE_SIZE + 1;

        state.shell(snapshot);
        state.addOlder(page, obj("threads",batch));
        assert state.thread("old0") == null && state.remaining("p") == PAGE_SIZE + 1;
        state.addOlder(state.older("p"), obj("threads",new JSONArray()));
        assert state.settledCount("p") == 1 && state.older("p") == null;

        state.open("old0");
        state.shell(snapshot);
        state.detail(obj("kind","snapshot","projection",
                obj("thread",batch.get(0),"messages",new JSONArray())));
        assert state.ready && state.thread("old0") != null;
        assert state.remaining("p") == PAGE_SIZE;
        state.addOlder(state.older("p"), obj("threads",batch));
        assert state.remaining("p") == 1 && state.settledCount("p") == PAGE_SIZE + 2;
    }

    private static void checkFeed() throws Exception {
        Inbox state = new Inbox();
        Feed feed = new Feed();
        feed.rebuild(state, "", "");
        assert feed.current().kind == Feed.Kind.DONE_HEADER && feed.done == 0;
        feed.doneOpen = true;
        feed.rebuild(state, "", feed.current().key());
        feed.move(1);
        assert feed.current().kind == Feed.Kind.DONE_HEADER;
        assert feed.entries.get(1).kind == Feed.Kind.EMPTY;

        String now = "2026-05-01T00:00:00.000Z";
        JSONArray projects = new JSONArray().put(obj("id","p")).put(obj("id","q"));
        JSONArray counts = new JSONArray().put(obj("projectId","p","count",16))
                .put(obj("projectId","q","count",16));
        JSONArray recent = new JSONArray()
                .put(obj("id","reply","projectId","q","status","completed"))
                .put(obj("id","working","projectId","p","status","running"))
                .put(obj("id","done","projectId","q","settledAt",now));
        JSONObject snapshot = obj("kind","snapshot","snapshot",obj("projects",projects,"threads",recent,
                "olderSettled",obj("before",now,"counts",counts)));
        state.shell(snapshot);
        feed = new Feed();
        feed.rebuild(state, "", "");
        assert feed.entries.size() == 5 && feed.done == 33 && feed.working == 1;
        assert feed.current().thread == recent.get(0);
        feed.move(1);
        assert feed.current().kind == Feed.Kind.WORK_HEADER;
        feed.move(feed.cursor - 1);
        assert feed.cursor == 0;
        feed.workOpen = false;
        feed.doneOpen = true;
        feed.rebuild(state, "", "DONE_HEADER");
        assert feed.current().kind == Feed.Kind.DONE_HEADER && feed.cursor == 2;
        assert feed.entries.get(0).thread == recent.get(0);
        assert feed.entries.get(1).kind == Feed.Kind.WORK_HEADER;
        assert feed.entries.get(3).thread == recent.get(2);
        assert feed.entries.get(4).kind == Feed.Kind.MORE;
        Inbox.Older all = state.older("");
        assert all.request().getJSONArray("projectIds").length() == 2;
        String at = "2026-04-01T00:00:00.000Z";
        JSONArray batch = new JSONArray();
        for (int i = 0; i < PAGE_SIZE; ++i)
            batch.put(obj("id","old"+i,"projectId",i%2==0 ? "p" : "q","settledAt",at));
        state.addOlder(all, obj("threads",batch));
        assert state.remaining("") == 2 && state.settledCount("") == 33;
        Inbox.Older one = state.older("p");
        assert one.request().getJSONObject("before").getString("threadId").equals("old29");
        state.addOlder(one, obj("threads",new JSONArray().put(obj("id","pLast","projectId","p","settledAt",at))));
        assert all.request().getJSONArray("projectIds").length() == 1;
        assert all.request().getJSONArray("projectIds").getString(0).equals("q");
        state.addOlder(all, obj("threads",new JSONArray().put(obj("id","qLast","projectId","q","settledAt",at))));
        feed.rebuild(state, "", "thread:old0");
        assert feed.done == 33 && state.older("") == null;
        assert feed.current().thread == batch.get(0);
        feed.doneOpen = false;
        feed.rebuild(state, "", "DONE_HEADER");
        assert feed.done == 33 && feed.entries.size() == 4;
        feed.doneOpen = true;
        feed.rebuild(state, "q", "");
        assert feed.done == 17 && feed.working == 0 && feed.entries.size() == 19;
        feed.rebuild(state, "p", "");
        assert feed.done == 16 && feed.working == 1 && feed.current().kind == Feed.Kind.WORK_HEADER;
        state.shell(obj("kind","thread.updated","thread",obj("id","working","projectId","p","status","completed")));
        feed.rebuild(state, "p", "");
        assert feed.working == 0 && feed.current().kind == Feed.Kind.REGULAR;
    }

    private static void checkReading() throws Exception {
        JSONObject request = recentMessages("a");
        assert request.getJSONArray("fields").length() == 1;
        assert request.getJSONArray("fields").getString(0).equals("messages");
        assert request.getString("threadId").equals("a");
        JSONObject full = thread("a");
        assert full.getBoolean("requestCompletionMarker");
        assert full.getBoolean("acceptHistoryGap");
        JSONObject resume = threadResume("a", 42L, "log-1");
        assert resume.getString("threadId").equals("a");
        assert resume.getLong("afterSequence") == 42L;
        assert resume.getString("eventLogId").equals("log-1");
        assert resume.getBoolean("requestCompletionMarker");
        Inbox state = new Inbox();
        state.open("a");
        JSONObject row = obj("id","a");
        JSONObject last = obj("threadId","a","id","last","createdAt","2026-12-29T10:02:00Z");
        JSONObject first = obj("threadId","a","id","first","createdAt","2026-12-29T10:01:00Z");
        JSONObject preview = obj("thread",row,"messages",new JSONArray().put(last).put(first));
        assert state.projection(preview,false);
        assert state.ready && !state.trimmed && state.timeline().iterator().next() == first;
        assert state.projection(preview,true);
        assert state.ready && state.trimmed && state.timeline().iterator().next() == first;
        assert state.detail(obj("kind","snapshot","projection",preview));
        assert state.timeline().size() == 2 && !state.trimmed;
        assert !state.projection(obj("thread",row,"messages",new JSONArray().put(obj("threadId","b","id","x"))),true);
        assert state.timeline().size() == 2;
        state.open("b");
        assert !state.projection(preview,true);
        assert !state.ready && state.timeline().isEmpty();
        int verBeforeFail = state.transcriptVersion;
        state.failRead("timeout");
        assert state.transcriptVersion == verBeforeFail + 1 && !state.ready && state.readError.equals("timeout");
        // In-place reload clears readError without wiping loaded messages; no-op if already clean.
        state.prepareReload();
        assert state.readError.isEmpty() && state.transcriptVersion == verBeforeFail + 2;
        state.prepareReload();
        assert state.transcriptVersion == verBeforeFail + 2;
        state.open("b");
        assert state.readError.isEmpty();
        assert state.projection(obj("thread",obj("id","b"),"messages",new JSONArray()),true);
        assert state.ready && state.timeline().isEmpty() && !state.trimmed;
        int verAfterProj = state.transcriptVersion;
        // Unrelated shell updates must not bump transcriptVersion; opened thread lastError changes must.
        state.shell(obj("kind","thread.updated","thread",obj("id","other","projectId","p","lastError","boom")));
        assert state.transcriptVersion == verAfterProj;
        state.shell(obj("kind","thread.updated","thread",obj("id","b","projectId","p","lastError","rate limit")));
        assert state.transcriptVersion == verAfterProj + 1;
        state.shell(obj("kind","thread.updated","thread",obj("id","b","projectId","p","lastError","rate limit")));
        assert state.transcriptVersion == verAfterProj + 1;
    }

    private static JSONObject messageEvent(JSONObject message) {
        return obj("kind","event","event",obj("type","message.updated","payload",message));
    }

    private static void checkVisibleUpdates() throws Exception {
        Inbox state = new Inbox();
        state.open("a");
        JSONObject first = obj("threadId","a","id","1","role","assistant","streaming",true);
        assert state.detail(messageEvent(first));
        int version = state.transcriptVersion;
        JSONObject same = new JSONObject(first.toString()).put("updatedAt","later");
        assert !state.detail(messageEvent(same));
        assert state.timeline().iterator().next() == same;
        assert !state.detail(messageEvent(obj("threadId","b","id","1")));
        assert state.transcriptVersion == version;
        JSONObject attachment = new JSONObject(same.toString()).put("attachments",new JSONArray().put("file"));
        assert state.detail(messageEvent(attachment));
        JSONObject done = new JSONObject(attachment.toString()).put("streaming",false);
        assert state.detail(messageEvent(done));
        assert state.detail(messageEvent(new JSONObject(done.toString()).put("role","user")));
        assert state.transcriptVersion == version + 3;
    }

    private static void checkI18n() throws Exception {
        assert I18n.normalize("zh").equals(I18n.ZH);
        assert I18n.normalize("EN").equals(I18n.EN);
        assert I18n.normalize("fr").equals(I18n.AUTO);
        assert I18n.normalize(null).equals(I18n.AUTO);

        I18n.apply(I18n.ZH);
        assert I18n.isChinese() && I18n.mode().equals(I18n.ZH);
        assert I18n.t("完成", "Done").equals("完成");
        assert Inbox.state(obj("status", "completed")).equals("完成");
        assert Inbox.state(obj("status", "running")).equals("执行中");
        assert I18n.elapsed(0).equals("刚刚");
        assert I18n.elapsed(5).equals("5 分钟");
        assert I18n.elapsed(120).equals("2 小时");
        assert I18n.elapsed(2880).equals("2 天");
        assert I18n.httpDenied(401).contains("访问被拒绝");
        assert I18n.headerDescription("已搞定", 3, false).equals("已搞定 3，展开");
        try { base("http://example.org"); throw new AssertionError("expected zh error"); }
        catch (IllegalArgumentException e) { assert e.getMessage().contains("HTTP 仅限局域网"); }

        I18n.apply(I18n.EN);
        assert !I18n.isChinese() && I18n.mode().equals(I18n.EN);
        assert I18n.t("完成", "Done").equals("Done");
        assert Inbox.state(obj("status", "completed")).equals("Done");
        assert Inbox.state(obj("status", "running")).equals("Running");
        assert Inbox.state(obj("status", "waiting")).equals("Needs PC");
        assert I18n.elapsed(0).equals("Just now");
        assert I18n.elapsed(5).equals("5m");
        assert I18n.elapsed(120).equals("2h");
        assert I18n.elapsed(2880).equals("2d");
        assert I18n.httpDenied(403).contains("Access denied (HTTP 403)");
        assert I18n.headerDescription("Settled", 3, true).equals("Settled 3, collapse");
        try { base("http://example.org"); throw new AssertionError("expected en error"); }
        catch (IllegalArgumentException e) { assert e.getMessage().contains("private LAN"); }

        I18n.apply(I18n.AUTO);
        assert I18n.mode().equals(I18n.AUTO);
    }

    private static void checkMarkdown() {
        final StringBuilder events = new StringBuilder();
        Markdown.Sink sink = new Markdown.Sink() {
            @Override public void text(String s, int style) {
                events.append("[T:").append(style).append(':').append(s).append(']');
            }
            @Override public void heading(int level, String content) {
                events.append("[H").append(level).append(':');
                Markdown.parseInline(content, Markdown.BOLD, this);
                events.append(']');
            }
            @Override public void codeBlock(String lang, String code) {
                events.append("[CODE:").append(lang).append(':').append(code).append(']');
            }
            @Override public void quote(String content) {
                events.append("[Q:").append(content).append(']');
            }
            @Override public void listItem(int indent, String marker, int markerStyle, String content) {
                events.append("[LI:").append(indent).append(':').append(marker);
                Markdown.parseInline(content, Markdown.PLAIN, this);
                events.append(']');
            }
            @Override public void tableRow(String[] cells, boolean header) {
                events.append(header ? "[TH:" : "[TD:").append(String.join("|", cells)).append(']');
            }
            @Override public void rule() { events.append("[HR]"); }
            @Override public void newline() { events.append('\n'); }
        };
        I18n.apply(I18n.EN);
        String doc = "# Title **v1**\n\n"
                + "Use `foo_bar` with snake_case_id, **bold**, *italic*, ~~old~~, [docs](https://t3.codes), ![shot](a.png)\n\n"
                + "- [x] Gzip sync\n"
                + "- [ ] Images\n"
                + "1. First item\n\n"
                + "> Quote line\n\n"
                + "| Feature | State |\n"
                + "| --- | --- |\n"
                + "| Markdown | Ready |\n\n"
                + "---\n\n"
                + "```java\nint a = 1 * 2;\n```";
        Markdown.parse(doc, sink);
        String out = events.toString();
        assert out.contains("[H1:[T:1:Title ][T:1:v1]]") : out;
        assert out.contains("[T:4:foo_bar]") : out;
        assert out.contains("snake_case_id") && !out.contains("[T:2:case]") : out;
        assert out.contains("[T:1:bold]") : out;
        assert out.contains("[T:2:italic]") : out;
        assert out.contains("[T:8:old]") : out;
        assert out.contains("[T:16:docs]") : out;
        assert out.contains("[T:128:[Image: shot]]") : out;
        assert out.contains("[LI:0:☑ [T:0:Gzip sync]]") : out;
        assert out.contains("[LI:0:☐ [T:0:Images]]") : out;
        assert out.contains("[LI:0:1. [T:0:First item]]") : out;
        assert out.contains("[Q:Quote line]") : out;
        assert out.contains("[TH:Feature|State]") : out;
        assert out.contains("[TD:Markdown|Ready]") : out;
        assert out.contains("[HR]") : out;
        assert out.contains("[CODE:java:int a = 1 * 2;]") : out;

        // Streaming unclosed code block and Chinese image placeholder
        events.setLength(0);
        I18n.apply(I18n.ZH);
        Markdown.parse("![架构](x.png)\n```sh\necho hi", sink);
        assert events.toString().contains("〔图片: 架构〕") : events;
        assert events.toString().contains("[CODE:sh:echo hi]") : events;
        I18n.apply(I18n.AUTO);

        // Density-scaled dp helper for Markdown indents & quote bar
        assert Markdown.dpToPx(10, 1.0f) == 10;
        assert Markdown.dpToPx(10, 2.0f) == 20;
        assert Markdown.dpToPx(3, 2.0f) == 6;
        assert Markdown.dpToPx(14, 1.5f) == 21;
        assert Markdown.dpToPx(10, 0f) == 10;

        // Incremental per-message render cache: unchanged messages are not re-parsed during streaming.
        Markdown.Cache<String> cache = new Markdown.Cache<>();
        int[] renders = {0};
        Markdown.Cache.Renderer<String> render = (text, streaming) -> {
            renders[0]++;
            return (streaming ? "S:" : "F:") + text;
        };
        cache.setScope("t1:zh");
        assert cache.getOrRender("m1", "user", "hello", false, render).equals("F:hello");
        assert cache.getOrRender("m2", "assistant", "par", true, render).equals("S:par");
        assert renders[0] == 2;
        // Streaming update only re-renders m2, m1 is a cache hit.
        assert cache.getOrRender("m1", "user", "hello", false, render).equals("F:hello");
        assert cache.getOrRender("m2", "assistant", "part 2", true, render).equals("S:part 2");
        assert renders[0] == 3;
        // Streaming -> finalized re-renders m2 once, then hits cache.
        assert cache.getOrRender("m2", "assistant", "part 2", false, render).equals("F:part 2");
        assert cache.getOrRender("m2", "assistant", "part 2", false, render).equals("F:part 2");
        assert renders[0] == 4;
        // Scope change (language or thread switch) invalidates cache.
        cache.setScope("t1:en");
        assert cache.getOrRender("m1", "user", "hello", false, render).equals("F:hello");
        assert renders[0] == 5;
        // Retain evicts messages outside the visible window.
        cache.retain(new java.util.HashSet<>(java.util.Collections.singletonList("m2")));
        assert cache.getOrRender("m1", "user", "hello", false, render).equals("F:hello");
        assert renders[0] == 6;
        cache.getOrRender("m1", "assistant", "hello", false, render);
        assert renders[0] == 7 : "role change should refresh the heading";
        cache.clear();
        cache.getOrRender("m1", "assistant", "hello", false, render);
        assert renders[0] == 8;
    }

    private static void checkFrames() throws Exception {
        String small = "{\"projection\":{\"thread\":{},\"messages\":[],\"nodes\":[1]},\"sequence\":4294967296}";
        JSONObject event = (JSONObject) FrameReader.parse(small);
        assert event.getLong("sequence") == 4294967296L;
        assert event.getJSONObject("projection").has("nodes");
        String large = small.replace("[1]", "[\"" + new String(new char[33000]).replace('\0', 'a') + "\"]");
        JSONObject snapshot = (JSONObject) FrameReader.parse(large);
        assert !snapshot.getJSONObject("projection").has("nodes");
        assert snapshot.getJSONObject("projection").getJSONArray("messages").length() == 0;
        JSONObject bounded = FrameReader.parseBounded(new java.io.StringReader(small), small.length());
        assert !bounded.getJSONObject("projection").has("nodes");
        try {
            FrameReader.parseBounded(new java.io.StringReader(small), small.length() - 1);
            throw new AssertionError("oversized snapshot accepted");
        } catch (java.io.IOException expected) { }
        String deep = "true";
        for (int i = 0; i < 81; i++) deep = "[" + deep + "]";
        try {
            FrameReader.parse(deep);
            throw new AssertionError("deep frame accepted");
        } catch (JSONException expected) { }
        try {
            FrameReader.parseObject(new java.io.StringReader("{\"extra\":" + deep + "}"), false);
            throw new AssertionError("deep handshake accepted");
        } catch (JSONException expected) { }
        assert ((JSONArray) FrameReader.parse("[{\"values\":[true,null,\"[{}]\"]}]"))
                .getJSONObject(0).getJSONArray("values").isNull(1);
    }

    private static void checkModelSelection() throws Exception {
        Inbox state = new Inbox();
        JSONObject old = obj("model", "old"), latest = obj("model", "latest");
        JSONArray rows = new JSONArray()
                .put(obj("id","1","projectId","p","updatedAt","01","modelSelection",old))
                .put(obj("id","2","projectId","p","updatedAt","02","modelSelection",latest))
                .put(obj("id","3","projectId","p","updatedAt","03"))
                .put(obj("id","4","projectId","q","updatedAt","04","modelSelection",old));
        state.shell(obj("kind","snapshot","snapshot",obj("projects",new JSONArray().put(obj("id","p")),
                "threads",rows)));
        assert state.model("p") == latest && state.model("") == latest;
        assert state.model("q") == old && state.model("missing") == null;
        state.shell(obj("kind","project.updated","project",obj("id","p","defaultModelSelection",old)));
        assert state.model("p") == old;
    }

    public static void main(String[] args) throws Exception {
        checkFrames();
        checkModelSelection();
        checkI18n();
        checkMarkdown();
        checkReading();
        checkVisibleUpdates();
        checkFeed();
        checkSettled();
        checkCloseThread();
        assert base("192.168.1.9").equals("http://192.168.1.9:3773");
        assert base("https://t3.example.org/").equals("https://t3.example.org");
        rejects("http://example.org");
        rejects("http://172.32.0.1");
        rejects("http://10.1.1000.1");
        rejects("http://10.1.0.1/?token=x");
        rejects("https://user:pass@t3.example.org");
        Pairing lan = new Pairing("http://192.168.1.9:3773/pair#token=Demo123", "");
        assert lan.origin.equals("http://192.168.1.9:3773");
        assert lan.code.equals("Demo123");
        assert new Pairing("192.168.1.9", " 123 ").code.equals("123");
        assert new Pairing("https://test.example.org/pair#token=a", "a").origin.equals("https://test.example.org");
        assert base("demo.t3coderelay.com").equals("https://demo.t3coderelay.com");
        rejectsPair("http://test.example.org/pair#token=a", "");
        rejectsPair("https://user:pass@test.example.org/pair#token=a", "");
        rejectsPair("https://test.example.org/pair?foo=bar#token=a", "");
        rejectsPair("https://test.example.org/pair#token=a&token=b", "");
        rejectsPair("https://test.example.org/pair#token=a", "b");
        rejectsPair("https://test.example.org/pair#token=", "");
        rejectsPair("https://test.example.org/other#token=a", "");
        rejectsPair("https://test.example.org", "https://test.example.org/pair#token=a");
        JSONObject model = obj("instanceId","test","model","offline");
        JSONObject row = obj("id","a","projectId","project","activeRunId","1","modelSelection",model);
        JSONArray projects = new JSONArray().put(obj("id","project"));
        Inbox state = new Inbox();
        state.shell(obj("kind","snapshot","snapshot",obj("projects",projects,"threads",new JSONArray().put(row))));
        state.shell(obj("kind","snapshot","resolvedRepositoryIdentityRoots",new JSONArray(),
                "snapshot",obj("projects",projects,"threads",new JSONArray())));
        assert state.rows("project").size() == 1;
        assert model == state.model("project");
        state.open("a");
        assert state.run().equals("1");
        assert Inbox.busy(row);
        JSONArray data = new JSONArray();
        for (int i=0;i<75;++i) data.put(obj("threadId","a","id",""+i,"text","before"));
        state.detail(obj("kind","snapshot","projection",obj("thread",row,"messages",data)));
        assert state.trimmed && state.ready && state.timeline().size()==60;
        state.detail(obj("kind","event","event",obj("type","message.updated","payload",
                obj("threadId","a","id","15","text","after"))));
        assert state.timeline().size()==60;
        assert str(state.timeline().iterator().next(),"text").equals("after");
        state.open("b");
        state.detail(obj("kind","snapshot","projection",obj("thread",row,"messages",data)));
        assert !state.ready && state.timeline().isEmpty();
        assert launch("project",model,"hi").getString("runtimeMode").equals("approval-required");
        assert message("a","hi").getJSONObject("dispatchMode").getString("type").equals("start_immediately");
        assert stop("a","one").getString("runId").equals("one");
        System.out.println("OK: i18n, markdown, preview, chronological messages, inline groups, project filters, pagination, socket close, addresses, shell enrichment, thread isolation, bounded history, commands");
    }
}
