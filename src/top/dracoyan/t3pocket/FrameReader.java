package top.dracoyan.t3pocket;

import android.util.JsonReader;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import org.json.*;

/** Skip tool output and checkpoints before they become a tree of Java objects. */
final class FrameReader {
    private FrameReader() {}

    static Object parse(String raw) throws IOException, JSONException {
        // Small events and shell snapshots need the same nesting guard as projections.
        boolean compact = raw.length() >= 32768 && raw.contains("\"projection\"");
        return parseDocument(new StringReader(raw), compact);
    }

    static JSONObject parseBounded(Reader source, int maxChars) throws IOException, JSONException {
        return parseObject(new LimitedReader(source, maxChars), true);
    }

    static JSONObject parseObject(Reader source, boolean compact) throws IOException, JSONException {
        Object value = parseDocument(source, compact);
        if (!(value instanceof JSONObject)) throw new JSONException("expected object");
        return (JSONObject) value;
    }

    private static Object parseDocument(Reader source, boolean compact) throws IOException, JSONException {
        JsonReader in = new JsonReader(source);
        try {
            return read(in, "", 0, compact);
        } finally {
            in.close();
        }
    }

    private static final class LimitedReader extends Reader {
        private final Reader delegate;
        private int remaining;

        LimitedReader(Reader delegate, int limit) {
            this.delegate = delegate;
            this.remaining = limit;
        }

        @Override public int read(char[] buf, int off, int len) throws IOException {
            if (len <= 0) return 0;
            int n = delegate.read(buf, off, Math.min(len, remaining + 1));
            if (n > remaining) throw new IOException("Response too large");
            if (n > 0) remaining -= n;
            return n;
        }

        @Override public void close() throws IOException { delegate.close(); }
    }

    private static Object read(JsonReader in, String field, int depth, boolean compact) throws IOException, JSONException {
        if (depth > 80) throw new JSONException("frame nesting");
        switch (in.peek()) {
            case BEGIN_OBJECT:
                in.beginObject();
                JSONObject obj = new JSONObject();
                while (in.hasNext()) {
                    String key = in.nextName();
                    if (compact && "projection".equals(field) && !"thread".equals(key) && !"messages".equals(key))
                        in.skipValue();
                    else obj.put(key, read(in, key, depth + 1, compact));
                }
                in.endObject();
                return obj;
            case BEGIN_ARRAY:
                in.beginArray();
                JSONArray values = new JSONArray();
                while (in.hasNext()) values.put(read(in, field, depth + 1, compact));
                in.endArray();
                return values;
            case STRING: return in.nextString();
            case NUMBER: return new JSONTokener(in.nextString()).nextValue();
            case BOOLEAN: return in.nextBoolean();
            case NULL:
                in.nextNull();
                return JSONObject.NULL;
            default: throw new JSONException("unexpected token");
        }
    }
}
