package top.dracoyan.t3pocket;

import java.util.*;
import org.json.*;
import static top.dracoyan.t3pocket.I18n.t;
import static top.dracoyan.t3pocket.Wire.str;

/** The activity owns this state on the main thread. Never persist transcripts. */
final class Inbox {
    private final LinkedHashMap<String, JSONObject> projects = new LinkedHashMap<>();
    private final Map<String, JSONObject> threads = new HashMap<>();
    private final Map<String, Older> older = new LinkedHashMap<>();
    private Older allOlder;
    private final LinkedHashMap<String, JSONObject> messages = new LinkedHashMap<>();
    private static final int HISTORY = 60;
    String opened = "", readError = "";
    boolean trimmed, ready;
    int transcriptVersion;

    void clear() {
        projects.clear();
        threads.clear();
        older.clear();
        allOlder = null;
        open("");
    }

    void open(String threadId) {
        opened = threadId;
        readError = "";
        trimmed = ready = false;
        messages.clear();
        transcriptVersion++;
    }

    void failRead(String reason) {
        ready = false;
        readError = reason;
        transcriptVersion++;
    }

    void prepareReload() {
        if (!readError.isEmpty()) {
            readError = "";
            transcriptVersion++;
        }
    }

    JSONObject project(String id) { return projects.get(id); }
    JSONObject thread(String id) { return threads.get(id); }

    String run() { return str(thread(opened), "activeRunId"); }

    static boolean settled(JSONObject row) {
        String override = str(row, "settledOverride");
        if (!override.isEmpty()) return "settled".equals(override);
        if (!row.isNull("settled")) return row.optBoolean("settled");
        String at = str(row, "settledAt");
        return !at.isEmpty() && at.compareTo(str(row, "unsettledAt")) > 0;
    }

    // The shell includes recent threads plus counts and a cursor for older ones.
    final class Older {
        final String project;
        int remaining;
        JSONObject before;
        boolean requested;

        Older(String project, int remaining, String before) {
            this.project = project;
            this.remaining = remaining;
            this.before = Wire.obj("settledAt", before);
        }

        JSONObject request() {
            JSONArray ids = new JSONArray();
            if (project.isEmpty()) {
                // A filtered view may already have read several pages. Continue
                // from the newest outstanding cursor so no other project is skipped.
                before = null;
                for (Older part : older.values()) {
                    ids.put(part.project);
                    if (before == null || newer(part.before, before)) before = part.before;
                }
            } else ids.put(project);
            return Wire.obj("projectIds", ids, "before", before, "limit", Wire.PAGE_SIZE);
        }
    }

    private static boolean newer(JSONObject a, JSONObject b) {
        int order = str(a, "settledAt").compareTo(str(b, "settledAt"));
        return order > 0 || (order == 0 && str(a, "threadId").compareTo(str(b, "threadId")) < 0);
    }

    Older older(String project) {
        return project.isEmpty() && !older.isEmpty() ? allOlder : older.get(project);
    }

    int remaining(String project) {
        if (project.isEmpty()) {
            int total = 0;
            for (Older part : older.values()) total += part.remaining;
            return total;
        }
        Older page = older(project);
        return page == null ? 0 : page.remaining;
    }

    int settledCount(String project) {
        int count = remaining(project);
        for (JSONObject row : threads.values())
            if (matches(row, project) && settled(row)) ++count;
        return count;
    }

    private void resetOlder(JSONObject info) {
        older.clear();
        allOlder = null;
        String before = str(info, "before");
        if (before.isEmpty()) return;
        JSONArray counts = info.optJSONArray("counts");
        if (counts == null) return;
        for (int i = 0; i < counts.length(); i++) {
            JSONObject entry = counts.optJSONObject(i);
            String id = str(entry, "projectId");
            if (projects.containsKey(id) && entry.optInt("count") > 0)
                older.put(id, new Older(id, entry.optInt("count"), before));
        }
        if (!older.isEmpty()) allOlder = new Older("", 0, before);
    }

    private void rememberOlder(Older page, JSONObject row) {
        String id = str(row, "id");
        // An update from the live subscription wins over a delayed page.
        if (page.project.equals(str(row, "projectId")) && settled(row) && !threads.containsKey(id)
                && row.isNull("deletedAt") && row.isNull("archivedAt") && !id.isEmpty()) {
            threads.put(id, row);
            if (--page.remaining == 0) older.remove(page.project);
        }
    }

