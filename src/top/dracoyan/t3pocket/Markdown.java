package top.dracoyan.t3pocket;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Lightweight, zero-dependency Markdown renderer for Android 4.3 TextView. */
final class Markdown {
    static final int PLAIN = 0, BOLD = 1, ITALIC = 2, CODE = 4, STRIKE = 8,
            LINK = 16, MUTED = 32, ACCENT = 64, IMAGE = 128;

    private static final int FG = 0xfff0f4f3, SUB = 0xffb3c1c4, TEAL = 0xff68e2bc, AMBER = 0xffffc275,
            CODE_BG = 0xff1c2528, CODE_FG = 0xffbcebe0,
            INLINE_CODE_BG = 0xff222d30, INLINE_CODE_FG = 0xff9be7d0, RULE = 0xff3b474a;

    private static final Pattern HEADING = Pattern.compile("^ {0,3}(#{1,6})\\s+(.*)$");
    private static final Pattern HR = Pattern.compile("^ {0,3}([-*_])(?:\\s*\\1){2,}\\s*$");
    private static final Pattern UL = Pattern.compile("^( {0,6})[-*+]\\s+(.*)$");
    private static final Pattern OL = Pattern.compile("^( {0,6})(\\d{1,3})\\.\\s+(.*)$");
    private static final Pattern QUOTE = Pattern.compile("^ {0,3}>\\s?(.*)$");
    private static final Pattern TABLE_SEP = Pattern.compile("^\\s*\\|?\\s*:?-{3,}:?\\s*(\\|\\s*:?-{3,}:?\\s*)*\\|?\\s*$");

    interface Sink {
        void text(String s, int style);
        void heading(int level, String content);
        void codeBlock(String lang, String code);
        void quote(String content);
        void listItem(int indent, String marker, int markerStyle, String content);
        void tableRow(String[] cells, boolean header);
        void rule();
        void newline();
    }

    /** Per-message render cache so streaming only re-parses the actively changing message. */
    static final class Cache<T> {
        interface Renderer<T> {
            T render(String text, boolean streaming);
        }

        private static final class Entry<T> {
            final String role, text;
            final boolean streaming;
            final T rendered;
            Entry(String role, String text, boolean streaming, T rendered) {
                this.role = role;
                this.text = text;
                this.streaming = streaming;
                this.rendered = rendered;
            }
        }

        private String scope = "";
        private final Map<String, Entry<T>> entries = new HashMap<>();

        void setScope(String nextScope) {
            if (!scope.equals(nextScope)) {
                scope = nextScope;
                entries.clear();
            }
        }

        T getOrRender(String id, String role, String text, boolean streaming, Renderer<T> renderer) {
            Entry<T> cached = entries.get(id);
            if (cached != null && cached.streaming == streaming
                    && cached.role.equals(role) && cached.text.equals(text)) {
                return cached.rendered;
            }
            T rendered = renderer.render(text, streaming);
            if (id != null && !id.isEmpty()) entries.put(id, new Entry<>(role, text, streaming, rendered));
            return rendered;
        }

        void retain(Set<String> keep) {
            entries.keySet().retainAll(keep);
        }

        void clear() {
            scope = "";
            entries.clear();
        }
    }

    private Markdown() {}

    static int dpToPx(int dp, float density) {
        float scale = density > 0f ? density : 1f;
        return Math.max(1, Math.round(dp * scale));
    }

    static void append(SpannableStringBuilder target, String source, float density) {
        if (source == null || source.isEmpty()) return;
        parse(source, new AndroidSink(target, density));
    }

