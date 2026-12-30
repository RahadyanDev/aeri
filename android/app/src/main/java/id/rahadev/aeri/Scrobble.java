package id.rahadev.aeri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.TreeMap;

/** Last.fm and ListenBrainz scrobbling, like the desktop app. */
public class Scrobble {
    private final Store store;

    public Scrobble(Store store) {
        this.store = store;
    }

    public boolean lastFmReady() {
        return !store.getString("lastfmApiKey", "").isEmpty()
                && !store.getString("lastfmSecret", "").isEmpty()
                && !store.getString("lastfmSession", "").isEmpty();
    }

    public boolean listenBrainzReady() {
        return !store.getString("listenBrainzToken", "").isEmpty();
    }

    /** Exchange a Last.fm auth token for a session key. Returns username. */
    public String lastFmGetSession(String token) throws Exception {
        Map<String, String> params = new TreeMap<>();
        params.put("method", "auth.getSession");
        params.put("api_key", store.getString("lastfmApiKey", ""));
        params.put("token", token.trim());
        JSONObject resp = lastFmCall(params, true);
        JSONObject session = resp.optJSONObject("session");
        if (session == null) throw new Exception("Last.fm did not return a session");
        store.setString("lastfmSession", session.optString("key", ""));
        store.setString("lastfmUser", session.optString("name", ""));
        return session.optString("name", "");
    }

    public void nowPlaying(Track track) {
        if (track == null || !track.isSong()) return;
        try {
            if (lastFmReady()) {
                Map<String, String> params = new TreeMap<>();
                params.put("method", "track.updateNowPlaying");
                params.put("artist", track.artist);
                params.put("track", track.title);
                if (track.album != null && !track.album.isEmpty()) {
                    params.put("album", track.album);
                }
                if (track.durationMs > 0) {
                    params.put("duration", String.valueOf(track.durationMs / 1000));
                }
                params.put("api_key", store.getString("lastfmApiKey", ""));
                params.put("sk", store.getString("lastfmSession", ""));
                lastFmCall(params, true);
            }
        } catch (Exception ignored) {
        }
        try {
            if (listenBrainzReady()) listenBrainzSubmit(track, "playing_now");
        } catch (Exception ignored) {
        }
    }

    public void scrobble(Track track, long startedAtSeconds) {
        if (track == null || !track.isSong()) return;
        try {
            if (lastFmReady()) {
                Map<String, String> params = new TreeMap<>();
                params.put("method", "track.scrobble");
                params.put("artist", track.artist);
                params.put("track", track.title);
                if (track.album != null && !track.album.isEmpty()) {
                    params.put("album", track.album);
                }
                params.put("timestamp", String.valueOf(startedAtSeconds));
                params.put("api_key", store.getString("lastfmApiKey", ""));
                params.put("sk", store.getString("lastfmSession", ""));
                lastFmCall(params, true);
            }
        } catch (Exception ignored) {
        }
        try {
            if (listenBrainzReady()) listenBrainzSubmit(track, "single");
        } catch (Exception ignored) {
        }
    }

    private JSONObject lastFmCall(Map<String, String> params, boolean signed) throws Exception {
        StringBuilder signature = new StringBuilder();
        for (Map.Entry<String, String> e : params.entrySet()) {
            signature.append(e.getKey()).append(e.getValue());
        }
        signature.append(store.getString("lastfmSecret", ""));
        MessageDigest md5 = MessageDigest.getInstance("MD5");
        byte[] hash = md5.digest(signature.toString().getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : hash) hex.append(String.format("%02x", b));

        StringBuilder body = new StringBuilder();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (body.length() > 0) body.append("&");
            body.append(URLEncoder.encode(e.getKey(), "UTF-8")).append("=")
                    .append(URLEncoder.encode(e.getValue(), "UTF-8"));
        }
        if (signed) body.append("&api_sig=").append(hex);
        body.append("&format=json");

        HttpURLConnection conn = (HttpURLConnection) new URL(
                "https://ws.audioscrobbler.com/2.0/").openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(10000);
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        conn.setRequestProperty("User-Agent", "Aeri Android (RahadyanDev/aeri)");
        conn.setDoOutput(true);
        OutputStream out = conn.getOutputStream();
        out.write(body.toString().getBytes(StandardCharsets.UTF_8));
        out.close();
        return readJson(conn);
    }

    private void listenBrainzSubmit(Track track, String listenType) throws Exception {
        JSONObject metadata = new JSONObject();
        metadata.put("artist_name", track.artist);
        metadata.put("track_name", track.title);
        if (track.album != null && !track.album.isEmpty()) {
            metadata.put("release_name", track.album);
        }
        JSONObject additional = new JSONObject();
        additional.put("media_player", "Aeri Android");
        if (track.durationMs > 0) additional.put("duration_ms", track.durationMs);
        metadata.put("additional_info", additional);
        JSONObject payloadItem = new JSONObject();
        payloadItem.put("track_metadata", metadata);
        if ("single".equals(listenType)) {
            payloadItem.put("listened_at", System.currentTimeMillis() / 1000);
        }
        JSONObject body = new JSONObject();
        body.put("listen_type", listenType);
        body.put("payload", new JSONArray().put(payloadItem));

        HttpURLConnection conn = (HttpURLConnection) new URL(
                "https://api.listenbrainz.org/1/submit-listens").openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(10000);
        conn.setRequestProperty("Content-Type", "application/json");
        conn.setRequestProperty("Authorization",
                "Token " + store.getString("listenBrainzToken", ""));
        conn.setDoOutput(true);
        OutputStream out = conn.getOutputStream();
        out.write(body.toString().getBytes(StandardCharsets.UTF_8));
        out.close();
        readJson(conn);
    }

    private JSONObject readJson(HttpURLConnection conn) throws Exception {
        StringBuilder sb = new StringBuilder();
        BufferedReader reader = new BufferedReader(new InputStreamReader(
                conn.getResponseCode() >= 400 ? conn.getErrorStream() : conn.getInputStream(),
                StandardCharsets.UTF_8));
        String line;
        while ((line = reader.readLine()) != null) sb.append(line);
        reader.close();
        if (sb.length() == 0) return new JSONObject();
        JSONObject resp = new JSONObject(sb.toString());
        if (resp.has("error")) {
            throw new Exception(resp.optString("message", "Scrobble failed"));
        }
        return resp;
    }
}
