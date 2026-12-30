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