    static void parse(String source, Sink out) {
        String normalized = source.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = normalized.split("\n", -1);
        int i = 0;
        boolean needBreak = false;
        while (i < lines.length) {
            String line = lines[i];
            if (line.trim().isEmpty()) {
                i++;
                while (i < lines.length && lines[i].trim().isEmpty()) i++;
                if (needBreak && i < lines.length) {
                    out.newline();
                    out.newline();
                    needBreak = false;
                }
                continue;
            }
            if (needBreak) out.newline();

            // Fenced code block (``` or ~~~)
            String trimmed = line.trim();
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                char fenceChar = trimmed.charAt(0);
                int fenceLen = 0;
                while (fenceLen < trimmed.length() && trimmed.charAt(fenceLen) == fenceChar) fenceLen++;
                if (fenceLen >= 3) {
                    String lang = trimmed.substring(fenceLen).trim();
                    StringBuilder code = new StringBuilder();
                    i++;
                    while (i < lines.length) {
                        String cur = lines[i].trim();
                        if (isClosingFence(cur, fenceChar, fenceLen)) {
                            i++;
                            break;
                        }
                        if (code.length() > 0) code.append('\n');
                        code.append(lines[i]);
                        i++;
                    }
                    out.codeBlock(lang, code.toString());
                    needBreak = true;
                    continue;
                }
            }

            // Horizontal rule
            if (HR.matcher(line).matches()) {
                out.rule();
                i++;
                needBreak = true;
                continue;
            }

            // ATX Heading
            Matcher hm = HEADING.matcher(line);
            if (hm.matches()) {
                int level = hm.group(1).length();
                String content = hm.group(2).replaceAll("\\s+#+\\s*$", "").trim();
                out.heading(level, content);
                i++;
                needBreak = true;
                continue;
            }

            // Markdown table (header + separator + body rows)
            if (line.indexOf('|') >= 0 && i + 1 < lines.length && TABLE_SEP.matcher(lines[i + 1]).matches()) {
                out.tableRow(splitTableRow(line), true);
                i += 2;
                while (i < lines.length && !lines[i].trim().isEmpty() && lines[i].indexOf('|') >= 0) {
                    out.newline();
                    out.tableRow(splitTableRow(lines[i]), false);
                    i++;
                }
                needBreak = true;
                continue;
            }

            // Blockquote
            Matcher qm = QUOTE.matcher(line);
            if (qm.matches()) {
                StringBuilder q = new StringBuilder(qm.group(1));
                i++;
                while (i < lines.length) {
                    Matcher next = QUOTE.matcher(lines[i]);
                    if (!next.matches()) break;
                    q.append('\n').append(next.group(1));
                    i++;
                }
                out.quote(q.toString());
                needBreak = true;
                continue;
            }

            // Unordered list (including task checkboxes)
            Matcher um = UL.matcher(line);
            if (um.matches()) {
                int indent = um.group(1).length() / 2;
                String item = um.group(2);
                String marker = indent > 0 ? "◦ " : "• ";
                int markerStyle = ACCENT | BOLD;
                if (item.startsWith("[x] ") || item.startsWith("[X] ")) {
                    marker = "☑ ";
                    item = item.substring(4);
                } else if (item.startsWith("[ ] ")) {
                    marker = "☐ ";
                    markerStyle = MUTED;
                    item = item.substring(4);
                }
                out.listItem(indent, marker, markerStyle, item);
                i++;
                needBreak = true;
                continue;
            }

            // Ordered list
            Matcher om = OL.matcher(line);
            if (om.matches()) {
                int indent = om.group(1).length() / 2;
                out.listItem(indent, om.group(2) + ". ", ACCENT | BOLD, om.group(3));
                i++;
                needBreak = true;
                continue;
            }

            // Regular paragraph line
            parseInline(line, PLAIN, out);
            i++;
            needBreak = true;
        }
    }

    private static boolean isClosingFence(String trimmed, char fenceChar, int minLen) {
        if (trimmed.length() < minLen) return false;
        for (int i = 0; i < trimmed.length(); i++) {
            if (trimmed.charAt(i) != fenceChar) return false;
        }
        return true;
    }

    private static String[] splitTableRow(String line) {
        String s = line.trim();
        if (s.startsWith("|")) s = s.substring(1);
        if (s.endsWith("|")) s = s.substring(0, s.length() - 1);
        List<String> cells = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length() && s.charAt(i + 1) == '|') {
                cur.append('|');
                i++;
            } else if (c == '|') {
                cells.add(cur.toString().trim());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        cells.add(cur.toString().trim());
        return cells.toArray(new String[0]);
    }

    static void parseInline(String s, int baseStyle, Sink out) {
        int n = s.length();
        int i = 0;
        StringBuilder plain = new StringBuilder();
        while (i < n) {
            char c = s.charAt(i);

            // Escaped punctuation
            if (c == '\\' && i + 1 < n && isEscapable(s.charAt(i + 1))) {
                plain.append(s.charAt(i + 1));
                i += 2;
                continue;
            }

            // Inline code (`...` or ``...``)
            if (c == '`') {
                int ticks = 1;
                while (i + ticks < n && s.charAt(i + ticks) == '`') ticks++;
                String delim = s.substring(i, i + ticks);
                int end = s.indexOf(delim, i + ticks);
                if (end > i + ticks) {
                    flush(plain, baseStyle, out);
                    String code = s.substring(i + ticks, end);
                    if (ticks > 1 && code.length() >= 2 && code.startsWith(" ") && code.endsWith(" "))
                        code = code.substring(1, code.length() - 1);
                    out.text(code, CODE);
                    i = end + ticks;
                    continue;
                }
            }

            // Image ![alt](url)
            if (c == '!' && i + 1 < n && s.charAt(i + 1) == '[') {
                int closeBracket = findClosingBracket(s, i + 1);
                if (closeBracket > 0 && closeBracket + 1 < n && s.charAt(closeBracket + 1) == '(') {
                    int closeParen = findClosingParen(s, closeBracket + 1);
                    if (closeParen > closeBracket + 1) {
                        flush(plain, baseStyle, out);
                        String alt = s.substring(i + 2, closeBracket).trim();
                        String label = alt.isEmpty()
                                ? I18n.t("〔图片〕", "[Image]")
                                : I18n.t("〔图片: " + alt + "〕", "[Image: " + alt + "]");
                        out.text(label, IMAGE);
                        i = closeParen + 1;
                        continue;
                    }
                }
            }

            // Link [label](url)
            if (c == '[') {
                int closeBracket = findClosingBracket(s, i);
                if (closeBracket > i + 1 && closeBracket + 1 < n && s.charAt(closeBracket + 1) == '(') {
                    int closeParen = findClosingParen(s, closeBracket + 1);
                    if (closeParen > closeBracket + 1) {
                        flush(plain, baseStyle, out);
                        String label = s.substring(i + 1, closeBracket);
                        parseInline(label, baseStyle | LINK, out);
                        i = closeParen + 1;
                        continue;
                    }
                }
            }

            // Strikethrough ~~...~~
            if (c == '~' && i + 1 < n && s.charAt(i + 1) == '~') {
                int end = s.indexOf("~~", i + 2);
                if (end > i + 2) {
                    flush(plain, baseStyle, out);
                    parseInline(s.substring(i + 2, end), baseStyle | STRIKE, out);
                    i = end + 2;
                    continue;
                }
            }

            // Bold+Italic ***...***
            if (c == '*' && i + 2 < n && s.charAt(i + 1) == '*' && s.charAt(i + 2) == '*') {
                int end = s.indexOf("***", i + 3);
                if (end > i + 3) {
                    flush(plain, baseStyle, out);
                    parseInline(s.substring(i + 3, end), baseStyle | BOLD | ITALIC, out);
                    i = end + 3;
                    continue;
                }
            }

            // Bold **...** or __...__ (word-boundary safe for __)
            if ((c == '*' || c == '_') && i + 1 < n && s.charAt(i + 1) == c) {
                if (c == '*' || !isWordChar(s, i - 1)) {
                    String delim = c == '*' ? "**" : "__";
                    int end = findEmphasisEnd(s, i + 2, delim, c == '_');
                    if (end > i + 2) {
                        flush(plain, baseStyle, out);
                        parseInline(s.substring(i + 2, end), baseStyle | BOLD, out);
                        i = end + 2;
                        continue;
                    }
                }
            }

            // Italic *...* or _..._ (word-boundary safe for _ to protect snake_case)
            if ((c == '*' || c == '_') && (c == '*' || !isWordChar(s, i - 1))) {
                if (i + 1 < n && !Character.isWhitespace(s.charAt(i + 1))) {
                    String delim = String.valueOf(c);
                    int end = findEmphasisEnd(s, i + 1, delim, c == '_');
                    if (end > i + 1 && !Character.isWhitespace(s.charAt(end - 1))) {
                        flush(plain, baseStyle, out);
                        parseInline(s.substring(i + 1, end), baseStyle | ITALIC, out);
                        i = end + 1;
                        continue;
                    }
                }
            }

            plain.append(c);
            i++;
        }
        flush(plain, baseStyle, out);
    }

    private static void flush(StringBuilder buf, int style, Sink out) {
        if (buf.length() == 0) return;
        out.text(buf.toString(), style);
        buf.setLength(0);
    }

    private static boolean isEscapable(char c) {
        return "\\`*_{}[]()#+-.!~|".indexOf(c) >= 0;
    }

    private static boolean isWordChar(String s, int index) {
        if (index < 0 || index >= s.length()) return false;
        char c = s.charAt(index);
        return Character.isLetterOrDigit(c);
    }

    private static int findEmphasisEnd(String s, int from, String delim, boolean wordBoundary) {
        int pos = from;
        while (pos < s.length()) {
            int idx = s.indexOf(delim, pos);
            if (idx < 0) return -1;
            if (idx > from && s.charAt(idx - 1) == '\\') {
                pos = idx + 1;
                continue;
            }
            if (wordBoundary && isWordChar(s, idx + delim.length())) {
                pos = idx + 1;
                continue;
            }
            return idx;
        }
        return -1;
    }

    private static int findClosingBracket(String s, int open) {
        int depth = 0;
        for (int i = open; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') { i++; continue; }
            if (c == '[') depth++;
            else if (c == ']' && --depth == 0) return i;
        }
        return -1;
    }

    private static int findClosingParen(String s, int open) {
        int depth = 0;
        for (int i = open; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') { i++; continue; }
            if (c == '(') depth++;
            else if (c == ')' && --depth == 0) return i;
        }
        return -1;
    }

    private static final class QuoteBarSpan implements LeadingMarginSpan {
        private final int color, stripe, gap;

        QuoteBarSpan(int color, int stripe, int gap) {
            this.color = color;
            this.stripe = stripe;
            this.gap = gap;
        }

        @Override public int getLeadingMargin(boolean first) { return stripe + gap; }

        @Override public void drawLeadingMargin(Canvas c, Paint p, int x, int dir, int top, int baseline,
                int bottom, CharSequence text, int start, int end, boolean first, Layout layout) {
            Paint.Style oldStyle = p.getStyle();
            int oldColor = p.getColor();
            p.setStyle(Paint.Style.FILL);
            p.setColor(color);
            c.drawRect(x, top, x + dir * stripe, bottom, p);
            p.setStyle(oldStyle);
            p.setColor(oldColor);
        }
    }

    private static final class AndroidSink implements Sink {
        private final SpannableStringBuilder b;
        private final float density;

        AndroidSink(SpannableStringBuilder b, float density) {
            this.b = b;
            this.density = density > 0f ? density : 1f;
        }

        private int dp(int value) { return dpToPx(value, density); }

        @Override public void text(String s, int style) {
            if (s.isEmpty()) return;
            int start = b.length();
            b.append(s);
            int end = b.length();
            if ((style & CODE) != 0) {
                b.setSpan(new TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                b.setSpan(new RelativeSizeSpan(0.92f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                b.setSpan(new BackgroundColorSpan(INLINE_CODE_BG), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                b.setSpan(new ForegroundColorSpan(INLINE_CODE_FG), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                return;
            }
            int color = (style & IMAGE) != 0 ? AMBER
                    : (style & (LINK | ACCENT)) != 0 ? TEAL
                    : (style & MUTED) != 0 ? SUB : FG;
            b.setSpan(new ForegroundColorSpan(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            boolean bold = (style & BOLD) != 0, italic = (style & ITALIC) != 0;
            if (bold && italic) b.setSpan(new StyleSpan(Typeface.BOLD_ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            else if (bold) b.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            else if (italic) b.setSpan(new StyleSpan(Typeface.ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if ((style & STRIKE) != 0) b.setSpan(new StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if ((style & LINK) != 0) b.setSpan(new UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        @Override public void heading(int level, String content) {
            int start = b.length();
            parseInline(content, BOLD | (level >= 3 ? ACCENT : PLAIN), this);
            int end = b.length();
            float scale = level == 1 ? 1.22f : level == 2 ? 1.13f : 1.06f;
            b.setSpan(new RelativeSizeSpan(scale), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        @Override public void codeBlock(String lang, String code) {
            if (!lang.isEmpty()) {
                int ls = b.length();
                b.append(lang.toUpperCase(java.util.Locale.US)).append('\n');
                b.setSpan(new ForegroundColorSpan(SUB), ls, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                b.setSpan(new RelativeSizeSpan(0.75f), ls, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                b.setSpan(new StyleSpan(Typeface.BOLD), ls, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            int start = b.length();
            b.append(code.isEmpty() ? " " : code);
            int end = b.length();
            b.setSpan(new TypefaceSpan("monospace"), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            b.setSpan(new RelativeSizeSpan(0.86f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            b.setSpan(new ForegroundColorSpan(CODE_FG), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            b.setSpan(new BackgroundColorSpan(CODE_BG), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            int pad = dp(10);
            b.setSpan(new LeadingMarginSpan.Standard(pad, pad), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        @Override public void quote(String content) {
            int start = b.length();
            String[] lines = content.split("\n", -1);
            for (int i = 0; i < lines.length; i++) {
                if (i > 0) b.append('\n');
                parseInline(lines[i], MUTED, this);
            }
            int end = b.length();
            b.setSpan(new QuoteBarSpan(TEAL, dp(3), dp(8)), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        @Override public void listItem(int indent, String marker, int markerStyle, String content) {
            int start = b.length();
            text(marker, markerStyle);
            parseInline(content, PLAIN, this);
            int end = b.length();
            int base = dp(6), step = dp(14);
            int first = base + indent * step;
            b.setSpan(new LeadingMarginSpan.Standard(first, first + step), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        @Override public void tableRow(String[] cells, boolean header) {
            int start = b.length();
            for (int i = 0; i < cells.length; i++) {
                if (i > 0) text(" │ ", MUTED);
                parseInline(cells[i], header ? (BOLD | ACCENT) : PLAIN, this);
            }
            if (header) {
                b.append('\n');
                rule();
            }
            b.setSpan(new RelativeSizeSpan(0.92f), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        @Override public void rule() {
            int start = b.length();
            b.append("──────────────");
            b.setSpan(new ForegroundColorSpan(RULE), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            b.setSpan(new RelativeSizeSpan(0.85f), start, b.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }

        @Override public void newline() { b.append('\n'); }
    }
}
