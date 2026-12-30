package id.rahadev.aeri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * YouTube Music InnerTube client, mirroring the desktop app's approach
 * (see ../../src/ytm.rs and ../../src/innertube.rs):
 *
 * - Search / home / explore / browse / radio go through the WEB_REMIX
 *   client, signed out.
 * - Audio streams come from the visionOS player client, which returns
 *   plain stream URLs that need neither signature deobfuscation nor a
 *   PO token. iOS Producer is the fallback for songs visionOS refuses.
 * - Timed lyrics come from the ANDROID_MUSIC browse endpoint, with
 *   LRCLIB as a fallback.
 *
 * All methods block; call them off the main thread.
 */
public class Ytm {
    private static final String WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/140.0.0.0 Safari/537.36";
    private static final String WEB_VERSION = "1.20260707.12.00";
    public static final String VISIONOS_UA =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 "
                    + "(KHTML, like Gecko) Version/26.0 Safari/605.1.15";
    private static final String IOS_PRODUCER_UA =
            "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)";

    // Search filter params, same as the desktop app's Filter enum.
    public static final String FILTER_SONGS = "EgWKAQIIAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D";
    public static final String FILTER_VIDEOS = "EgWKAQIQAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D";
    public static final String FILTER_ALBUMS = "EgWKAQIYAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D";
    public static final String FILTER_ARTISTS = "EgWKAQIgAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D";
    public static final String FILTER_PLAYLISTS = "EgeKAQQoADgBahIQAxAEEAkQDhAKEAUQERAQEBU%3D";

    private static volatile String visitorData = "";
    private static volatile String language = "en";
    private static volatile String country = "ID";

    public static void setLocale(String hl, String gl) {
        if (hl != null && !hl.isEmpty()) language = hl;
        if (gl != null && !gl.isEmpty()) country = gl.toUpperCase(Locale.US);
    }

    public static class Shelf {
        public String title = "";
        public List<Track> items = new ArrayList<>();
    }

    public static class Page {
        public String title = "";
        public String subtitle = "";
        public String thumbUrl = "";
        public List<Shelf> shelves = new ArrayList<>();
        /** Every playable song on the page, in order, for Play all. */
        public List<Track> tracks = new ArrayList<>();
    }

    public static class LyricLine {
        public long startMs;
        public long endMs;
        public String text = "";
    }

    public static class Stream {
        public String url;
        public String mimeType = "";
        public int itag;
        public long durationMs;
        public boolean opus;
    }

    // ------------------------------------------------------------------ API

    public static List<Track> search(String query, String filterParams) throws Exception {
        JSONObject body = webContext();
        body.put("query", query);
        if (filterParams != null) body.put("params", filterParams);
        return parseSearch(webCall("search", body));
    }

    static List<Track> parseSearch(JSONObject resp) {
        List<Track> out = new ArrayList<>();
        List<JSONObject> rows = new ArrayList<>();
        collect(resp, "musicResponsiveListItemRenderer", rows);
        for (JSONObject row : rows) {
            Track t = parseResponsiveRow(row);
            if (t != null && !out.contains(t)) out.add(t);
        }
        return out;
    }

    /** Home + Explore shelves, signed out. */
    public static List<Shelf> homeShelves() throws Exception {
        Map<String, Shelf> byTitle = new LinkedHashMap<>();
        for (String browseId : new String[]{"FEmusic_home", "FEmusic_explore"}) {
            try {
                JSONObject body = webContext();
                body.put("browseId", browseId);
                JSONObject resp = webCall("browse", body);
                for (Shelf s : parseShelves(resp)) {
                    if (!s.items.isEmpty() && !byTitle.containsKey(s.title)) {
                        byTitle.put(s.title, s);
                    }
                }
            } catch (Exception e) {
                if (byTitle.isEmpty() && browseId.equals("FEmusic_explore")) throw e;
            }
        }
        return new ArrayList<>(byTitle.values());
    }

    public static Page browse(String browseId, String params) throws Exception {
        JSONObject body = webContext();
        body.put("browseId", browseId);
        if (params != null && !params.isEmpty()) body.put("params", params);
        return parsePage(webCall("browse", body));
    }

