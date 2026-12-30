package top.dracoyan.t3pocket;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.format.Time;
import android.view.*;
import android.widget.*;
import java.util.Locale;
import org.json.JSONObject;
import static top.dracoyan.t3pocket.Feed.Kind;
import static top.dracoyan.t3pocket.I18n.t;
import static top.dracoyan.t3pocket.Ui.*;
import static top.dracoyan.t3pocket.Wire.str;

final class ThreadRows extends BaseAdapter {
    static final int PAPER = 0xfff7f7fa, TEXT = 0xff29212d, MUTED = 0xff716978,
            BLUE = 0xff147ab4, GREEN = 0xff007955, SELECTED = 0xffe4ecf8, HEAD = 36;
    private static final int[] TINTS = {0xfffbe1e7, 0xfff8edcf, 0xffe8e1fa, 0xffdaf1ef, 0xffdfeafd};
    private static final int[] INKS = {0xffba3154, 0xff9a6200, 0xff7754bb, 0xff11786e, 0xff365dac};
    private final Context context;
    private final Ui ui;
    private final Feed feed;
    private final Inbox inbox;
    boolean loading;

    ThreadRows(Context context, Ui ui, Inbox inbox, Feed feed) {
        this.context = context;
        this.ui = ui;
        this.feed = feed;
        this.inbox = inbox;
    }

    // Collapsed, the last header is pinned under the ListView. Expanded, it
    // scrolls with its children, retaining the same keyboard position.
    public int getCount() { return feed.entries.size() - (feed.doneOpen ? 0 : 1); }
    public Feed.Row getItem(int i) { return feed.entries.get(i); }
    public long getItemId(int i) { return i; }
    @Override public int getViewTypeCount() { return Kind.values().length; }
    @Override public int getItemViewType(int i) { return getItem(i).kind.ordinal(); }
    @Override public boolean areAllItemsEnabled() { return false; }
    @Override public boolean isEnabled(int i) { return getItem(i).selectable(); }

    int height(Kind kind) {
        return ui.dp(kind == Kind.REGULAR || kind == Kind.WORK ? 44 : HEAD);
    }

    private int space(int available) {
        for (int i = 0; i < getCount() && available > 0; i++) {
            Kind kind = getItem(i).kind;
            if (kind != Kind.SPACE) available -= height(kind);
        }
        return Math.max(0, available);
    }

    Header newHeader() { return new Header(); }

    void refreshSelection(ListView list, int position) {
        View child = list.getChildAt(position - list.getFirstVisiblePosition());
        if (child == null) return;
        boolean selected = feed.highlight && feed.cursor == position;
        if (child instanceof ThreadLine) ((ThreadLine) child).select(selected);
        else child.setBackgroundColor(selected ? SELECTED : PAPER);
    }

    final class Header extends LinearLayout {
        final TextView label, count;
        final ImageView chevron;

        Header() {
            super(context);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(ui.dp(14), 0, ui.dp(12), 0);
            label = ui.label("", 13, MUTED, true);
            count = ui.label("", 13, MUTED, false);
            count.setPadding(0, 0, ui.dp(4), 0);
            chevron = new ImageView(context);
            chevron.setImageResource(R.drawable.chevron_down);
            ui.add(this, label, 0, FILL, 1);
            ui.add(this, count, WRAP, FILL, 0);
            ui.add(this, chevron, ui.dp(15), ui.dp(15), 0);
        }

        void bind(boolean work, boolean selected) {
            boolean expanded = work ? feed.workOpen : feed.doneOpen;
            String name = work ? t("工作中", "Working") : t("已搞定", "Settled");
            int total = work ? feed.working : feed.done;
            setBackgroundColor(selected ? SELECTED : PAPER);
            label.setText(name);
            count.setText(String.valueOf(total));
            chevron.setRotation(expanded ? 0 : -90);
            setContentDescription(I18n.headerDescription(name, total, expanded));
        }
    }

    private static String shortName(String title) {
        String[] words = title.trim().split("[ _./-]+");
        if (words.length == 0 || words[0].isEmpty()) return "T3";
        String first = words[0];
        String code = words.length > 1 ? first.substring(0, first.offsetByCodePoints(0, 1))
                + words[1].substring(0, words[1].offsetByCodePoints(0, 1))
                : first.substring(0, first.offsetByCodePoints(0, Math.min(2, first.codePointCount(0, first.length()))));
        return code.toUpperCase(Locale.US);
    }

    private static String elapsed(JSONObject t) {
        String at = str(t, "updatedAt");
        if (at.isEmpty()) at = str(t, "settledAt");
        if (at.isEmpty()) return "";
        Time time = new Time(Time.TIMEZONE_UTC);
        try {
            time.parse3339(at);
        } catch (RuntimeException ignored) { return ""; }
        long minutes = (System.currentTimeMillis() - time.toMillis(true)) / 60000;
        return I18n.elapsed(minutes);
    }

    private final class ThreadLine extends LinearLayout {
        final Kind kind;
        final TextView chip, title, meta, model;
        final View divider;
        final GradientDrawable tint = new GradientDrawable();
        final Drawable check, running;
        boolean complete;

