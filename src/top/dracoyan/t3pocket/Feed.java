package top.dracoyan.t3pocket;

import java.util.*;
import org.json.JSONObject;
import static top.dracoyan.t3pocket.Wire.str;

/** One keyboard order across the inbox, its expandable groups and the pinned last row. */
final class Feed {
    enum Kind { REGULAR, WORK_HEADER, WORK, DONE_HEADER, DONE, MORE, EMPTY, SPACE }

    static final class Row {
        final Kind kind;
        final JSONObject thread;
        Row(Kind kind) { this(kind, null); }
        Row(Kind kind, JSONObject thread) {
            this.kind = kind;
            this.thread = thread;
        }
        String key() { return thread == null ? kind.name() : "thread:" + str(thread, "id"); }
        boolean selectable() { return kind != Kind.EMPTY && kind != Kind.SPACE; }
    }

    final List<Row> entries = new ArrayList<>();
    boolean workOpen = true, doneOpen, highlight;
    int working, done, cursor, doneIndex;

    Row current() { return entries.get(cursor); }

    void rebuild(Inbox inbox, String project, String key) {
        entries.clear();
        List<JSONObject> work = new ArrayList<>(), history = new ArrayList<>();
        // Avoid sorting paginated history while its group is collapsed.
        List<JSONObject> visible = new ArrayList<>();
        int hidden = inbox.collectRows(project, doneOpen ? null : Boolean.FALSE, visible);
        for (JSONObject t : visible) {
            if (doneOpen && Inbox.settled(t)) history.add(t);
            else if (Inbox.busy(t)) work.add(t);
            else entries.add(new Row(Kind.REGULAR, t));
        }
        working = work.size();
        int remaining = inbox.remaining(project);
        done = hidden + history.size() + remaining;
        if (working > 0) {
            if (!doneOpen) entries.add(new Row(Kind.SPACE));
            entries.add(new Row(Kind.WORK_HEADER));
            if (workOpen) for (JSONObject t : work) entries.add(new Row(Kind.WORK, t));
        }
        doneIndex = entries.size();
        entries.add(new Row(Kind.DONE_HEADER));
        if (doneOpen) {
            for (JSONObject t : history) entries.add(new Row(Kind.DONE, t));
            if (remaining > 0) entries.add(new Row(Kind.MORE));
            else if (done == 0) entries.add(new Row(Kind.EMPTY));
        }
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).key().equals(key)) {
                cursor = i;
                return;
            }
        }
        move(key.isEmpty() ? 0 : cursor);
    }

    void move(int target) {
        int last = entries.size() - 1;
        int next = Math.max(0, Math.min(last, target));
        if (!entries.get(next).selectable()) {
            if (next == last || (next > 0 && target < cursor)) --next;
            else ++next;
        }
        cursor = next;
    }
}