    void addOlder(Older page, JSONObject response) throws JSONException {
        if (older(page.project) != page) return;
        JSONArray batch = response.getJSONArray("threads");
        boolean all = page.project.isEmpty();
        for (int i = 0; i < batch.length(); i++) {
            JSONObject row = batch.getJSONObject(i);
            Older part = all ? older.get(str(row, "projectId")) : page;
            if (part != null) rememberOlder(part, row);
        }
        JSONObject last = batch.optJSONObject(batch.length() - 1);
        String at = str(last, "settledAt"), id = str(last, "id");
        if (batch.length() < Wire.PAGE_SIZE || at.isEmpty() || id.isEmpty()
                || id.equals(str(page.before, "threadId"))) {
            if (all) older.clear();
            else older.remove(page.project);
        } else {
            page.before = Wire.obj("settledAt", at, "threadId", id);
            if (all) for (Older part : older.values()) {
                if (newer(part.before, page.before)) part.before = page.before;
            }
        }
    }

    static boolean busy(JSONObject row) {
        String status = str(row, "status");
        return !str(row, "activeRunId").isEmpty() || "running".equals(status)
                || "preparing".equals(status) || "starting".equals(status) || "queued".equals(status)
                || "waiting".equals(status) || (row != null && !row.isNull("pendingRuntimeRequest"));
    }

    static String state(JSONObject row) {
        if (row == null) return "";
        if (!row.isNull("pendingRuntimeRequest") || "waiting".equals(str(row, "status")))
            return t("待电脑处理", "Needs PC");
        if (busy(row)) return t("执行中", "Running");
        switch (str(row, "status")) {
            case "completed": return t("完成", "Done");
            case "failed": return t("失败", "Failed");
            case "cancelled": case "interrupted": return t("已停止", "Stopped");
            default: return t("空闲", "Idle");
        }
    }

    List<JSONObject> projects() { return new ArrayList<>(projects.values()); }

    Map<String, Integer> projectCounts() {
        Map<String, Integer> counts = new HashMap<>();
        for (String id : projects.keySet()) counts.put(id, remaining(id));
        for (JSONObject row : threads.values()) {
            String owner = str(row, "projectId");
            Integer count = counts.get(owner);
            if (count != null) counts.put(owner, count + 1);
        }
        return counts;
    }

    private boolean matches(JSONObject row, String projectId) {
        String owner = str(row, "projectId");
        return projectId.isEmpty() ? projects.containsKey(owner) : projectId.equals(owner);
    }

    List<JSONObject> rows(String projectId) { return rows(projectId, null); }

    List<JSONObject> rows(String projectId, Boolean showSettled) {
        List<JSONObject> result = new ArrayList<>();
        collectRows(projectId, showSettled, result);
        return result;
    }

    // Return the hidden count in the same pass as the visible rows.
    int collectRows(String projectId, Boolean showSettled, List<JSONObject> result) {
        int hidden = 0;
        for (JSONObject t : threads.values()) {
            if (!matches(t, projectId)) continue;
            if (showSettled == null || settled(t) == showSettled) result.add(t);
            else hidden++;
        }
        Collections.sort(result, new Comparator<JSONObject>() {
            @Override public int compare(JSONObject a, JSONObject b) {
                return str(b, "updatedAt").compareTo(str(a, "updatedAt"));
            }
        });
        return hidden;
    }

    JSONObject model(String projectId) {
        JSONObject p = project(projectId);
        if (p != null && p.optJSONObject("defaultModelSelection") != null)
            return p.optJSONObject("defaultModelSelection");
        // Keep the first match on ties, as the previous stable sort did.
        JSONObject latest = null;
        for (JSONObject row : threads.values()) {
            if (!matches(row, projectId) || row.optJSONObject("modelSelection") == null) continue;
            if (latest == null || str(row, "updatedAt").compareTo(str(latest, "updatedAt")) > 0)
                latest = row;
        }
        return latest == null ? null : latest.optJSONObject("modelSelection");
    }

    private void keep(Map<String, JSONObject> map, JSONObject row) {
        String id = str(row, "id");
        if (id.isEmpty()) return;
        if (!row.isNull("archivedAt")) map.remove(id);
        else map.put(id, row);
    }

