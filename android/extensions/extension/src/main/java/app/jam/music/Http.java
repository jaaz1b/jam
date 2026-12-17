package app.jam.music;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Map;

/** Small requests to the few services Jam talks to. Called off the main thread; never throws. */
final class Http {
    static final String AGENT = "Jam/1.0 (Android; https://github.com/jaaz1b/jam)";
    private static final int LONGEST = 4 << 20;

    /** {@code status} 0: the request could not be made. */
    static final class Answer {
        final int status;
        final String text;

        Answer(int status, String text) {
            this.status = status;
            this.text = text;
        }

        /** The JSON object it holds; empty when it holds none. */
        JSONObject json() {
            try {
                return new JSONObject(text);
            } catch (JSONException e) {
                return new JSONObject();
            }
        }

        JSONArray list() {
            try {
                return new JSONArray(text);
            } catch (JSONException e) {
                return new JSONArray();
            }
        }
    }

    private Http() {}

    static Answer get(String url) {
        return send(url, null, null, null);
    }

    static Answer form(String url, Map<String, String> values) {
        StringBuilder body = new StringBuilder();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            if (body.length() > 0) body.append('&');
            body.append(encode(entry.getKey())).append('=').append(encode(entry.getValue()));
        }
        return send(url, body.toString(), "application/x-www-form-urlencoded", null);
    }

    static Answer json(String url, JSONObject body, String bearer) {
        return send(url, body.toString(), "application/json", bearer);
    }

    static String encode(String text) {
        try {
            return URLEncoder.encode(text, "UTF-8");
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static Answer send(String url, String body, String type, String bearer) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(15_000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("User-Agent", AGENT);
            connection.setRequestProperty("Accept", "application/json");
            if (bearer != null) connection.setRequestProperty("Authorization", "Bearer " + bearer);
            if (body != null) {
                byte[] bytes = body.getBytes("UTF-8");
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(bytes.length);
                connection.setRequestProperty("Content-Type", type);
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(bytes);
                }
            }
            int status = connection.getResponseCode();
            try (InputStream in = status >= 400 ? connection.getErrorStream() : connection.getInputStream()) {
                return new Answer(status, in == null ? "" : new String(all(in, LONGEST), "UTF-8"));
            }
        } catch (IOException | RuntimeException e) {
            return new Answer(0, String.valueOf(e));
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    static byte[] all(InputStream in, int longest) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] chunk = new byte[16 * 1024];
        for (int read; (read = in.read(chunk)) > 0; ) {
            out.write(chunk, 0, read);
            if (out.size() > longest) throw new IOException("answer too long");
        }
        return out.toByteArray();
    }
}