    static Page parsePage(JSONObject resp) {
        Page page = new Page();
        parsePageHeader(resp, page);
        page.shelves = parseShelves(resp);
        // Rows that live outside shelves (album / playlist track lists).
        List<JSONObject> rows = new ArrayList<>();
        collect(resp, "musicResponsiveListItemRenderer", rows);
        List<Track> rowTracks = new ArrayList<>();
        for (JSONObject row : rows) {
            Track t = parseResponsiveRow(row);
            if (t != null && t.isSong() && !rowTracks.contains(t)) rowTracks.add(t);
        }
        if (page.shelves.isEmpty() && !rowTracks.isEmpty()) {
            Shelf s = new Shelf();
            s.title = "";
            s.items = rowTracks;
            page.shelves.add(s);
        }
        for (Shelf s : page.shelves) {
            for (Track t : s.items) {
                if (t.isSong() && !page.tracks.contains(t)) page.tracks.add(t);
            }
        }
        if (page.tracks.isEmpty()) page.tracks = rowTracks;
        return page;
    }

    /** Song radio ("Up next") for autoplay, like the desktop queue. */
    public static List<Track> radio(String videoId) throws Exception {
        JSONObject body = webContext();
        body.put("videoId", videoId);
        body.put("playlistId", "RDAMVM" + videoId);
        body.put("isAudioOnly", true);
        return parseRadio(webCall("next", body));
    }

    static List<Track> parseRadio(JSONObject resp) {
        List<Track> out = new ArrayList<>();
        List<JSONObject> items = new ArrayList<>();
        collect(resp, "playlistPanelVideoRenderer", items);
        for (JSONObject item : items) {
            Track t = new Track();
            t.videoId = item.optString("videoId", null);
            if (t.videoId == null || t.videoId.isEmpty()) continue;
            t.title = runsText(item.optJSONObject("title"));
            t.artist = runsText(item.optJSONObject("longBylineText"));
            if (t.artist.isEmpty()) t.artist = runsText(item.optJSONObject("shortBylineText"));
            t.durationText = runsText(item.optJSONObject("lengthText"));
            t.durationMs = parseDurationMs(t.durationText);
            t.thumbUrl = thumbUrl(item.optJSONObject("thumbnail"));
            t.subtitle = t.displaySubtitle();
            if (!out.contains(t)) out.add(t);
        }
        return out;
    }

    /** Timed lyrics for a song; empty list when none are available. */
    public static List<LyricLine> lyrics(Track track) {
        try {
            String browseId = lyricsBrowseId(track.videoId);
            if (browseId != null) {
                List<LyricLine> lines = timedLyrics(browseId);
                if (!lines.isEmpty()) return lines;
            }
        } catch (Exception ignored) {
        }
        try {
            return lrclibLyrics(track);
        } catch (Exception ignored) {
            return new ArrayList<>();
        }
    }

    private static String lyricsBrowseId(String videoId) throws Exception {
        JSONObject body = webContext();
        body.put("videoId", videoId);
        body.put("playlistId", "RDAMVM" + videoId);
        body.put("isAudioOnly", true);
        JSONObject resp = webCall("next", body);
        List<JSONObject> tabs = new ArrayList<>();
        collect(resp, "tabRenderer", tabs);
        for (JSONObject tab : tabs) {
            JSONObject endpoint = tab.optJSONObject("endpoint");
            if (endpoint == null) continue;
            JSONObject browse = endpoint.optJSONObject("browseEndpoint");
            if (browse == null) continue;
            String id = browse.optString("browseId", "");
            if (id.startsWith("MPLY")) return id;
        }
        return null;
    }

    private static List<LyricLine> timedLyrics(String browseId) throws Exception {
        JSONObject client = new JSONObject();
        client.put("clientName", "ANDROID_MUSIC");
        client.put("clientVersion", "9.50.51");
        client.put("hl", language);
        client.put("gl", country);
        JSONObject body = new JSONObject();
        body.put("context", new JSONObject().put("client", client));
        body.put("browseId", browseId);
        String fields = "contents/elementRenderer/newElement/type/componentType/model/"
                + "timedLyricsModel/lyricsData/timedLyricsData(lyricLine,cueRange)";
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", "com.google.android.apps.youtube.music/9.50.51 (Linux; U; Android 14) gzip");
        headers.put("X-YouTube-Client-Name", "21");
        headers.put("X-YouTube-Client-Version", "9.50.51");
        JSONObject resp = postJson("https://music.youtube.com/youtubei/v1/browse?prettyPrint=false&fields="
                + URLEncoder.encode(fields, "UTF-8"), body, headers);
        return parseTimedLyrics(resp);
    }

