package top.dracoyan.t3pocket;

import android.app.*;
import android.content.SharedPreferences;
import android.graphics.drawable.ColorDrawable;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.util.*;
import org.json.JSONObject;
import static android.view.KeyEvent.*;
import static android.widget.LinearLayout.*;
import static top.dracoyan.t3pocket.I18n.t;
import static top.dracoyan.t3pocket.Ui.*;
import static top.dracoyan.t3pocket.Feed.Kind;
import static top.dracoyan.t3pocket.Wire.str;

public final class PocketActivity extends Activity implements Session.Screen {
    private static final int REFRESH_DELAY_MS = 100;
    private final Handler main = new Handler();
    private final Map<String,String> drafts = new HashMap<>();
    private SharedPreferences prefs;
    private Session session;
    private Inbox inbox;
    private Ui ui;
    private LinearLayout root, bar;
    private TextView heading, status, empty, connectButton, messages;
    private EditText host, code, composer;
    private ImageButton send, stop;
    private ThreadRows rows;
    private ThreadRows.Header footer;
    private Feed feed = new Feed();
    private ListView list;
    private ScrollView scroll;
    private String project = "", newProject = "";
    private int returnTop;
    private JSONObject newModel;
    private boolean pairing, composingNew, repaintQueued, initialScroll, sendingText;
    private int renderedTranscriptVersion = -1;
    private boolean renderedChinese;
    private int eaten = -1;
    private boolean confirming;
    private float trackX, trackY;
    private long lastMove;
    private final Runnable draw = () -> { repaintQueued = false; render(); };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("connection", MODE_PRIVATE);
        I18n.init(prefs);
        ui = new Ui(this);
        session = new Session(prefs, this);
        inbox = session.inbox;
        if (session.paired()) showList();
        else pairPage("");
    }

    @Override protected void onStart() {
        super.onStart();
        session.foreground(true);
        if (pairing) render();
    }

    @Override protected void onStop() {
        session.foreground(false);
        cancelDraw();
        super.onStop();
    }

    @Override protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private int dp(int n) { return ui.dp(n); }
    private void tool(int icon, String label, View.OnClickListener action) {
        ui.add(bar, ui.icon(icon, label, action), dp(38), dp(36), 0);
    }

    private void basePage(int background, int toolbar) {
        cancelDraw();
        if (messages != null) ui.clearTranscript();
        messages = empty = connectButton = null;
        send = stop = null;
        host = code = null;
        rows = null;
        pairing = false;
        list = null;
        footer = null;
        scroll = null;
        composer = null;
        root = ui.stack(VERTICAL, background);
        bar = ui.stack(HORIZONTAL, toolbar);
        ui.add(root, bar, FILL, dp(40), 0);
    }

    private void page(boolean hasBack, String title) {
        basePage(BG, BAR);
        if (hasBack) tool(R.drawable.arrow_left, t("返回", "Back"), v -> onBackPressed());
        else {
            ImageView logo = new ImageView(this);
            logo.setImageResource(R.drawable.terminal);
            logo.setPadding(dp(9), dp(8), dp(7), dp(8));
            ui.add(bar, logo, dp(40), dp(40), 0);
        }
        heading = ui.label(title, 16, FG, true);
        ui.add(bar, heading, 0, FILL, 1);
        status = ui.label("", 12, TEAL, false);
        status.setPadding(dp(4), 0, dp(8), 0);
        status.setMaxWidth(dp(110));
        ui.add(bar, status, WRAP, FILL, 0);
        setContentView(root);
    }

    private void pairPage(String problem) {
        String enteredHost = host != null ? host.getText().toString() : session.address();
        String enteredCode = code != null ? code.getText().toString() : "";
        page(false, "T3 Pocket");
        TextView langBtn = ui.label(I18n.isChinese() ? "EN" : "中文", 12, TEAL, true);
        langBtn.setPadding(dp(10), 0, dp(10), 0);
        langBtn.setGravity(Gravity.CENTER);
        langBtn.setFocusable(true);
        langBtn.setContentDescription(t("切换语言", "Language"));
        langBtn.setOnClickListener(v -> chooseLanguage());
        ui.add(bar, langBtn, WRAP, FILL, 0);
        pairing = true;
        ScrollView form = new ScrollView(this);
        ui.add(root, form, FILL, 0, 1);
        LinearLayout fields = ui.stack(VERTICAL, BG);
        fields.setPadding(dp(18), dp(7), dp(18), dp(8));
        form.addView(fields);
        ui.add(fields, ui.label(t("电脑地址或配对链接", "Server address or pairing link"), 13, SUB, true), FILL, dp(27), 0);
        host = ui.field("192.168.1.10:3773", true);
        host.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        host.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        host.setText(enteredHost);
        ui.add(fields, host, FILL, dp(38), 0);
        ui.add(fields, ui.label(t("一次性配对码", "One-time pairing code"), 13, SUB, true), FILL, dp(30), 0);
        code = ui.field(t("配对码", "Pairing code"), true);
        code.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        code.setImeOptions(EditorInfo.IME_ACTION_DONE);
        if (!enteredCode.isEmpty()) code.setText(enteredCode);
        code.setOnEditorActionListener((v, action, key) -> {
            if (key != null && key.getAction() != ACTION_DOWN) return true;
            if (action != EditorInfo.IME_ACTION_DONE && (key == null || key.getKeyCode() != KEYCODE_ENTER))
                return false;
            login();
            return true;
        });
        ui.add(fields, code, FILL, dp(38), 0);
        ui.add(fields, new View(this), FILL, dp(15), 0);
        connectButton = ui.primary(t("连接电脑", "Connect"), v -> login());
        ui.add(fields, connectButton, FILL, dp(40), 0);
        empty = ui.label(problem, 13, ERROR, false);
        empty.setSingleLine(false);
        empty.setPadding(0, dp(10), 0, 0);
        ui.add(fields, empty, FILL, WRAP, 0);
        (enteredHost.isEmpty() ? host : code).requestFocus();
        host.setOnEditorActionListener((v, action, key) -> {
            if (action == EditorInfo.IME_ACTION_NEXT || (key != null && key.getKeyCode() == KEYCODE_ENTER)) {
                code.requestFocus();
                return true;
            }
            return false;
        });
    }

    private void login() {
        if (confirming || session.connecting()) return;
        final Wire.Pairing pair;
        try { pair = new Wire.Pairing(host.getText().toString(), code.getText().toString()); }
        catch (IllegalArgumentException e) { empty.setText(e.getMessage()); return; }
        String address = pair.origin;
        host.setText(address);
        if (code.length() == 0) code.setText(pair.code);
        Runnable connect = () -> {
            empty.setText("");
            session.pair(address, pair.code);
        };
        if (address.startsWith("http:")) {
            confirming = true;
            AlertDialog dialog = new AlertDialog.Builder(this)
                    .setTitle(t("使用局域网明文连接？", "Use unencrypted LAN connection?"))
                    .setMessage(address + t("\n仅在可信 Wi-Fi 中继续。登录凭证和会话内容可能被截获。",
                            "\nOnly continue on trusted Wi-Fi. Credentials and messages may be intercepted."))
                    .setNegativeButton(t("取消", "Cancel"), null)
                    .setPositiveButton(t("继续连接", "Continue"), (d, w) -> connect.run()).create();
            dialog.setOnDismissListener(d -> confirming = false);
            dialog.show();
        } else connect.run();
    }

    private void listTool(int res, String name, View.OnClickListener action) {
        ImageButton button = ui.icon(res, name, action);
        button.setColorFilter(ThreadRows.TEXT);
        button.setFocusable(false);
        ui.add(bar, button, dp(36), dp(36), 0);
    }

    private void showList() {
        if (session.pending()) return;
        inbox.open("");
        composingNew = false;
        basePage(ThreadRows.PAPER, ThreadRows.PAPER);
        status = ui.label("", 15, ThreadRows.TEXT, true);
        status.setPadding(dp(13), 0, dp(5), 0);
        boolean small = getResources().getConfiguration().screenWidthDp < 320;
        ui.add(bar, status, dp(small ? 44 : 99), FILL, 0);
        heading = ui.projectFilter(v -> chooseProject(false));
        ui.add(bar, heading, 0, dp(30), 1);
        ui.add(bar, new View(this), dp(5), 1, 0);
        listTool(R.drawable.plus, t("新建会话", "New thread"), v -> createThread());
        listTool(R.drawable.refresh_cw, t("刷新", "Refresh"), v -> session.reconnect());
        listTool(R.drawable.settings, t("连接设置", "Settings"), v -> settings());

        list = new ListView(this);
        list.setDivider(null);
        list.setCacheColorHint(ThreadRows.PAPER);
        list.setSelector(new ColorDrawable(0));
        boolean returning = !feed.entries.isEmpty();
        rows = new ThreadRows(this, ui, inbox, feed);
        footer = rows.newHeader();
        footer.setOnClickListener(v -> tapRow(feed.doneIndex));
        list.setOnItemClickListener((parent, view, position, id) -> tapRow(position));
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            public void onScrollStateChanged(AbsListView v, int state) {
                if (list != v || state != SCROLL_STATE_IDLE || rows.getCount() == 0) return;
                if (feed.cursor < v.getFirstVisiblePosition() || feed.cursor > v.getLastVisiblePosition()) {
                    selectRow(v.getFirstVisiblePosition(), false);
                }
            }
            public void onScroll(AbsListView v, int start, int visible, int total) {}
        });
        empty = ui.label("", 14, ThreadRows.MUTED, false);
        empty.setGravity(Gravity.CENTER);
        ui.add(root, empty, FILL, 0, 1);
        ui.add(root, list, FILL, 0, 1);
        ui.add(root, footer, FILL, dp(ThreadRows.HEAD), 0);
        render();
        list.setAdapter(rows);
        list.setEmptyView(empty);
        root.setFocusableInTouchMode(true);
        root.setBackground(ui.quietFocus(ThreadRows.PAPER));
        setContentView(root);
        root.requestFocus();
        if (returning && feed.cursor < rows.getCount()) list.setSelectionFromTop(feed.cursor, returnTop);
    }

    private void tapRow(int position) {
        if (position < 0 || position >= feed.entries.size() || !feed.entries.get(position).selectable()) return;
        selectRow(position, false);
        choose();
    }

    private void selectRow(int position, boolean highlight) {
        int previous = feed.cursor;
        feed.move(position);
        feed.highlight = highlight;
        // Recycled rows read the current selection in getView.
        rows.refreshSelection(list, previous);
        if (previous != feed.cursor) rows.refreshSelection(list, feed.cursor);
        if (previous == feed.doneIndex || feed.cursor == feed.doneIndex)
            footer.bind(false, highlight && feed.cursor == feed.doneIndex);
    }

    private void toggle(Kind group) {
        boolean done = group == Kind.DONE_HEADER;
        if (done) feed.doneOpen = !feed.doneOpen;
        else feed.workOpen = !feed.workOpen;
        feed.cursor = done ? feed.doneIndex : feed.cursor;
        render();
        positionGroup(group);
    }

    private void positionGroup(Kind group) {
        boolean done = group == Kind.DONE_HEADER;
        // Wait for the pinned header to leave or rejoin the layout before
        // calculating how many whole rows fit above the expanded group.
        final ListView view = list;
        view.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            public void onGlobalLayout() {
                view.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                if (list != view || rows.getCount() == 0 || feed.current().kind != group) return;
                if (done && !feed.doneOpen) {
                    view.setSelectionFromTop(rows.getCount() - 1, view.getHeight() - rows.height(rows.getItem(rows.getCount() - 1).kind));
                    return;
                }
                if (!done && !feed.workOpen) return;
                int first = feed.cursor;
                int available = view.getHeight() - dp(ThreadRows.HEAD) - (done ? dp(2 * ThreadRows.HEAD) : dp(44));
                while (first > 0) {
                    Kind kind = rows.getItem(first - 1).kind;
                    if (kind == Kind.SPACE) break;
                    available -= rows.height(kind);
                    if (available < 0) break;
                    --first;
                }
                if (first > view.getFirstVisiblePosition() || feed.cursor > view.getLastVisiblePosition())
                    view.setSelectionFromTop(first, 0);
            }
        });
    }

    private void chooseProject(boolean creating) {
        List<JSONObject> projects = inbox.projects();
        if (projects.isEmpty()) { alert(t("没有可用项目", "No projects available")); return; }
        if (creating && projects.size() == 1) { startThread(str(projects.get(0), "id")); return; }
        int offset = creating ? 0 : 1;
        String[] labels = new String[projects.size() + offset];
        if (!creating) labels[0] = t("所有项目", "All projects");
        int checked = creating ? -1 : 0;
        Map<String, Integer> counts = inbox.projectCounts();
        for (int i = 0; i < projects.size(); ++i) {
            JSONObject p = projects.get(i);
            String id = str(p, "id");
            labels[i + offset] = str(p, "title") + "  ·  " + counts.get(id);
            if (id.equals(project)) checked = i + offset;
        }
        new AlertDialog.Builder(this, AlertDialog.THEME_HOLO_LIGHT)
                .setTitle(creating ? t("新建会话 · 选择项目", "New thread · Select project")
                        : t("选择项目", "Select project"))
                .setSingleChoiceItems(labels, checked, (dialog, index) -> {
                    dialog.dismiss();
                    String id = index < offset ? "" : str(projects.get(index - offset), "id");
                    if (creating) startThread(id);
                    else if (!id.equals(project)) filterProject(id);
                }).show();
    }

    private void filterProject(String id) {
        project = id;
        feed = new Feed();
        showList();
    }

    private void settings() {
        if (session.pending()) return;
        String langLabel = I18n.isChinese() ? "语言：简体中文" : "Language: English";
        if (I18n.AUTO.equals(I18n.mode())) langLabel += t("（跟随系统）", " (System)");
        String[] items = {
                t("重新连接", "Reconnect"),
                langLabel,
                t("重新配对", "Re-pair")
        };
        new AlertDialog.Builder(this)
                .setTitle(t("连接设置", "Settings") + "  ·  " + session.address())
                .setItems(items, (d, which) -> {
                    if (which == 0) session.reconnect();
                    else if (which == 1) chooseLanguage();
                    else reset("");
                })
                .setNegativeButton(t("关闭", "Close"), null).show();
    }

    private void chooseLanguage() {
        final String[] codes = {I18n.AUTO, I18n.ZH, I18n.EN};
        String[] labels = {t("跟随系统", "Follow system"), "简体中文", "English"};
        int checked = I18n.ZH.equals(I18n.mode()) ? 1 : I18n.EN.equals(I18n.mode()) ? 2 : 0;
        new AlertDialog.Builder(this)
                .setTitle(t("选择语言", "Language"))
                .setSingleChoiceItems(labels, checked, (dialog, index) -> {
                    dialog.dismiss();
                    applyLanguage(codes[index]);
                }).show();
    }

    private void applyLanguage(String code) {
        I18n.set(prefs, code);
        if (session.online) session.status = t("已连接", "Connected");
        if (pairing) {
            pairPage(empty != null ? empty.getText().toString() : "");
            render();
        } else if (list != null) {
            rememberPosition();
            showList();
        } else if (scroll != null) {
            saveDraft();
            conversation(composingNew);
        }
    }

    private void reset(String message) {
        session.forget();
        drafts.clear();
        project = newProject = "";
        feed = new Feed();
        composingNew = false;
        host = code = null;
        pairPage(message);
    }

    private void choose() {
        if (feed.entries.isEmpty()) return;
        Feed.Row item = feed.current();
        if (item.kind == Kind.DONE_HEADER || item.kind == Kind.WORK_HEADER) {
            toggle(item.kind);
        } else if (item.kind == Kind.MORE) {
            session.loadOlder(project);
        } else if (session.online && item.thread != null) {
            rememberPosition();
            session.watch(str(item.thread, "id"));
            conversation(false);
        }
    }

    private void rememberPosition() {
        View current = list.getChildAt(feed.cursor - list.getFirstVisiblePosition());
        returnTop = current == null ? 0 : current.getTop();
    }

    private void createThread() {
        if (!session.online) return;
        if (project.isEmpty()) chooseProject(true);
        else startThread(project);
    }

    private void startThread(String id) {
        if (!session.online || inbox.project(id) == null) return;
        newProject = id;
        newModel = inbox.model(id);
        if (newModel == null) {
            alert(t("请先在电脑上为这个项目选择默认模型",
                    "Select a default model for this project on your computer first"));
            return;
        }
        rememberPosition();
        conversation(true);
    }

    private String draftKey() { return composingNew ? "new:" + newProject : "chat:" + inbox.opened; }

    private void saveDraft() {
        String text = composer.getText().toString();
        if (text.isEmpty()) drafts.remove(draftKey());
        else drafts.put(draftKey(), text);
    }

    private void conversation(boolean fresh) {
        composingNew = fresh;
        page(true, fresh ? t("新会话", "New thread") : str(inbox.thread(inbox.opened), "title"));
        stop = ui.icon(R.drawable.square, t("停止任务", "Stop run"), v -> stopRun());
        ui.add(bar, stop, dp(38), dp(36), 0);
        tool(R.drawable.arrow_down, t("最新消息", "Jump to latest"), v -> bottom());
        tool(R.drawable.refresh_cw, t("刷新会话", "Refresh thread"), v -> refreshConversation());
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        scroll.setForeground(null);
        scroll.setFocusable(false);
        heading.setFocusableInTouchMode(true);
        heading.setBackground(ui.quietFocus(BAR));
        messages = ui.label("", 15, FG, false);
        messages.setSingleLine(false);
        messages.setHorizontallyScrolling(false);
        messages.setEllipsize(null);
        messages.setGravity(Gravity.TOP);
        messages.setLineSpacing(dp(2), 1f);
        messages.setPadding(dp(13), dp(10), dp(13), dp(12));
        scroll.addView(messages, new ScrollView.LayoutParams(FILL, WRAP));
        ui.add(root, scroll, FILL, 0, 1);
        LinearLayout input = ui.stack(HORIZONTAL, BAR);
        input.setPadding(dp(7), dp(6), dp(2), dp(6));
        composer = ui.field(fresh ? t("新任务", "New task") : t("回复", "Reply"), false);
        composer.setMaxLines(3);
        composer.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        String draft = drafts.get(draftKey());
        if (draft != null) { composer.setText(draft); composer.setSelection(draft.length()); }
        ui.add(input, composer, 0, WRAP, 1);
        send = ui.icon(R.drawable.send, t("发送", "Send"), v -> sendText());
        ui.add(input, send, dp(42), dp(38), 0);
        ui.add(root, input, FILL, WRAP, 0);
        initialScroll = true;
        renderedTranscriptVersion = -1;
        if (fresh) composer.requestFocus();
        else heading.requestFocus();
        render();
    }

    private void refreshConversation() {
        if (session.pending()) return;
        if (session.online && !inbox.opened.isEmpty()) {
            if (inbox.timeline().isEmpty()) initialScroll = true;
            session.refreshThread();
            render();
        } else session.reconnect();
    }

    private boolean canSend() {
        if (!session.online || session.pending()) return false;
        if (composingNew) return inbox.project(newProject) != null;
        JSONObject thread = inbox.thread(inbox.opened);
        return inbox.ready && thread != null && !Inbox.busy(thread);
    }

    private void sendText() {
        if (!canSend()) { alert(t("当前无法发送，请检查连接和任务状态",
                "Cannot send right now. Check connection and run status")); return; }
        String text = composer.getText().toString().trim();
        if (text.isEmpty()) return;
        sendingText = true;
        session.submit(composingNew ? Wire.launch(newProject, newModel, text) : Wire.message(inbox.opened, text), composingNew);
        // Don't accept new keystrokes between submission and the delayed repaint.
        composer.setEnabled(!session.pending());
    }

    private void stopRun() {
        String thread = inbox.opened, run = inbox.run();
        if (session.pending() || run.isEmpty() || !session.online) return;
        new AlertDialog.Builder(this).setTitle(t("停止当前任务？", "Stop current run?"))
                .setMessage(str(inbox.thread(thread), "title"))
                .setNegativeButton(t("取消", "Cancel"), null)
                .setPositiveButton(t("停止", "Stop"), (dialog, which) -> {
                    if (!thread.equals(inbox.opened) || !run.equals(inbox.run()) || !session.online) {
                        alert(t("任务状态已改变", "Run state changed"));
                        return;
                    }
                    sendingText = false;
                    session.submit(Wire.stop(thread, run), false);
                }).show();
    }

    @Override public void accepted(String createdThread) {
        if (sendingText && composer != null) {
            drafts.remove(draftKey());
            composer.setText("");
            if (!createdThread.isEmpty()) {
                feed.workOpen = true;
                feed.rebuild(inbox, project, "thread:" + createdThread);
                returnTop = 0;
                session.watch(createdThread);
                conversation(false);
            }
            readMode();
            bottom();
        }
        sendingText = false;
    }

    @Override public void alert(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    @Override public void unavailable(String problem) {
        if (pairing) {
            empty.setText(problem);
            connectButton.setEnabled(true);
            connectButton.setText(t("连接电脑", "Connect"));
            status.setText("");
            if (session.paired()) {
                new AlertDialog.Builder(this).setTitle(t("连接未完成", "Connection incomplete")).setMessage(problem)
                        .setNegativeButton(t("重新配对", "Re-pair"), (d, w) -> reset(""))
                        .setPositiveButton(t("重试", "Retry"), (d, w) -> session.reconnect()).show();
            }
            return;
        }
        refresh();
        if (!isFinishing()) new AlertDialog.Builder(this).setTitle(t("连接已断开", "Disconnected")).setMessage(problem)
                .setNeutralButton(t("重新配对", "Re-pair"), (d, w) -> reset(""))
                .setNegativeButton(t("关闭", "Close"), null)
                .setPositiveButton(t("重试", "Retry"), (d, w) -> session.reconnect()).show();
    }

    @Override public void refresh() {
        if (!repaintQueued) {
            repaintQueued = true;
            main.postDelayed(draw, REFRESH_DELAY_MS);
        }
    }

    private void cancelDraw() {
        if (repaintQueued) main.removeCallbacks(draw);
        repaintQueued = false;
    }

    private void render() {
        if (pairing) {
            if (session.online) {
                code.setText("");
                host = code = null;
                showList();
                return;
            }
            boolean wait = session.connecting();
            connectButton.setText(wait ? t("连接中…", "Connecting...") : t("连接电脑", "Connect"));
            connectButton.setEnabled(!wait);
            return;
        }
        if (list != null) renderList();
        else renderConversation();
    }

    private void renderList() {
        boolean small = getResources().getConfiguration().screenWidthDp < 320;
        status.setText(session.online ? (small ? "T3" : "T3 Pocket") : session.status);
        status.setTextColor(session.online ? ThreadRows.TEXT : 0xffa4610e);
        heading.setText(project.isEmpty() ? t("所有项目", "All projects") : str(inbox.project(project), "title"));
        boolean fresh = feed.entries.isEmpty() || (!feed.doneOpen && feed.doneIndex == 0 && !feed.highlight);
        String key = fresh ? "" : feed.current().key();
        int previous = feed.cursor;
        int visibleHistory = feed.entries.size() - feed.doneIndex - 1;
        feed.rebuild(inbox, project, key);
        Inbox.Older older = inbox.older(project);
        if (feed.doneOpen && older != null && !older.requested) session.loadOlder(project);
        rows.loading = session.loadingOlder();
        if ("MORE".equals(key) && previous < feed.entries.size() &&
                feed.entries.get(previous).kind == Kind.DONE) feed.cursor = previous;
        footer.setVisibility(feed.doneOpen ? View.GONE : View.VISIBLE);
        footer.bind(false, feed.highlight && feed.cursor == feed.doneIndex);
        rows.notifyDataSetChanged();
        if (feed.doneOpen && feed.current().kind == Kind.DONE_HEADER && visibleHistory > 0
                && visibleHistory <= 2 && feed.entries.size() - feed.doneIndex - 1 > 2)
            positionGroup(Kind.DONE_HEADER);
        empty.setText(session.online ? t("暂无进行中的会话", "No active threads") : session.status);
    }

    private void renderConversation() {
        JSONObject thread = inbox.thread(inbox.opened);
        String badge = composingNew ? t("需审批", "Approval")
                : session.refreshingThread() ? t("刷新中…", "Refreshing...")
                : thread == null ? t("不可用", "Unavailable") : Inbox.state(thread);
        if (!inbox.readError.isEmpty()) badge = t("同步失败", "Sync failed");
        status.setText(session.pending() ? t("提交中…", "Sending...") : session.online ? badge : session.status);
        status.setTextColor(session.online && inbox.readError.isEmpty() && !session.refreshingThread() && !Inbox.busy(thread) ? TEAL : AMBER);
        if (thread != null) heading.setText(str(thread, "title"));
        stop.setVisibility(!composingNew && !inbox.run().isEmpty() ? View.VISIBLE : View.GONE);
        boolean enabled = canSend();
        send.setEnabled(enabled);
        send.setAlpha(enabled ? 1f : .35f);
        composer.setEnabled(!session.pending());
        if (composingNew) {
            messages.setText(str(inbox.project(newProject), "title") + "\n\n" +
                    str(newModel, "instanceId") + "  ·  " + str(newModel, "model")
                    + t("\n项目根目录", "\nProject root"));
            return;
        }
        if (renderedTranscriptVersion != inbox.transcriptVersion || renderedChinese != I18n.isChinese()) {
            boolean atEnd = initialScroll || scroll.getScrollY() + scroll.getHeight() >= messages.getHeight() - dp(30);
            messages.setText(ui.transcript(inbox));
            renderedTranscriptVersion = inbox.transcriptVersion;
            renderedChinese = I18n.isChinese();
            if (atEnd) bottom();
        }
        if (inbox.ready) initialScroll = false;
    }

    private void bottom() {
        final ScrollView view = scroll;
        if (view != null) view.post(() -> {
            if (scroll == view) view.scrollTo(0, messages.getHeight());
        });
    }

    private void readMode() {
        if (scroll == null) return;
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(composer.getWindowToken(), 0);
        heading.requestFocus();
    }

    private void moveTo(int index) {
        selectRow(index, true);
        int target = feed.cursor;
        if (target >= rows.getCount()) return;
        int first = list.getFirstVisiblePosition();
        int last = list.getLastVisiblePosition();
        if (target <= first) list.setSelection(target);
        else if (target >= last) {
            int height = rows.height(feed.current().kind);
            list.setSelectionFromTop(target, Math.max(0, list.getHeight() - height));
        }
    }

    @Override public void onBackPressed() {
        if (pairing) { super.onBackPressed(); return; }
        if (session.pending()) { alert(t("正在等待电脑确认", "Waiting for computer confirmation")); return; }
        if (scroll != null) {
            if (composer.isFocused()) { readMode(); return; }
            saveDraft();
            session.watch("");
            showList();
        } else if (feed.doneOpen) {
            toggle(Kind.DONE_HEADER);
        } else if (!project.isEmpty()) {
            filterProject("");
        } else super.onBackPressed();
    }

    private boolean navigate(int key, boolean shift) {
        if (pairing) return false;
        if (composer != null && composer.isFocused()) return false;
        if (key == KEYCODE_MENU && list != null) { settings(); return true; }
        if (key == KEYCODE_R && !session.pending()) { refreshConversation(); return true; }
        if (key == KEYCODE_DPAD_LEFT || key == KEYCODE_ESCAPE) { onBackPressed(); return true; }
        boolean center = key == KEYCODE_DPAD_CENTER || key == KEYCODE_ENTER || key == KEYCODE_BUTTON_A;
        if (list != null) {
            int current = feed.cursor;
            if (center || key == KEYCODE_DPAD_RIGHT) choose();
            else if (key == KEYCODE_DPAD_UP) moveTo(current - 1);
            else if (key == KEYCODE_DPAD_DOWN) moveTo(current + 1);
            else if (key == KEYCODE_SPACE) moveTo(current + (shift ? -1 : 1) * Math.max(1, list.getChildCount() - 1));
            else if (key == KEYCODE_T) moveTo(0);
            else if (key == KEYCODE_B) moveTo(feed.entries.size() - 1);
            else if (key == KEYCODE_P) chooseProject(false);
            else if (key == KEYCODE_N) createThread();
            else if (key == KEYCODE_L) chooseLanguage();
            else return false;
        } else if (scroll != null) {
            if (center || key == KEYCODE_I || key == KEYCODE_DPAD_RIGHT) composer.requestFocus();
            else if (key == KEYCODE_T) scroll.scrollTo(0, 0);
            else if (key == KEYCODE_B) bottom();
            else if (key == KEYCODE_DPAD_DOWN) scroll.scrollBy(0, dp(42));
            else if (key == KEYCODE_DPAD_UP) scroll.scrollBy(0, -dp(42));
            else if (key == KEYCODE_SPACE) scroll.scrollBy(0, (shift ? -1 : 1) * Math.max(dp(40), scroll.getHeight() - dp(24)));
            else if (key == KEYCODE_X) stopRun();
            else return false;
        } else return false;
        return true;
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int key = e.getKeyCode();
        if (e.getAction() == ACTION_UP && key == eaten) { eaten = -1; return true; }
        if (e.getAction() == ACTION_DOWN && !pairing) {
            if (e.getRepeatCount() > 0 && key == eaten && key != KEYCODE_DPAD_UP && key != KEYCODE_DPAD_DOWN)
                return true;
            if (composer != null && composer.isFocused()) {
                if (key == KEYCODE_ENTER && !e.isShiftPressed()
                        && BaseInputConnection.getComposingSpanStart(composer.getText()) < 0) {
                    if (e.getRepeatCount() == 0) sendText();
                    eaten = key;
                    return true;
                }
                if (key == KEYCODE_ESCAPE) { readMode(); eaten = key; return true; }
            } else if (navigate(key, e.isShiftPressed())) {
                eaten = key;
                return true;
            }
        }
        return super.dispatchKeyEvent(e);
    }

    private boolean track(float x, float y) {
        if (pairing || (composer != null && composer.isFocused())) return false;
        long now = SystemClock.uptimeMillis();
        if (now - lastMove > 350) { trackX = trackY = 0; lastMove = now - 90; }
        trackX += x;
        trackY += y;
        if (now - lastMove < 85 || Math.max(Math.abs(trackX), Math.abs(trackY)) < .65f) return true;
        // Horizontal swipes never open or leave a thread by accident.
        if (Math.abs(trackY) >= Math.abs(trackX)) navigate(trackY > 0 ? KEYCODE_DPAD_DOWN : KEYCODE_DPAD_UP, false);
        trackX = trackY = 0;
        lastMove = now;
        return true;
    }

    @Override public boolean dispatchTrackballEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_MOVE && track(e.getX(), e.getY())) return true;
        if (e.getAction() == MotionEvent.ACTION_DOWN && navigate(KEYCODE_DPAD_CENTER, false)) return true;
        return super.dispatchTrackballEvent(e);
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_SCROLL && track(0f, -e.getAxisValue(MotionEvent.AXIS_VSCROLL)))
            return true;
        return super.dispatchGenericMotionEvent(e);
    }
}