    void shell(JSONObject item) throws JSONException {
        String prevError = opened.isEmpty() ? "" : str(threads.get(opened), "lastError");
        switch (str(item, "kind")) {
            case "snapshot":
                JSONObject snapshot = item.getJSONObject("snapshot");
                JSONArray ps = snapshot.getJSONArray("projects");
                JSONArray ts = snapshot.getJSONArray("threads");
                // Nightly follows the initial snapshot with a project-only enrichment.
                if (item.has("resolvedRepositoryIdentityRoots") && ts.length() == 0) {
                    for (int i = 0; i < ps.length(); ++i) keep(projects, ps.getJSONObject(i));
                    break;
                }
                projects.clear();
                threads.clear();
                for (int i = 0; i < ps.length(); ++i) keep(projects, ps.getJSONObject(i));
                resetOlder(snapshot.optJSONObject("olderSettled"));
                for (int i = 0; i < ts.length(); ++i) keep(threads, ts.getJSONObject(i));
                break;
            case "project.updated": keep(projects, item.getJSONObject("project")); break;
            case "project.removed":
                projects.remove(str(item, "projectId"));
                older.remove(str(item, "projectId"));
                break;
            case "thread.updated":
                JSONObject t = item.getJSONObject("thread");
                if ("archive".equals(str(item, "location"))) threads.remove(str(t, "id"));
                else keep(threads, t);
                break;
            case "thread.removed": threads.remove(str(item, "threadId")); break;
        }
        if (!opened.isEmpty() && !prevError.equals(str(threads.get(opened), "lastError"))) {
            transcriptVersion++;
        }
    }

    void addLaunched(JSONObject thread) { keep(threads, thread); }

    private boolean update(JSONObject m) {
        String id = str(m, "id");
        if (id.isEmpty() || opened.isEmpty() || !opened.equals(str(m, "threadId"))) return false;
        // Keep fresh metadata without rebuilding the transcript for duplicate events.
        JSONObject old = messages.put(id, m);
        if (old != null && str(old, "text").equals(str(m, "text"))
                && str(old, "role").equals(str(m, "role"))
                && old.optBoolean("streaming") == m.optBoolean("streaming")
                && hasAttachments(old) == hasAttachments(m)) return false;
        if (messages.size() > HISTORY) {
            messages.remove(messages.keySet().iterator().next());
            trimmed = true;
        }
        transcriptVersion++;
        return true;
    }

    static boolean hasAttachments(JSONObject message) {
        JSONArray attachments = message.optJSONArray("attachments");
        return attachments != null && attachments.length() > 0;
    }

    boolean projection(JSONObject projection, boolean partial) throws JSONException {
        JSONObject row = projection.optJSONObject("thread");
        if (opened.isEmpty() || !opened.equals(str(row, "id"))) return false;
        JSONArray data = projection.getJSONArray("messages");
        List<JSONObject> ordered = new ArrayList<>();
        for (int i = 0; i < data.length(); ++i) {
            JSONObject m = data.getJSONObject(i);
            if (opened.equals(str(m, "threadId")) && !str(m, "id").isEmpty()) ordered.add(m);
        }
        if (ordered.isEmpty() && data.length() != 0) return false;
        // The server can return user and assistant records out of chronological order.
        Collections.sort(ordered, (a, b) -> str(a, "createdAt").compareTo(str(b, "createdAt")));
        Older page = older(str(row, "projectId"));
        if (page != null) rememberOlder(page, row);
        trimmed = (partial && !ordered.isEmpty()) || ordered.size() > HISTORY;
        messages.clear();
        for (int i = Math.max(0, ordered.size() - HISTORY); i < ordered.size(); ++i)
            update(ordered.get(i));
        readError = "";
        ready = true;
        transcriptVersion++;
        return true;
    }

    boolean detail(JSONObject item) throws JSONException {
        if ("snapshot".equals(str(item, "kind"))) {
            return projection(item.getJSONObject("projection"), item.optBoolean("hasMoreHistory"));
        } else if ("event".equals(str(item, "kind"))) {
            JSONObject event = item.getJSONObject("event");
            if ("message.updated".equals(str(event, "type"))) {
                return update(event.getJSONObject("payload"));
            }
        }
        return false;
    }

    Collection<JSONObject> timeline() { return messages.values(); }
}