        ThreadLine(Kind kind) {
            super(context);
            this.kind = kind;
            boolean compact = kind == Kind.DONE;
            setOrientation(VERTICAL);
            setGravity(compact ? Gravity.CENTER_VERTICAL : Gravity.BOTTOM);
            setPadding(ui.dp(14), 0, ui.dp(14), 0);
            LinearLayout main = ui.stack(HORIZONTAL, 0);
            chip = ui.label("", 10, TEXT, true);
            chip.setGravity(Gravity.CENTER);
            tint.setCornerRadius(ui.dp(5));
            chip.setBackground(tint);
            ui.add(main, chip, ui.dp(21), ui.dp(21), 0);
            title = ui.label("", 15, TEXT, false);
            title.setPadding(ui.dp(6), 0, ui.dp(6), 0);
            ui.add(main, title, 0, FILL, 1);
            meta = ui.label("", compact ? 13 : 12, MUTED, false);
            meta.setCompoundDrawablePadding(ui.dp(3));
            model = ui.label("", 10, MUTED, false);
            model.setMaxWidth(ui.dp(76));
            ui.add(main, compact ? meta : model, WRAP, FILL, 0);
            ui.add(this, main, FILL, ui.dp(22), 0);
            divider = new View(context);
            divider.setBackgroundColor(0xffdfdce5);
            if (!compact) {
                LinearLayout detail = ui.stack(HORIZONTAL, 0);
                detail.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
                ui.add(detail, meta, WRAP, FILL, 0);
                ui.add(this, detail, FILL, ui.dp(17), 0);
                ui.add(this, new Space(context), FILL, ui.dp(2), 0);
                ui.add(this, divider, FILL, 1, 0);
            }
            check = icon(R.drawable.circle_check, GREEN);
            running = icon(R.drawable.loader_circle, BLUE);
        }

        private Drawable icon(int resource, int color) {
            Drawable icon = getResources().getDrawable(resource).mutate();
            icon.setColorFilter(color, android.graphics.PorterDuff.Mode.SRC_IN);
            icon.setBounds(0, 0, ui.dp(12), ui.dp(12));
            return icon;
        }

        void select(boolean selected) {
            setBackgroundColor(selected ? SELECTED : PAPER);
            title.setTextColor(complete || selected ? TEXT : MUTED);
            title.setTypeface(complete || selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }

        void bind(JSONObject t, boolean selected, boolean separated) {
            String project = str(t, "projectId");
            String name = str(inbox.project(project), "title");
            int palette = ((project.hashCode() ^ (project.hashCode() >>> 16)) & Integer.MAX_VALUE) % INKS.length;
            divider.setVisibility(separated ? VISIBLE : INVISIBLE);
            tint.setColor(TINTS[palette]);
            chip.setTextColor(INKS[palette]);
            chip.setText(shortName(name));
            chip.setContentDescription(name);
            String status = str(t, "status");
            complete = kind == Kind.REGULAR && "completed".equals(status);
            select(selected);
            boolean working = kind == Kind.WORK;
            boolean waiting = working && ("waiting".equals(status) || !t.isNull("pendingRuntimeRequest"));
            String text;
            int color = MUTED;
            Drawable icon = null;
            if (complete) {
                text = t("完成", "Done");
                color = GREEN;
                icon = check;
            } else if (working) {
                text = elapsed(t);
                text = (waiting ? t("待电脑处理", "Needs PC") : t("工作中", "Working"))
                        + (text.isEmpty() ? "" : " " + text);
                color = waiting ? 0xffa4610e : BLUE;
                if (!waiting) icon = running;
            } else if (kind == Kind.REGULAR && ("failed".equals(status) || "cancelled".equals(status)
                    || "interrupted".equals(status))) {
                text = Inbox.state(t);
                if ("failed".equals(status)) color = 0xffba3154;
            } else text = elapsed(t);
            title.setText(str(t, "title"));
            meta.setText(text);
            meta.setTextColor(color);
            meta.setTypeface(complete || working ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            meta.setCompoundDrawables(icon, null, null, null);
            model.setText(str(t.optJSONObject("modelSelection"), "model"));
        }
    }

    @Override public View getView(int i, View old, ViewGroup parent) {
        Feed.Row row = getItem(i);
        boolean selected = feed.highlight && feed.cursor == i;
        int h = height(row.kind);
        View view;
        switch (row.kind) {
            case SPACE:
                view = old != null ? old : new Space(context);
                h = space(parent.getMeasuredHeight());
                break;
            case WORK_HEADER: case DONE_HEADER:
                Header header = old == null ? new Header() : (Header) old;
                header.bind(row.kind == Kind.WORK_HEADER, selected);
                view = header;
                break;
            case EMPTY: case MORE:
                TextView action = old == null ? ui.label("", 13, MUTED, false) : (TextView) old;
                action.setText(row.kind == Kind.EMPTY ? t("暂无已搞定会话", "No settled threads")
                        : loading ? t("加载中…", "Loading...") : t("加载更多", "Load more"));
                action.setGravity(Gravity.CENTER);
                action.setBackgroundColor(selected ? SELECTED : PAPER);
                view = action;
                break;
            default:
                ThreadLine line = old == null ? new ThreadLine(row.kind) : (ThreadLine) old;
                line.bind(row.thread, selected, row.kind == Kind.REGULAR && i + 1 < getCount()
                        && getItem(i + 1).kind == Kind.REGULAR);
                view = line;
        }
        if (old == null || view.getLayoutParams().height != h)
            view.setLayoutParams(new AbsListView.LayoutParams(FILL, h));
        return view;
    }
}
