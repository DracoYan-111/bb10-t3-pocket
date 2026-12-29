package top.dracoyan.t3pocket;

import java.util.UUID;
import org.json.*;
import okhttp3.HttpUrl;
import static top.dracoyan.t3pocket.I18n.t;

final class Wire {
    static final int PAGE_SIZE = 30;

    private Wire() {}

    static final class Pairing {
        final String origin, code;

        Pairing(String address, String enteredCode) {
            String raw = address.trim();
            String secret = enteredCode.trim();
            if (raw.contains("#")) {
                HttpUrl link = HttpUrl.parse(raw);
                String fragment = link == null ? null : link.fragment();
                if (fragment == null || !fragment.matches("token=[A-Za-z0-9_-]+")
                        || !"/pair".equals(link.encodedPath())) {
                    throw new IllegalArgumentException(t("配对链接格式不正确", "Invalid pairing link format"));
                }
                String embedded = fragment.substring("token=".length());
                if (!secret.isEmpty() && !secret.equals(embedded)) {
                    throw new IllegalArgumentException(t("配对码与链接不一致，请清空配对码后重试",
                            "Pairing code does not match the link. Clear the code field and retry"));
                }
                secret = embedded;
                raw = link.newBuilder().encodedPath("/").fragment(null).build().toString();
            }
            origin = base(raw);
            if (secret.isEmpty()) throw new IllegalArgumentException(t("请填写配对码", "Enter the pairing code"));
            if (secret.contains("://") || secret.contains("#"))
                throw new IllegalArgumentException(t("请将配对链接填入电脑地址栏",
                        "Paste the pairing link into the server address field"));
            code = secret;
        }
    }

    static String base(String input) {
        String raw = input.trim();
        if (raw.matches("(?i)[a-z0-9-]+\\.t3coderelay\\.com/?")) {
            raw = "https://" + raw;
        } else if (!raw.contains("://")) {
            raw = "http://" + raw + (raw.contains(":") ? "" : ":3773");
        }
        HttpUrl url = HttpUrl.parse(raw);
        if (url == null || !url.username().isEmpty() || !url.password().isEmpty()
                || url.fragment() != null || url.query() != null || !url.encodedPath().equals("/")) {
            throw new IllegalArgumentException(t("请填写服务地址，不含路径、配对码或参数",
                    "Enter the server origin without paths, tokens, or parameters"));
        }
        if (!url.isHttps() && !isPrivateAddress(url.host())) {
            throw new IllegalArgumentException(t("HTTP 仅限局域网 IP，其他地址请用 HTTPS",
                    "HTTP is limited to private LAN IPs; use HTTPS for public hosts"));
        }
        String normalized = url.toString();
        return normalized.substring(0, normalized.length() - 1);
    }

    private static boolean isPrivateAddress(String h) {
        String[] parts = h.split("\\.", -1);
        if (parts.length != 4) return false;
        for (String p : parts) {
            if (!p.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(p) > 255) return false;
        }
        int a = Integer.parseInt(parts[0]), b = Integer.parseInt(parts[1]);
        return a == 10 || a == 127 || (a == 192 && b == 168) || (a == 172 && b >= 16 && b <= 31);
    }

    static JSONObject obj(Object... pairs) {
        JSONObject json = new JSONObject();
        try {
            for (int i = 0; i < pairs.length; i += 2) json.put((String) pairs[i], pairs[i + 1]);
        } catch (JSONException e) {
            throw new IllegalArgumentException(e);
        }
        return json;
    }

    static String str(JSONObject item, String key) {
        return item == null || item.isNull(key) ? "" : item.optString(key, "");
    }

    static String id() { return UUID.randomUUID().toString(); }

    static JSONObject request(String id, String method, JSONObject body) {
        return obj("_tag", "Request", "id", id, "tag", "orchestration." + method,
                "payload", body, "headers", new JSONArray());
    }

    static JSONObject shell() {
        return obj("omitIdleSubagents", true, "omitOlderSettled", true);
    }

    static JSONObject recentMessages(String id) {
        return obj("threadId", id, "fields", new JSONArray().put("messages"),
                "acceptPrunedOffWindowMessages", true, "omitCheckpointFiles", true);
    }

    static JSONObject thread(String id) {
        return obj("threadId", id, "requestCompletionMarker", true,
                "acceptBoundedSnapshot", true, "acceptPrunedOffWindowMessages", true,
                "acceptDeferredWork", true, "acceptDeferredTurns", true,
                "acceptCompactTurnItems", true, "acceptCompactItemBodies", true,
                "acceptHistoryGap", true);
    }

    static JSONObject threadResume(String id, long afterSequence, String eventLogId) {
        return obj("threadId", id, "afterSequence", afterSequence, "eventLogId", eventLogId,
                "requestCompletionMarker", true,
                "acceptBoundedSnapshot", true, "acceptPrunedOffWindowMessages", true,
                "acceptDeferredWork", true, "acceptDeferredTurns", true,
                "acceptCompactTurnItems", true, "acceptCompactItemBodies", true,
                "acceptHistoryGap", true);
    }

    static JSONObject message(String thread, String text) {
        return obj("type", "message.dispatch", "commandId", id(), "messageId", id(),
                "threadId", thread, "text", text, "createdBy", "user", "creationSource", "mobile",
                "attachments", new JSONArray(), "dispatchMode", obj("type", "start_immediately"));
    }

    static JSONObject launch(String project, JSONObject model, String text) {
        String title = text.replace('\n', ' ').trim();
        if (title.length() > 48) title = title.substring(0, Character.isHighSurrogate(title.charAt(47)) ? 47 : 48);
        return obj("commandId", id(), "threadId", id(), "projectId", project, "title", title,
                "creationSource", "mobile", "runtimeMode", "approval-required", "interactionMode", "default",
                "modelSelection", model, "workspaceStrategy", obj("type", "root"),
                "initialMessage", obj("messageId", id(), "text", text, "attachments", new JSONArray()));
    }

    static JSONObject stop(String thread, String run) {
        return obj("type", "run.interrupt", "commandId", id(), "threadId", thread, "runId", run);
    }

    static String failure(JSONObject exit) {
        JSONArray causes = exit.optJSONArray("cause");
        JSONObject first = causes == null ? null : causes.optJSONObject(0);
        String reason = first == null ? "" : str(first.optJSONObject("error"), "message");
        if (reason.isEmpty()) return t("请求未完成，请检查电脑上的会话或配对权限",
                "Request failed. Check the thread on your computer or pairing permissions");
        return reason.substring(0, Math.min(220, reason.length()));
    }
}
