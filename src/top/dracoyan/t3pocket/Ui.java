package top.dracoyan.t3pocket;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.*;
import android.text.style.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import org.json.JSONObject;
import static top.dracoyan.t3pocket.I18n.t;
import static top.dracoyan.t3pocket.Wire.str;

final class Ui {
    private static final int TRANSCRIPT_CHARS = 32000, MESSAGE_CHARS = 10000;
    static final int BG = 0xff111516, BAR = 0xff1b2123, LINE = 0xff313a3c, FG = 0xfff0f4f3,
            SUB = 0xffb3c1c4, TEAL = 0xff68e2bc, HILITE = 0xff213d37, AMBER = 0xffffc275,
            ERROR = 0xffff9690, INK = 0xff112a24;
    static final int FILL = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private final Context context;
    private final Markdown.Cache<SpannableStringBuilder> messageCache = new Markdown.Cache<>();

    Ui(Context context) { this.context = context; }

    int dp(int value) { return Math.round(context.getResources().getDisplayMetrics().density * value); }

    LinearLayout stack(int orientation, int color) {
        LinearLayout v = new LinearLayout(context);
        v.setOrientation(orientation);
        v.setBackgroundColor(color);
        if (orientation == LinearLayout.HORIZONTAL) v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }

    void add(LinearLayout parent, View v, int w, int h, float weight) {
        parent.addView(v, new LinearLayout.LayoutParams(w, h, weight));
    }

    TextView label(String text, int size, int color, boolean bold) {
        TextView v = new TextView(context);
        v.setText(text);
        v.setTextSize(size);
        v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setIncludeFontPadding(false);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setSingleLine();
        v.setEllipsize(TextUtils.TruncateAt.END);
        return v;
    }

