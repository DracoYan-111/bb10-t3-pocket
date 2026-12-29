package top.dracoyan.t3pocket;

import android.content.SharedPreferences;
import java.util.Locale;

/** Lightweight in-app zh/en localization without Android 4.3 locale restart quirks. */
final class I18n {
    static final String AUTO = "auto", ZH = "zh", EN = "en";
    private static final String KEY = "lang";
    private static volatile String mode = AUTO;
    private static volatile boolean chinese = isSystemChinese();

    private I18n() {}

    private static boolean isSystemChinese() {
        Locale locale = Locale.getDefault();
        String lang = locale == null ? "" : locale.getLanguage();
        return "zh".equalsIgnoreCase(lang);
    }

    static String normalize(String code) {
        if (ZH.equalsIgnoreCase(code)) return ZH;
        if (EN.equalsIgnoreCase(code)) return EN;
        return AUTO;
    }

    static void init(SharedPreferences prefs) {
        apply(prefs == null ? AUTO : prefs.getString(KEY, AUTO));
    }

    static void set(SharedPreferences prefs, String code) {
        String normalized = normalize(code);
        if (prefs != null) prefs.edit().putString(KEY, normalized).apply();
        apply(normalized);
    }

    static void apply(String code) {
        String normalized = normalize(code);
        mode = normalized;
        chinese = ZH.equals(normalized) || (AUTO.equals(normalized) && isSystemChinese());
    }

    static String mode() { return mode; }
    static boolean isChinese() { return chinese; }
    static String t(String zh, String en) { return chinese ? zh : en; }

    static String elapsed(long minutes) {
        if (minutes < 1) return t("刚刚", "Just now");
        if (minutes < 60) return chinese ? minutes + " 分钟" : minutes + "m";
        if (minutes < 1440) return chinese ? (minutes / 60) + " 小时" : (minutes / 60) + "h";
        return chinese ? (minutes / 1440) + " 天" : (minutes / 1440) + "d";
    }

    static String httpDenied(int status) {
        return chinese
                ? "访问被拒绝 (HTTP " + status + ")，请检查登录和授权"
                : "Access denied (HTTP " + status + "). Check login and permissions";
    }

    static String httpFailed(int status) {
        return chinese
                ? "T3 请求失败 (HTTP " + status + ")"
                : "T3 request failed (HTTP " + status + ")";
    }

    static String headerDescription(String name, int total, boolean expanded) {
        return chinese
                ? name + " " + total + (expanded ? "，收起" : "，展开")
                : name + " " + total + (expanded ? ", collapse" : ", expand");
    }
}