    static List<LyricLine> parseTimedLyrics(JSONObject resp) {
        List<JSONObject> nodes = new ArrayList<>();
        collect(resp, "timedLyricsData", nodes);
        List<LyricLine> out = new ArrayList<>();
        for (JSONObject node : nodes) {
            // timedLyricsData is an array of lines in the response; collect()
            // hands us each object that holds the key, so also accept arrays.
            JSONArray arr = node.optJSONArray("timedLyricsData");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) addLyricLine(out, arr.optJSONObject(i));
            }
        }
        if (out.isEmpty()) {
            List<JSONObject> lines = new ArrayList<>();
            collect(resp, "lyricLine", lines);
            for (JSONObject line : lines) addLyricLine(out, line);
        }
        return out;
    }

    private static void addLyricLine(List<LyricLine> out, JSONObject o) {
        if (o == null) return;
        String text = o.optString("lyricLine", "");
        JSONObject cue = o.optJSONObject("cueRange");
        if (cue == null) return;
        LyricLine line = new LyricLine();
        line.text = text;
        line.startMs = parseLong(cue.optString("startTimeMilliseconds", "0"));
        line.endMs = parseLong(cue.optString("endTimeMilliseconds", "0"));
        out.add(line);
    }

    private static List<LyricLine> lrclibLyrics(Track track) throws Exception {
        String artist = track.artist == null ? "" : track.artist.split("•")[0].trim();
        String url = "https://lrclib.net/api/get?artist_name=" + URLEncoder.encode(artist, "UTF-8")
                + "&track_name=" + URLEncoder.encode(track.title, "UTF-8");
        if (track.durationMs > 0) url += "&duration=" + (track.durationMs / 1000);
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", "Aeri Android (RahadyanDev/aeri)");
        JSONObject resp = getJson(url, headers);
        String synced = resp.optString("syncedLyrics", "");
        List<LyricLine> out = new ArrayList<>();
        if (!synced.isEmpty()) {
            for (String raw : synced.split("\n")) {
                // [mm:ss.xx] text
                if (raw.length() < 10 || raw.charAt(0) != '[') continue;
                int close = raw.indexOf(']');
                if (close < 0) continue;
                String stamp = raw.substring(1, close);
                String[] parts = stamp.split(":");
                if (parts.length != 2) continue;
                try {
                    long ms = (long) ((Long.parseLong(parts[0]) * 60
                            + Double.parseDouble(parts[1])) * 1000);
                    LyricLine line = new LyricLine();
                    line.startMs = ms;
                    line.text = raw.substring(close + 1).trim();
                    out.add(line);
                } catch (NumberFormatException ignored) {
                }
            }
            for (int i = 0; i + 1 < out.size(); i++) out.get(i).endMs = out.get(i + 1).startMs;
        }
        return out;
    }

    // ------------------------------------------------------------- streaming

    private static final Map<String, Stream> streamCache = new LinkedHashMap<>();
    private static final Map<String, Long> streamCacheAt = new LinkedHashMap<>();

    /** A direct audio stream URL for a song (AAC first: MediaPlayer-friendly). */
    public static Stream stream(String videoId) throws Exception {
        synchronized (streamCache) {
            Stream cached = streamCache.get(videoId);
            Long at = streamCacheAt.get(videoId);
            if (cached != null && at != null
                    && System.currentTimeMillis() - at < 4L * 60 * 60 * 1000) {
                return cached;
            }
        }
        ensureVisitorData();
        Stream stream;
        try {
            stream = playerStream(videoId, false);
        } catch (Exception e) {
            // A stale or missing visitor ID gets a bot check; fetch a fresh
            // one and try again before falling back to iOS Producer.
            try {
                visitorData = "";
                ensureVisitorData();
                stream = playerStream(videoId, false);
            } catch (Exception retryFailure) {
                stream = playerStream(videoId, true);
            }
        }
        synchronized (streamCache) {
            streamCache.put(videoId, stream);
            streamCacheAt.put(videoId, System.currentTimeMillis());
        }
        return stream;
    }

    /**
     * The visionOS player needs an anonymous visitor ID, or YouTube answers
     * with a bot check. Search/browse responses carry one (captured in
     * webCall); fetch one explicitly when a song is played before any of
     * those have run.
     */
    private static void ensureVisitorData() {
        if (!visitorData.isEmpty()) return;
        try {
            JSONObject body = webContext();
            body.put("input", "");
            webCall("music/get_search_suggestions", body);
        } catch (Exception ignored) {
        }
        if (visitorData.isEmpty()) {
            try {
                JSONObject body = webContext();
                body.put("browseId", "FEmusic_home");
                webCall("browse", body);
            } catch (Exception ignored) {
            }
        }
    }

    public static void forgetStream(String videoId) {
        synchronized (streamCache) {
            streamCache.remove(videoId);
            streamCacheAt.remove(videoId);
        }
    }

    private static Stream playerStream(String videoId, boolean iosProducer) throws Exception {
        JSONObject client = new JSONObject();
        Map<String, String> headers = new LinkedHashMap<>();
        if (iosProducer) {
            client.put("clientName", "IOS_PRODUCER");
            client.put("clientVersion", "0.147.945");
            client.put("deviceMake", "Apple");
            client.put("deviceModel", "iPhone16,2");
            client.put("userAgent", IOS_PRODUCER_UA);
            client.put("osName", "iPhone");
            client.put("osVersion", "18.3.2.22D82");
            headers.put("User-Agent", IOS_PRODUCER_UA);
            headers.put("X-YouTube-Client-Name", "92");
            headers.put("X-YouTube-Client-Version", "0.147.945");
        } else {
            client.put("clientName", "VISIONOS");
            client.put("clientVersion", "1.02");
            client.put("deviceMake", "Apple");
            client.put("deviceModel", "RealityDevice17,1");
            client.put("userAgent", VISIONOS_UA);
            client.put("osName", "visionOS");
            client.put("osVersion", "26.5.23O471");
            headers.put("User-Agent", VISIONOS_UA);
            headers.put("X-YouTube-Client-Name", "101");
            headers.put("X-YouTube-Client-Version", "1.02");
        }
        client.put("hl", language);
        client.put("gl", country);
        if (!visitorData.isEmpty()) {
            client.put("visitorData", visitorData);
            headers.put("X-Goog-Visitor-Id", visitorData);
        }
        JSONObject body = new JSONObject();
        body.put("context", new JSONObject().put("client", client));
        body.put("videoId", videoId);
        body.put("contentCheckOk", true);
        body.put("racyCheckOk", true);
        headers.put("Origin", "https://www.youtube.com");
        JSONObject resp = postJson("https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
                body, headers);
        return parsePlayer(resp, iosProducer);
    }

    static Stream parsePlayer(JSONObject resp, boolean iosProducer) throws Exception {
        JSONObject status = resp.optJSONObject("playabilityStatus");
        if (status == null || !"OK".equals(status.optString("status"))) {
            String reason = status == null ? "no playability status"
                    : status.optString("reason", status.optString("status", "unplayable"));
            throw new Exception(reason);
        }
        JSONObject streaming = resp.optJSONObject("streamingData");
        JSONArray formats = streaming == null ? null : streaming.optJSONArray("adaptiveFormats");
        if (formats == null) throw new Exception("No streams for this song");
        // AAC (140, then 139) plays everywhere; Opus (251) as a last resort.
        int[] itags = iosProducer ? new int[]{140, 139} : new int[]{140, 139, 251, 249, 250};
        for (int itag : itags) {
            JSONObject format = audioFormat(formats, itag);
            if (format == null) continue;
            String url = format.optString("url", "");
            if (url.isEmpty()) continue;
            Stream s = new Stream();
            s.url = url;
            s.itag = itag;
            s.mimeType = format.optString("mimeType", "");
            s.opus = itag >= 249;
            s.durationMs = parseLong(format.optString("approxDurationMs", "0"));
            return s;
        }
        throw new Exception("No audio stream for this song");
    }

    /** The format with this itag, preferring the original audio track. */
    private static JSONObject audioFormat(JSONArray formats, int itag) {
        JSONObject fallback = null;
        for (int i = 0; i < formats.length(); i++) {
            JSONObject f = formats.optJSONObject(i);
            if (f == null || f.optInt("itag") != itag) continue;
            JSONObject track = f.optJSONObject("audioTrack");
            if (track != null && track.optBoolean("audioIsDefault")) return f;
            if (fallback == null) fallback = f;
        }
        return fallback;
    }

    // --------------------------------------------------------------- parsing

    private static JSONObject webContext() throws Exception {
        JSONObject client = new JSONObject();
        client.put("clientName", "WEB_REMIX");
        client.put("clientVersion", WEB_VERSION);
        client.put("hl", language);
        client.put("gl", country);
        if (!visitorData.isEmpty()) client.put("visitorData", visitorData);
        JSONObject body = new JSONObject();
        body.put("context", new JSONObject().put("client", client));
        return body;
    }

    private static JSONObject webCall(String endpoint, JSONObject body) throws Exception {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", WEB_UA);
        headers.put("X-YouTube-Client-Name", "67");
        headers.put("X-YouTube-Client-Version", WEB_VERSION);
        headers.put("Origin", "https://music.youtube.com");
        if (!visitorData.isEmpty()) headers.put("X-Goog-Visitor-Id", visitorData);
        JSONObject resp = postJson("https://music.youtube.com/youtubei/v1/" + endpoint
                + "?prettyPrint=false", body, headers);
        JSONObject ctx = resp.optJSONObject("responseContext");
        if (ctx != null) {
            String vd = ctx.optString("visitorData", "");
            if (!vd.isEmpty()) visitorData = vd;
        }
        return resp;
    }

    static List<Shelf> parseShelves(JSONObject resp) {
        List<Shelf> shelves = new ArrayList<>();
        List<JSONObject> carousels = new ArrayList<>();
        collect(resp, "musicCarouselShelfRenderer", carousels);
        for (JSONObject carousel : carousels) {
            Shelf shelf = new Shelf();
            JSONObject header = carousel.optJSONObject("header");
            JSONObject basic = header == null ? null
                    : header.optJSONObject("musicCarouselShelfBasicHeaderRenderer");
            if (basic != null) shelf.title = runsText(basic.optJSONObject("title"));
            JSONArray contents = carousel.optJSONArray("contents");
            if (contents != null) {
                for (int i = 0; i < contents.length(); i++) {
                    Track t = parseShelfItem(contents.optJSONObject(i));
                    if (t != null && !shelf.items.contains(t)) shelf.items.add(t);
                }
            }
            if (!shelf.items.isEmpty()) shelves.add(shelf);
        }
        List<JSONObject> musicShelves = new ArrayList<>();
        collect(resp, "musicShelfRenderer", musicShelves);
        for (JSONObject musicShelf : musicShelves) {
            Shelf shelf = new Shelf();
            shelf.title = runsText(musicShelf.optJSONObject("title"));
            JSONArray contents = musicShelf.optJSONArray("contents");
            if (contents != null) {
                for (int i = 0; i < contents.length(); i++) {
                    Track t = parseShelfItem(contents.optJSONObject(i));
                    if (t != null && !shelf.items.contains(t)) shelf.items.add(t);
                }
            }
            if (!shelf.items.isEmpty()) shelves.add(shelf);
        }
        return shelves;
    }

    private static Track parseShelfItem(JSONObject item) {
        if (item == null) return null;
        JSONObject row = item.optJSONObject("musicResponsiveListItemRenderer");
        if (row != null) return parseResponsiveRow(row);
        JSONObject twoRow = item.optJSONObject("musicTwoRowItemRenderer");
        if (twoRow != null) return parseTwoRowItem(twoRow);
        return null;
    }

    private static Track parseTwoRowItem(JSONObject item) {
        Track t = new Track();
        t.title = runsText(item.optJSONObject("title"));
        if (t.title.isEmpty()) return null;
        t.subtitle = runsText(item.optJSONObject("subtitle"));
        t.artist = t.subtitle;
        JSONObject thumbRenderer = item.optJSONObject("thumbnailRenderer");
        if (thumbRenderer != null) {
            JSONObject musicThumb = thumbRenderer.optJSONObject("musicThumbnailRenderer");
            if (musicThumb != null) t.thumbUrl = thumbUrl(musicThumb.optJSONObject("thumbnail"));
        }
        applyNavigation(t, item.optJSONObject("navigationEndpoint"));
        if (!t.isSong() && t.browseId == null) return null;
        return t;
    }

    private static Track parseResponsiveRow(JSONObject row) {
        Track t = new Track();
        JSONArray flex = row.optJSONArray("flexColumns");
        if (flex != null && flex.length() > 0) {
            t.title = columnText(flex.optJSONObject(0));
        }
        if (t.title.isEmpty()) return null;
        String subtitle = "";
        if (flex != null && flex.length() > 1) subtitle = columnText(flex.optJSONObject(1));
        String extra = "";
        if (flex != null && flex.length() > 2) extra = columnText(flex.optJSONObject(2));
        JSONArray fixed = row.optJSONArray("fixedColumns");
        if (fixed != null && fixed.length() > 0) {
            JSONObject col = fixed.optJSONObject(0);
            JSONObject renderer = col == null ? null
                    : col.optJSONObject("musicResponsiveListItemFixedColumnRenderer");
            if (renderer != null) t.durationText = runsText(renderer.optJSONObject("text"));
        }
        JSONObject playlistData = row.optJSONObject("playlistItemData");
        if (playlistData != null) {
            String vid = playlistData.optString("videoId", "");
            if (!vid.isEmpty()) t.videoId = vid;
        }
        applyNavigation(t, row.optJSONObject("navigationEndpoint"));
        JSONObject thumbRenderer = row.optJSONObject("thumbnail");
        if (thumbRenderer != null) {
            JSONObject musicThumb = thumbRenderer.optJSONObject("musicThumbnailRenderer");
            if (musicThumb != null) t.thumbUrl = thumbUrl(musicThumb.optJSONObject("thumbnail"));
        }
        // Subtitle shapes: "Artist • Album • 3:45", "Song • Artist • Album • 3:45",
        // "Album • Artist • 2024", "Artist • 1.2M monthly audience", ...
        List<String> parts = new ArrayList<>();
        for (String part : subtitle.split(" • ")) {
            if (!part.trim().isEmpty()) parts.add(part.trim());
        }
        if (!parts.isEmpty() && isTypeWord(parts.get(0))) parts.remove(0);
        if (!parts.isEmpty() && isDuration(parts.get(parts.size() - 1))) {
            if (t.durationText.isEmpty()) t.durationText = parts.get(parts.size() - 1);
            parts.remove(parts.size() - 1);
        }
        if (!parts.isEmpty()) t.artist = parts.get(0);
        if (parts.size() > 1) t.album = parts.get(1);
        if (!extra.isEmpty() && !isDuration(extra) && !extra.contains("plays")) {
            // Album/playlist rows sometimes carry the artist in column three.
            if (t.artist.isEmpty()) t.artist = extra;
        }
        t.durationMs = parseDurationMs(t.durationText);
        t.subtitle = t.isSong() ? t.displaySubtitle() : subtitle;
        if (!t.isSong() && t.browseId == null) return null;
        return t;
    }

    private static void applyNavigation(Track t, JSONObject endpoint) {
        if (endpoint == null) return;
        JSONObject watch = endpoint.optJSONObject("watchEndpoint");
        if (watch != null) {
            String vid = watch.optString("videoId", "");
            if (!vid.isEmpty() && t.videoId == null) t.videoId = vid;
        }
        JSONObject browse = endpoint.optJSONObject("browseEndpoint");
        if (browse != null) {
            String bid = browse.optString("browseId", "");
            if (!bid.isEmpty()) t.browseId = bid;
            String params = browse.optString("params", "");
            if (!params.isEmpty()) t.browseParams = params;
        }
    }

    private static void parsePageHeader(JSONObject resp, Page page) {
        String[] headerKeys = {"musicResponsiveHeaderRenderer", "musicDetailHeaderRenderer",
                "musicImmersiveHeaderRenderer", "musicHeaderRenderer"};
        for (String key : headerKeys) {
            List<JSONObject> headers = new ArrayList<>();
            collect(resp, key, headers);
            if (headers.isEmpty()) continue;
            JSONObject header = headers.get(0);
            page.title = runsText(header.optJSONObject("title"));
            page.subtitle = runsText(header.optJSONObject("subtitle"));
            if (page.subtitle.isEmpty()) {
                page.subtitle = runsText(header.optJSONObject("straplineTextOne"));
            }
            JSONObject thumb = header.optJSONObject("thumbnail");
            if (thumb != null) {
                JSONObject musicThumb = thumb.optJSONObject("musicThumbnailRenderer");
                if (musicThumb != null) page.thumbUrl = thumbUrl(musicThumb.optJSONObject("thumbnail"));
                if (page.thumbUrl.isEmpty()) {
                    JSONObject cropped = thumb.optJSONObject("croppedSquareThumbnailRenderer");
                    if (cropped != null) page.thumbUrl = thumbUrl(cropped.optJSONObject("thumbnail"));
                }
            }
            if (!page.title.isEmpty()) return;
        }
    }

    private static String columnText(JSONObject column) {
        if (column == null) return "";
        JSONObject renderer = column.optJSONObject("musicResponsiveListItemFlexColumnRenderer");
        if (renderer == null) return "";
        return runsText(renderer.optJSONObject("text"));
    }

    static String runsText(JSONObject textNode) {
        if (textNode == null) return "";
        String simple = textNode.optString("simpleText", "");
        if (!simple.isEmpty()) return simple;
        JSONArray runs = textNode.optJSONArray("runs");
        if (runs == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (run != null) sb.append(run.optString("text", ""));
        }
        return sb.toString().trim();
    }

    private static String thumbUrl(JSONObject thumbnail) {
        if (thumbnail == null) return "";
        JSONArray thumbs = thumbnail.optJSONArray("thumbnails");
        if (thumbs == null || thumbs.length() == 0) return "";
        JSONObject last = thumbs.optJSONObject(thumbs.length() - 1);
        return last == null ? "" : last.optString("url", "");
    }

    /** Ask Google's image CDN for a bigger cover than the row thumbnail. */
    public static String upgradeThumb(String url, int size) {
        if (url == null || url.isEmpty()) return "";
        int eq = url.lastIndexOf('=');
        if (eq > 0 && url.contains("googleusercontent.com")) {
            String tail = url.substring(eq + 1);
            if (tail.matches("w\\d+.*|s\\d+.*")) {
                return url.substring(0, eq) + "=w" + size + "-h" + size + "-l90-rj";
            }
        }
        return url;
    }

    private static boolean isTypeWord(String s) {
        return s.equals("Song") || s.equals("Video") || s.equals("Album")
                || s.equals("Single") || s.equals("EP") || s.equals("Playlist")
                || s.equals("Artist") || s.equals("Podcast") || s.equals("Episode")
                || s.equals("Profile");
    }

    private static boolean isDuration(String s) {
        return s != null && s.matches("\\d+:\\d{2}(:\\d{2})?");
    }

    static long parseDurationMs(String text) {
        if (text == null || !isDuration(text.trim())) return 0;
        String[] parts = text.trim().split(":");
        long seconds = 0;
        for (String part : parts) seconds = seconds * 60 + Long.parseLong(part);
        return seconds * 1000;
    }

    private static long parseLong(String s) {
        try {
            return Long.parseLong(s);
        } catch (Exception e) {
            return 0;
        }
    }

    /** Collect every object stored under {@code key}, anywhere in the tree. */
    private static void collect(Object node, String key, List<JSONObject> out) {
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            Object value = obj.opt(key);
            if (value instanceof JSONObject) out.add((JSONObject) value);
            else if (value instanceof JSONArray) {
                // e.g. timedLyricsData: keep the parent so callers can read the array
                out.add(obj);
            }
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    collect(obj.opt(names.optString(i)), key, out);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) collect(arr.opt(i), key, out);
        }
    }

    // ------------------------------------------------------------------ http

    private static JSONObject postJson(String url, JSONObject body,
                                       Map<String, String> headers) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        conn.setDoOutput(true);
        for (Map.Entry<String, String> h : headers.entrySet()) {
            conn.setRequestProperty(h.getKey(), h.getValue());
        }
        conn.setRequestProperty("Content-Type", "application/json");
        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
        OutputStream out = conn.getOutputStream();
        out.write(payload);
        out.close();
        return readJson(conn);
    }

    private static JSONObject getJson(String url, Map<String, String> headers) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        for (Map.Entry<String, String> h : headers.entrySet()) {
            conn.setRequestProperty(h.getKey(), h.getValue());
        }
        return readJson(conn);
    }

    private static JSONObject readJson(HttpURLConnection conn) throws Exception {
        int code = conn.getResponseCode();
        InputStream in = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
        StringBuilder sb = new StringBuilder();
        if (in != null) {
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) sb.append(line);
            reader.close();
        }
        if (code < 200 || code >= 300) {
            throw new Exception("HTTP " + code);
        }
        return new JSONObject(sb.toString());
    }
}