    private GradientDrawable block(int base, int border) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(base);
        d.setStroke(dp(1), border);
        d.setCornerRadius(dp(5));
        return d;
    }

    private StateListDrawable focus(int base, int border) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, block(HILITE, TEAL));
        states.addState(new int[]{android.R.attr.state_focused}, block(base, TEAL));
        states.addState(new int[]{}, block(base, border));
        return states;
    }

    StateListDrawable quietFocus(int background) {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, new android.graphics.drawable.ColorDrawable(background));
        states.addState(new int[]{}, new android.graphics.drawable.ColorDrawable(background));
        return states;
    }

    ImageButton icon(int res, String name, View.OnClickListener action) {
        ImageButton b = new ImageButton(context);
        b.setImageResource(res);
        b.setContentDescription(name);
        b.setPadding(0, 0, 0, 0);
        b.setBackground(focus(0, 0));
        b.setFocusable(true);
        b.setOnClickListener(action);
        b.setOnLongClickListener(view -> {
            Toast.makeText(context, name, Toast.LENGTH_SHORT).show();
            return true;
        });
        return b;
    }

    EditText field(String prompt, boolean single) {
        EditText v = new EditText(context);
        v.setSingleLine(single);
        if (context.getResources().getConfiguration().keyboard == android.content.res.Configuration.KEYBOARD_QWERTY) {
            // API 18 has no public setShowSoftInputOnFocus. Keep IME composition available.
            v.setOnClickListener(view -> ((android.view.inputmethod.InputMethodManager)
                    context.getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(view.getWindowToken(), 0));
        }
        v.setHint(prompt);
        v.setTextSize(15);
        v.setHintTextColor(SUB);
        v.setTextColor(FG);
        v.setBackground(focus(BG, LINE));
        v.setPadding(dp(10), dp(6), dp(10), dp(6));
        v.setMinHeight(dp(36));
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setSaveEnabled(false);
        v.setFilters(new InputFilter[]{new InputFilter.LengthFilter(single ? 256 : 8000)});
        return v;
    }

    TextView primary(String text, View.OnClickListener listener) {
        TextView b = label(text, 15, INK, true);
        b.setGravity(Gravity.CENTER);
        b.setFocusable(true);
        b.setOnClickListener(listener);
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, block(TEAL, FG));
        states.addState(new int[]{android.R.attr.state_pressed}, block(SUB, SUB));
        states.addState(new int[]{}, block(TEAL, TEAL));
        b.setBackground(states);
        return b;
    }

    TextView projectFilter(View.OnClickListener action) {
        TextView v = label("", 13, ThreadRows.MUTED, true);
        v.setBackground(block(0xffffffff, 0xffebe9ef));
        v.setPadding(dp(9), 0, dp(6), 0);
        v.setCompoundDrawablePadding(dp(4));
        v.setCompoundDrawablesWithIntrinsicBounds(0, 0, R.drawable.chevron_down, 0);
        v.setOnClickListener(action);
        v.setFocusable(false);
        v.setOnLongClickListener(view -> {
            Toast.makeText(context, t("切换项目", "Filter by project"), Toast.LENGTH_SHORT).show();
            return true;
        });
        return v;
    }
    private static void line(SpannableStringBuilder b, String s, int color, boolean heading) {
        int start = b.length();
        b.append(s);
        b.setSpan(new ForegroundColorSpan(color), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (heading) {
            b.setSpan(new StyleSpan(Typeface.BOLD), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            b.setSpan(new RelativeSizeSpan(.83f), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    void clearTranscript() { messageCache.clear(); }

    CharSequence transcript(Inbox state) {
        messageCache.setScope(state.opened + ":" + I18n.isChinese());
        SpannableStringBuilder b = new SpannableStringBuilder();
        ArrayList<JSONObject> visible = new ArrayList<>(state.timeline());
        int remaining = TRANSCRIPT_CHARS;
        int i = visible.size();
        while (i > 0 && remaining > 0) remaining -= Math.min(MESSAGE_CHARS, str(visible.get(--i), "text").length());
        if (i > 0 || state.trimmed) line(b, t("仅显示最近的部分消息\n\n", "Showing recent messages only\n\n"), SUB, false);
        HashSet<String> activeIds = new HashSet<>();
        final float density = context.getResources().getDisplayMetrics().density;
        for (; i < visible.size(); ++i) {
            final JSONObject m = visible.get(i);
            final String id = str(m, "id"), role = str(m, "role");
            String text = str(m, "text");
            final boolean mine = "user".equals(role);
            final boolean streaming = m.optBoolean("streaming");
            if (text.isEmpty()) text = Inbox.hasAttachments(m) ? t("〔附件〕", "[Attachment]") : "…";
            if (text.length() > MESSAGE_CHARS) text = t("〔内容过长，显示末尾〕\n", "[Message truncated, showing end]\n")
                    + text.substring(text.length() - MESSAGE_CHARS);
            if (!id.isEmpty()) activeIds.add(id);
            if (b.length() > 0 && b.charAt(b.length() - 1) != '\n') b.append("\n\n");
            SpannableStringBuilder block = messageCache.getOrRender(id, role, text, streaming, (body, isStreaming) -> {
                SpannableStringBuilder part = new SpannableStringBuilder();
                String name = mine ? t("我", "You") : "assistant".equals(role) ? t("助手", "Assistant") : t("系统", "System");
                line(part, name + (isStreaming ? t("  ·  回复中", "  ·  Replying") : "") + "\n", mine ? SUB : TEAL, true);
                Markdown.append(part, body, density);
                return part;
            });
            b.append(block);
        }
        messageCache.retain(activeIds);
        String err = str(state.thread(state.opened), "lastError");
        if (!err.isEmpty()) line(b, "\n\n" + err.substring(0, Math.min(300, err.length())), ERROR, false);
        if (!state.readError.isEmpty())
            line(b, (b.length() == 0 ? "" : "\n\n") + state.readError, AMBER, true);
        if (b.length() == 0) line(b, state.ready ? t("暂无消息", "No messages yet") : t("正在读取会话…", "Loading thread..."), SUB, false);
        return b;
    }
}
