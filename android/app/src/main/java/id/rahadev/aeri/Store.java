package id.rahadev.aeri;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Local library: liked songs, listening history, downloads, settings. */
public class Store {
    private static final String PREFS = "aeri";
    private static final int HISTORY_LIMIT = 200;

    private final SharedPreferences prefs;

    public Store(Context context) {
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------ liked

    public List<Track> liked() {
        return readList("liked");
    }

    public boolean isLiked(Track track) {
        if (track == null || !track.isSong()) return false;
        for (Track t : liked()) {
            if (track.videoId.equals(t.videoId)) return true;
        }
        return false;
    }

    /** Returns the new liked state. */
    public boolean toggleLiked(Track track) {
        List<Track> list = liked();
        boolean removed = false;
        for (int i = list.size() - 1; i >= 0; i--) {
            if (track.videoId != null && track.videoId.equals(list.get(i).videoId)) {
                list.remove(i);
                removed = true;
            }
        }
        if (!removed) list.add(0, track);
        writeList("liked", list);
        return !removed;
    }

    // ------------------------------------------------------------ history

    public List<Track> history() {
        return readList("history");
    }

    public void addHistory(Track track) {
        if (track == null || !track.isSong()) return;
        List<Track> list = history();
        for (int i = list.size() - 1; i >= 0; i--) {
            if (track.videoId.equals(list.get(i).videoId)) list.remove(i);
        }
        list.add(0, track);
        while (list.size() > HISTORY_LIMIT) list.remove(list.size() - 1);
        writeList("history", list);
    }

    public void clearHistory() {
        writeList("history", new ArrayList<Track>());
    }

    // ------------------------------------------------------------ downloads

    public List<Track> downloads() {
        return readList("downloads");
    }

    public Track downloadFor(String videoId) {
        for (Track t : downloads()) {
            if (videoId != null && videoId.equals(t.videoId)) return t;
        }
        return null;
    }

    public void addDownload(Track track) {
        List<Track> list = downloads();
        for (int i = list.size() - 1; i >= 0; i--) {
            if (track.videoId != null && track.videoId.equals(list.get(i).videoId)) {
                list.remove(i);
            }
        }
        list.add(0, track);
        writeList("downloads", list);
    }

    public void removeDownload(String videoId) {
        List<Track> list = downloads();
        for (int i = list.size() - 1; i >= 0; i--) {
            if (videoId != null && videoId.equals(list.get(i).videoId)) list.remove(i);
        }
        writeList("downloads", list);
    }

    // ------------------------------------------------------------ settings

    public int accentColor() {
        return prefs.getInt("accent", 0xFFFF4E45);
    }

    public void setAccentColor(int color) {
        prefs.edit().putInt("accent", color).apply();
    }

    public boolean autoplay() {
        return prefs.getBoolean("autoplay", true);
    }

    public void setAutoplay(boolean value) {
        prefs.edit().putBoolean("autoplay", value).apply();
    }

    public float speed() {
        return prefs.getFloat("speed", 1.0f);
    }

    public void setSpeed(float value) {
        prefs.edit().putFloat("speed", value).apply();
    }

    // ------------------------------------------------------------ generic settings

    public boolean getBool(String key, boolean fallback) {
        return prefs.getBoolean(key, fallback);
    }

    public void setBool(String key, boolean value) {
        prefs.edit().putBoolean(key, value).apply();
    }

    public int getInt(String key, int fallback) {
        return prefs.getInt(key, fallback);
    }

    public void setInt(String key, int value) {
        prefs.edit().putInt(key, value).apply();
    }

    public String getString(String key, String fallback) {
        return prefs.getString(key, fallback);
    }

    public void setString(String key, String value) {
        prefs.edit().putString(key, value).apply();
    }

    public float getFloat(String key, float fallback) {
        return prefs.getFloat(key, fallback);
    }

    public void setFloat(String key, float value) {
        prefs.edit().putFloat(key, value).apply();
    }

    // ------------------------------------------------------------ search history

    public List<String> searchHistory() {
        List<String> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString("searchHistory", "[]"));
            for (int i = 0; i < arr.length(); i++) out.add(arr.optString(i));
        } catch (Exception ignored) {
        }
        return out;
    }

    public void addSearchHistory(String query) {
        List<String> list = searchHistory();
        list.remove(query);
        list.add(0, query);
        while (list.size() > 20) list.remove(list.size() - 1);
        JSONArray arr = new JSONArray();
        for (String q : list) arr.put(q);
        prefs.edit().putString("searchHistory", arr.toString()).apply();
    }

    public void clearSearchHistory() {
        prefs.edit().remove("searchHistory").apply();
    }

    // ------------------------------------------------------------ local playlists

    public static class LocalPlaylist {
        public String id;
        public String name = "";
        public String coverUri;
        public boolean keepDownloaded;
        public List<Track> tracks = new ArrayList<>();

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("id", id);
                o.put("name", name);
                o.put("coverUri", coverUri == null ? "" : coverUri);
                o.put("keepDownloaded", keepDownloaded);
                JSONArray arr = new JSONArray();
                for (Track t : tracks) arr.put(t.toJson());
                o.put("tracks", arr);
            } catch (Exception ignored) {
            }
            return o;
        }

        public static LocalPlaylist fromJson(JSONObject o) {
            LocalPlaylist p = new LocalPlaylist();
            p.id = o.optString("id");
            p.name = o.optString("name");
            String cover = o.optString("coverUri", "");
            p.coverUri = cover.isEmpty() ? null : cover;
            p.keepDownloaded = o.optBoolean("keepDownloaded");
            JSONArray arr = o.optJSONArray("tracks");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject t = arr.optJSONObject(i);
                    if (t != null) p.tracks.add(Track.fromJson(t));
                }
            }
            return p;
        }
    }

    public List<LocalPlaylist> localPlaylists() {
        List<LocalPlaylist> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString("localPlaylists", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) out.add(LocalPlaylist.fromJson(o));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public void saveLocalPlaylists(List<LocalPlaylist> playlists) {
        JSONArray arr = new JSONArray();
        for (LocalPlaylist p : playlists) arr.put(p.toJson());
        prefs.edit().putString("localPlaylists", arr.toString()).apply();
    }

    public LocalPlaylist createLocalPlaylist(String name) {
        List<LocalPlaylist> list = localPlaylists();
        LocalPlaylist p = new LocalPlaylist();
        p.id = "local-" + System.currentTimeMillis();
        p.name = name;
        list.add(0, p);
        saveLocalPlaylists(list);
        return p;
    }

    public void updateLocalPlaylist(LocalPlaylist playlist) {
        List<LocalPlaylist> list = localPlaylists();
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(playlist.id)) {
                list.set(i, playlist);
                saveLocalPlaylists(list);
                return;
            }
        }
        list.add(0, playlist);
        saveLocalPlaylists(list);
    }

    public void deleteLocalPlaylist(String id) {
        List<LocalPlaylist> list = localPlaylists();
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).id.equals(id)) list.remove(i);
        }
        saveLocalPlaylists(list);
    }

    // ------------------------------------------------------------ local files

    public List<Track> localSongs() {
        return readList("localSongs");
    }

    public void addLocalSong(Track track) {
        List<Track> list = localSongs();
        for (Track t : list) {
            if (track.localUri != null && track.localUri.equals(t.localUri)) return;
        }
        list.add(0, track);
        writeList("localSongs", list);
    }

    public void removeLocalSong(String localUri) {
        List<Track> list = localSongs();
        for (int i = list.size() - 1; i >= 0; i--) {
            if (localUri != null && localUri.equals(list.get(i).localUri)) list.remove(i);
        }
        writeList("localSongs", list);
    }

    // ------------------------------------------------------------ session (encrypted)

    /** Google session cookie, encrypted with an Android Keystore key. */
    public void saveSession(String cookie, String accountName, String accountPhoto) {
        try {
            prefs.edit()
                    .putString("sessionCookie", SessionCrypto.encrypt(cookie))
                    .putString("accountName", accountName == null ? "" : accountName)
                    .putString("accountPhoto", accountPhoto == null ? "" : accountPhoto)
                    .apply();
        } catch (Exception ignored) {
        }
    }

    public String sessionCookie() {
        String stored = prefs.getString("sessionCookie", "");
        if (stored == null || stored.isEmpty()) return null;
        try {
            String cookie = SessionCrypto.decrypt(stored);
            return cookie == null || cookie.isEmpty() ? null : cookie;
        } catch (Exception e) {
            return null;
        }
    }

    public String accountName() {
        return prefs.getString("accountName", "");
    }

    public String accountPhoto() {
        return prefs.getString("accountPhoto", "");
    }

    public void clearSession() {
        prefs.edit().remove("sessionCookie").remove("accountName")
                .remove("accountPhoto").remove("oauthRefresh")
                .remove("oauthAccess").remove("oauthExpiresAt").apply();
    }

    /** OAuth refresh/access tokens, encrypted like the session cookie. */
    public void saveOAuth(String refreshToken, String accessToken, long expiresAtMs,
                          String accountName, String accountPhoto) {
        try {
            prefs.edit()
                    .putString("oauthRefresh", SessionCrypto.encrypt(refreshToken))
                    .putString("oauthAccess", SessionCrypto.encrypt(accessToken))
                    .putLong("oauthExpiresAt", expiresAtMs)
                    .putString("accountName", accountName == null ? "" : accountName)
                    .putString("accountPhoto", accountPhoto == null ? "" : accountPhoto)
                    .apply();
        } catch (Exception ignored) {
        }
    }

    public String oauthRefreshToken() {
        return decryptOrNull(prefs.getString("oauthRefresh", ""));
    }

    public String oauthAccessToken() {
        return decryptOrNull(prefs.getString("oauthAccess", ""));
    }

    public long oauthExpiresAtMs() {
        return prefs.getLong("oauthExpiresAt", 0);
    }

    private String decryptOrNull(String stored) {
        if (stored == null || stored.isEmpty()) return null;
        try {
            String value = SessionCrypto.decrypt(stored);
            return value == null || value.isEmpty() ? null : value;
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------ backup

    public String exportBackup() {
        JSONObject o = new JSONObject();
        try {
            o.put("app", "aeri-android");
            o.put("liked", new JSONArray(prefs.getString("liked", "[]")));
            o.put("history", new JSONArray(prefs.getString("history", "[]")));
            o.put("downloads", new JSONArray(prefs.getString("downloads", "[]")));
            o.put("localPlaylists", new JSONArray(prefs.getString("localPlaylists", "[]")));
            o.put("localSongs", new JSONArray(prefs.getString("localSongs", "[]")));
            o.put("accent", accentColor());
        } catch (Exception ignored) {
        }
        return o.toString();
    }

    public boolean importBackup(String json) {
        try {
            JSONObject o = new JSONObject(json);
            SharedPreferences.Editor editor = prefs.edit();
            String[] keys = {"liked", "history", "downloads", "localPlaylists", "localSongs"};
            for (String key : keys) {
                JSONArray arr = o.optJSONArray(key);
                if (arr != null) editor.putString(key, arr.toString());
            }
            if (o.has("accent")) editor.putInt("accent", o.optInt("accent"));
            editor.apply();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ------------------------------------------------------------ plumbing

    private List<Track> readList(String key) {
        List<Track> out = new ArrayList<>();
        String raw = prefs.getString(key, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) out.add(Track.fromJson(o));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private void writeList(String key, List<Track> list) {
        JSONArray arr = new JSONArray();
        for (Track t : list) arr.put(t.toJson());
        prefs.edit().putString(key, arr.toString()).apply();
    }
}
