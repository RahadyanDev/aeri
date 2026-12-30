package id.rahadev.aeri;

import org.json.JSONObject;

/** One playable song, or one browsable item (album / playlist / artist). */
public class Track {
    public String videoId;      // playable song id, null for browse items
    public String browseId;     // album / playlist / artist page id
    public String browseParams;
    public String title = "";
    public String artist = "";
    public String album = "";
    public String subtitle = "";
    public String durationText = "";
    public long durationMs = 0;
    public String thumbUrl = "";
    public String localUri;     // downloaded file, when present
    public boolean explicit = false;
    public String setVideoId;   // playlist item id, for removing/moving in a playlist
    public String channelId;    // artist channel, when known

    public boolean isSong() {
        return videoId != null && !videoId.isEmpty();
    }

    public String displaySubtitle() {
        if (subtitle != null && !subtitle.isEmpty()) return subtitle;
        StringBuilder sb = new StringBuilder();
        if (explicit) sb.append("🅴 ");
        if (artist != null && !artist.isEmpty()) sb.append(artist);
        if (album != null && !album.isEmpty()) {
            if (sb.length() > 0) sb.append(" • ");
            sb.append(album);
        }
        if (durationText != null && !durationText.isEmpty()) {
            if (sb.length() > 0) sb.append(" • ");
            sb.append(durationText);
        }
        return sb.toString();
    }

    /** Bigger cover art for the player; rows use the small one. */
    public String bigThumbUrl() {
        return Ytm.upgradeThumb(thumbUrl, 544);
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("videoId", videoId == null ? "" : videoId);
            o.put("browseId", browseId == null ? "" : browseId);
            o.put("browseParams", browseParams == null ? "" : browseParams);
            o.put("title", title);
            o.put("artist", artist);
            o.put("album", album);
            o.put("subtitle", subtitle);
            o.put("durationText", durationText);
            o.put("durationMs", durationMs);
            o.put("thumbUrl", thumbUrl);
            o.put("localUri", localUri == null ? "" : localUri);
            o.put("explicit", explicit);
            o.put("setVideoId", setVideoId == null ? "" : setVideoId);
            o.put("channelId", channelId == null ? "" : channelId);
        } catch (Exception ignored) {
        }
        return o;
    }

    public static Track fromJson(JSONObject o) {
        Track t = new Track();
        t.videoId = emptyToNull(o.optString("videoId"));
        t.browseId = emptyToNull(o.optString("browseId"));
        t.browseParams = emptyToNull(o.optString("browseParams"));
        t.title = o.optString("title");
        t.artist = o.optString("artist");
        t.album = o.optString("album");
        t.subtitle = o.optString("subtitle");
        t.durationText = o.optString("durationText");
        t.durationMs = o.optLong("durationMs");
        t.thumbUrl = o.optString("thumbUrl");
        t.localUri = emptyToNull(o.optString("localUri"));
        t.explicit = o.optBoolean("explicit");
        t.setVideoId = emptyToNull(o.optString("setVideoId"));
        t.channelId = emptyToNull(o.optString("channelId"));
        return t;
    }

    private static String emptyToNull(String s) {
        return (s == null || s.isEmpty()) ? null : s;
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof Track)) return false;
        Track t = (Track) other;
        if (videoId != null && t.videoId != null) return videoId.equals(t.videoId);
        if (browseId != null && t.browseId != null) return browseId.equals(t.browseId);
        return false;
    }

    @Override
    public int hashCode() {
        String id = videoId != null ? videoId : (browseId != null ? browseId : title);
        return id.hashCode();
    }
}
