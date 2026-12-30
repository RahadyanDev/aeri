package id.rahadev.aeri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.security.MessageDigest;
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
    public static final String FILTER_PODCASTS = "EgWKAQJQAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D";
    public static final String FILTER_EPISODES = "EgWKAQJIAWoQEAMQBBAJEAoQBRAREBAQFQ%3D%3D";

    private static volatile String visitorData = "";
    private static volatile String language = "en";
    private static volatile String country = "ID";
    private static volatile String sessionCookie = null;
    private static volatile String bearerToken = null;
    private static volatile boolean restrictedMode = false;
    private static volatile String proxyHost = null;
    private static volatile int proxyPort = 0;
    private static volatile List<String> lastSetCookies = new ArrayList<>();

    public interface SessionListener {
        void onSessionCookiesChanged(String cookie);
    }

    private static volatile SessionListener sessionListener;

    public static void setSessionListener(SessionListener listener) {
        sessionListener = listener;
    }

    /** Google session cookie from sign-in; null signs out. */
    public static void setSession(String cookie) {
        sessionCookie = (cookie == null || cookie.isEmpty()) ? null : cookie;
    }

    public static boolean isSignedIn() {
        return sessionCookie != null || bearerToken != null;
    }

    /** OAuth access token from the TV device flow; null clears it. */
    public static void setBearerToken(String token) {
        bearerToken = (token == null || token.isEmpty()) ? null : token;
    }

    // ------------------------------------------------------------ OAuth (TV device flow)
    // Google blocks sign-in from embedded WebViews, and a self-registered
    // OAuth client cannot get YouTube scopes without app verification.
    // The YouTube-on-TV client uses the limited-input device flow instead:
    // show a code, the user approves at google.com/device in a real
    // browser, we poll for tokens. Credentials are the public TV client's
    // (same ones yt-dlp used); they may rotate upstream.
    private static final String OAUTH_CLIENT_ID =
            "861556708454-d6dlm3lh05idd8npek18k6be8ba3oc68.apps.googleusercontent.com";
    private static final String OAUTH_CLIENT_SECRET = "SboVhoG9s0rNafixCSGGKXAT";
    private static final String OAUTH_SCOPE =
            "http://gdata.youtube.com https://www.googleapis.com/auth/youtube-paid-content";

    public static class DeviceCode {
        public String deviceCode = "";
        public String userCode = "";
        public String verificationUrl = "https://www.google.com/device";
        public int intervalSec = 5;
        public int expiresInSec = 1800;
    }

    public static class OAuthTokens {
        public String accessToken = "";
        public String refreshToken = "";
        public long expiresAtMs = 0;
    }

    private static JSONObject postForm(String url, Map<String, String> form)
            throws Exception {
        StringBuilder body = new StringBuilder();
        for (Map.Entry<String, String> e : form.entrySet()) {
            if (body.length() > 0) body.append('&');
            body.append(java.net.URLEncoder.encode(e.getKey(), "UTF-8"))
                    .append('=')
                    .append(java.net.URLEncoder.encode(e.getValue(), "UTF-8"));
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection(proxy());
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
        OutputStream out = conn.getOutputStream();
        out.write(payload);
        out.close();
        int code = conn.getResponseCode();
        InputStream in = code >= 200 && code < 300
                ? conn.getInputStream() : conn.getErrorStream();
        StringBuilder sb = new StringBuilder();
        if (in != null) {
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) sb.append(line);
            reader.close();
        }
        if (sb.length() == 0) throw new Exception("HTTP " + code);
        return new JSONObject(sb.toString());
    }

    public static DeviceCode oauthDeviceCode() throws Exception {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("client_id", OAUTH_CLIENT_ID);
        form.put("scope", OAUTH_SCOPE);
        JSONObject resp = postForm("https://oauth2.googleapis.com/device/code", form);
        if (resp.has("error")) {
            throw new Exception(resp.optString("error_description",
                    resp.optString("error")));
        }
        DeviceCode code = new DeviceCode();
        code.deviceCode = resp.optString("device_code");
        code.userCode = resp.optString("user_code");
        code.verificationUrl = resp.optString("verification_url",
                "https://www.google.com/device");
        code.intervalSec = Math.max(3, resp.optInt("interval", 5));
        code.expiresInSec = resp.optInt("expires_in", 1800);
        return code;
    }

    /** One poll. Returns null while waiting for the user to approve. */
    public static OAuthTokens oauthPoll(String deviceCode) throws Exception {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("client_id", OAUTH_CLIENT_ID);
        form.put("client_secret", OAUTH_CLIENT_SECRET);
        form.put("device_code", deviceCode);
        form.put("grant_type", "urn:ietf:params:oauth:grant-type:device_code");
        JSONObject resp = postForm("https://oauth2.googleapis.com/token", form);
        String error = resp.optString("error", "");
        if ("authorization_pending".equals(error) || "slow_down".equals(error)) {
            return null;
        }
        if (!error.isEmpty()) {
            throw new Exception(resp.optString("error_description", error));
        }
        OAuthTokens tokens = new OAuthTokens();
        tokens.accessToken = resp.optString("access_token");
        tokens.refreshToken = resp.optString("refresh_token");
        tokens.expiresAtMs = System.currentTimeMillis()
                + resp.optLong("expires_in", 3600) * 1000L;
        return tokens;
    }

    public static OAuthTokens oauthRefresh(String refreshToken) throws Exception {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("client_id", OAUTH_CLIENT_ID);
        form.put("client_secret", OAUTH_CLIENT_SECRET);
        form.put("refresh_token", refreshToken);
        form.put("grant_type", "refresh_token");
        JSONObject resp = postForm("https://oauth2.googleapis.com/token", form);
        if (resp.has("error")) {
            throw new Exception(resp.optString("error_description",
                    resp.optString("error")));
        }
        OAuthTokens tokens = new OAuthTokens();
        tokens.accessToken = resp.optString("access_token");
        tokens.refreshToken = refreshToken;
        tokens.expiresAtMs = System.currentTimeMillis()
                + resp.optLong("expires_in", 3600) * 1000L;
        return tokens;
    }

    public static void setRestrictedMode(boolean on) {
        restrictedMode = on;
    }

    public static void setProxy(String host, int port) {
        proxyHost = (host == null || host.trim().isEmpty()) ? null : host.trim();
        proxyPort = port;
    }

    private static Proxy proxy() {
        if (proxyHost == null || proxyPort <= 0) return Proxy.NO_PROXY;
        return new Proxy(Proxy.Type.HTTP, new InetSocketAddress(proxyHost, proxyPort));
    }

    private static String cookieValue(String cookie, String name) {
        if (cookie == null) return null;
        for (String part : cookie.split(";")) {
            String kv = part.trim();
            if (kv.startsWith(name + "=")) return kv.substring(name.length() + 1);
        }
        return null;
    }

    /** SAPISIDHASH authorization, as the web clients send it (webmusic.rs). */
    private static String authorization(String cookie, String origin) throws Exception {
        long ts = System.currentTimeMillis() / 1000;
        String[][] schemes = {{"SAPISIDHASH", "SAPISID"},
                {"SAPISID1PHASH", "__Secure-1PAPISID"},
                {"SAPISID3PHASH", "__Secure-3PAPISID"}};
        List<String> parts = new ArrayList<>();
        for (String[] scheme : schemes) {
            String sid = cookieValue(cookie, scheme[1]);
            if (sid == null || sid.isEmpty()) continue;
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            byte[] hash = sha1.digest((ts + " " + sid + " " + origin)
                    .getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) hex.append(String.format("%02x", b));
            parts.add(scheme[0] + " " + ts + "_" + hex);
        }
        if (parts.isEmpty()) throw new Exception("Session has no SAPISID cookie");
        return String.join(" ", parts);
    }

    /** Take in cookies Google rotated in a response, like the desktop app. */
    private static void absorbSetCookies() {
        if (sessionCookie == null || lastSetCookies.isEmpty()) return;
        Map<String, String> jar = new LinkedHashMap<>();
        for (String part : sessionCookie.split(";")) {
            String kv = part.trim();
            int eq = kv.indexOf('=');
            if (eq > 0) jar.put(kv.substring(0, eq), kv.substring(eq + 1));
        }
        boolean changed = false;
        for (String line : lastSetCookies) {
            String[] parts = line.split(";");
            if (parts.length == 0) continue;
            String kv = parts[0].trim();
            int eq = kv.indexOf('=');
            if (eq <= 0) continue;
            String name = kv.substring(0, eq);
            String value = kv.substring(eq + 1);
            boolean wide = false;
            for (String attr : parts) {
                String a = attr.trim().toLowerCase(Locale.US);
                if (a.startsWith("domain=") && a.substring(7).replaceFirst("^\\.", "")
                        .equals("youtube.com")) wide = true;
            }
            if (!wide || value.isEmpty()) continue;
            if (!value.equals(jar.get(name))) {
                jar.put(name, value);
                changed = true;
            }
        }
        if (changed) {
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, String> e : jar.entrySet()) {
                if (sb.length() > 0) sb.append("; ");
                sb.append(e.getKey()).append("=").append(e.getValue());
            }
            sessionCookie = sb.toString();
            SessionListener listener = sessionListener;
            if (listener != null) listener.onSessionCookiesChanged(sessionCookie);
        }
    }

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

    public static class LyricPart {
        public long startMs;
        public long endMs;
        public String text = "";
    }

    public static class LyricLine {
        public long startMs;
        public long endMs;
        public String text = "";
        /** Word/syllable timing when the source has it (karaoke). */
        public List<LyricPart> parts = new ArrayList<>();
        public String translation = "";
        public String romanization = "";
    }

    public static class Stream {
        public String url;
        public String mimeType = "";
        public int itag;
        public long durationMs;
        public boolean opus;
        /** dB above YouTube's loudness target; NaN when unknown. */
        public double loudnessDb = Double.NaN;
        public int height;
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
            List<LyricLine> unison = unisonLyrics(track);
            if (!unison.isEmpty()) return unison;
        } catch (Exception ignored) {
        }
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

    // ------------------------------------------------- account & library

    public static class Account {
        public String name = "";
        public String photoUrl = "";
    }

    public static Account account() throws Exception {
        JSONObject resp = webCallSignedIn("account/account_menu", webContext());
        List<JSONObject> headers = new ArrayList<>();
        collect(resp, "activeAccountHeaderRenderer", headers);
        if (headers.isEmpty()) throw new Exception("No account header");
        JSONObject header = headers.get(0);
        Account account = new Account();
        account.name = runsText(header.optJSONObject("accountName"));
        JSONObject photo = header.optJSONObject("accountPhoto");
        if (photo != null) account.photoUrl = thumbUrl(photo);
        return account;
    }

    private static List<Track> browseTracks(String browseId, String params, boolean auth)
            throws Exception {
        JSONObject body = webContext();
        if (browseId != null) body.put("browseId", browseId);
        if (params != null) body.put("params", params);
        JSONObject resp = auth ? webCallSignedIn("browse", body) : webCall("browse", body, false);
        return tracksFromResponse(resp);
    }

    private static List<Track> browseContinuationTracks(String token) throws Exception {
        JSONObject body = webContext();
        body.put("continuation", token);
        return tracksFromResponse(webCallSignedIn("browse", body));
    }

    static List<Track> tracksFromResponse(JSONObject resp) {
        List<Track> out = new ArrayList<>();
        for (Shelf shelf : parseShelves(resp)) {
            for (Track t : shelf.items) if (!out.contains(t)) out.add(t);
        }
        List<JSONObject> rows = new ArrayList<>();
        collect(resp, "musicResponsiveListItemRenderer", rows);
        for (JSONObject row : rows) {
            Track t = parseResponsiveRow(row);
            if (t != null && !out.contains(t)) out.add(t);
        }
        List<JSONObject> twoRows = new ArrayList<>();
        collect(resp, "musicTwoRowItemRenderer", twoRows);
        for (JSONObject item : twoRows) {
            Track t = parseTwoRowItem(item);
            if (t != null && !out.contains(t)) out.add(t);
        }
        List<JSONObject> multiRows = new ArrayList<>();
        collect(resp, "musicMultiRowListItemRenderer", multiRows);
        for (JSONObject item : multiRows) {
            Track t = parseMultiRowItem(item);
            if (t != null && !out.contains(t)) out.add(t);
        }
        return out;
    }

    /** Liked songs from the account (Library > Liked music). */
    public static List<Track> accountLikedSongs() throws Exception {
        return browseTracks("FEmusic_liked_videos", null, true);
    }

    public static List<Track> accountPlaylists() throws Exception {
        return browseContinuationTracks(
                "4qmFsgIrEhdGRW11c2ljX2xpa2VkX3BsYXlsaXN0cxoQZ2dNR0tnUUlBQkFCb0FZQg%3D%3D");
    }

    public static List<Track> accountAlbums() throws Exception {
        return browseContinuationTracks(
                "4qmFsgIoEhRGRW11c2ljX2xpa2VkX2FsYnVtcxoQZ2dNR0tnUUlBQkFCb0FZQg%3D%3D");
    }

    public static List<Track> accountArtists() throws Exception {
        return browseTracks("FEmusic_library_corpus_artists", null, true);
    }

    public static List<Track> accountPodcasts() throws Exception {
        return browseTracks("FEmusic_library_non_music_audio_list", null, true);
    }

    public static List<Track> accountHistory() throws Exception {
        return browseTracks("FEmusic_history", "oggECgIIAQ%3D%3D", true);
    }

    public static List<Track> accountUploads() throws Exception {
        return browseTracks("FEmusic_library_privately_owned_tracks", null, true);
    }

    public static List<Shelf> listenAgain() throws Exception {
        JSONObject body = webContext();
        body.put("browseId", "FEmusic_listen_again");
        return parseShelves(webCallSignedIn("browse", body));
    }

    // ------------------------------------------------- explore extras

    public static class Mood {
        public String title = "";
        public String params = "";
        public int color;
    }

    public static List<Mood> moods() throws Exception {
        JSONObject body = webContext();
        body.put("browseId", "FEmusic_moods_and_genres");
        JSONObject resp = webCall("browse", body);
        List<Mood> out = new ArrayList<>();
        List<JSONObject> buttons = new ArrayList<>();
        collect(resp, "musicNavigationButtonRenderer", buttons);
        for (JSONObject button : buttons) {
            Mood mood = new Mood();
            mood.title = runsText(button.optJSONObject("buttonText"));
            JSONObject click = button.optJSONObject("clickCommand");
            JSONObject browse = click == null ? null : click.optJSONObject("browseEndpoint");
            if (browse != null) mood.params = browse.optString("params", "");
            JSONObject solid = button.optJSONObject("solid");
            if (solid != null) mood.color = (int) solid.optLong("leftStripeColor");
            if (!mood.title.isEmpty() && !mood.params.isEmpty()) out.add(mood);
        }
        return out;
    }

    public static Page moodPage(String params) throws Exception {
        JSONObject body = webContext();
        body.put("browseId", "FEmusic_moods_and_genres_category");
        body.put("params", params);
        return parsePage(webCall("browse", body));
    }

    public static List<Shelf> charts() throws Exception {
        JSONObject body = webContext();
        body.put("browseId", "FEmusic_charts");
        body.put("params", "sgYPRkVtdXNpY19leHBsb3Jl");
        body.put("formData", new JSONObject().put("selectedValues",
                new JSONArray().put(country)));
        return parseShelves(webCall("browse", body, false));
    }

    public static List<Track> newReleases() throws Exception {
        return browseTracks("FEmusic_new_releases_albums", null, isSignedIn());
    }

    public static List<String> suggestions(String input) throws Exception {
        JSONObject body = webContext();
        body.put("input", input);
        JSONObject resp = webCall("music/get_search_suggestions", body);
        List<String> out = new ArrayList<>();
        List<JSONObject> items = new ArrayList<>();
        collect(resp, "searchSuggestionRenderer", items);
        for (JSONObject item : items) {
            String text = runsText(item.optJSONObject("suggestion"));
            if (!text.isEmpty() && !out.contains(text)) out.add(text);
        }
        return out;
    }

    public static List<Shelf> related(String videoId) throws Exception {
        JSONObject body = webContext();
        body.put("videoId", videoId);
        body.put("playlistId", "RDAMVM" + videoId);
        body.put("isAudioOnly", true);
        JSONObject resp = webCall("next", body);
        List<JSONObject> tabs = new ArrayList<>();
        collect(resp, "tabRenderer", tabs);
        for (JSONObject tab : tabs) {
            JSONObject endpoint = tab.optJSONObject("endpoint");
            JSONObject browse = endpoint == null ? null
                    : endpoint.optJSONObject("browseEndpoint");
            if (browse == null) continue;
            String id = browse.optString("browseId", "");
            if (id.startsWith("MPTR")) {
                return browse(id, null).shelves;
            }
        }
        return new ArrayList<>();
    }

    // ------------------------------------------------- write actions

    private static void write(String endpoint, JSONObject body) throws Exception {
        JSONObject full = webContext();
        JSONArray names = body.names();
        if (names != null) {
            for (int i = 0; i < names.length(); i++) {
                full.put(names.optString(i), body.opt(names.optString(i)));
            }
        }
        webCallSignedIn(endpoint, full);
    }

    public static void setLike(String videoId, boolean like) throws Exception {
        write(like ? "like/like" : "like/removelike",
                new JSONObject().put("target", new JSONObject().put("videoId", videoId)));
    }

    public static void setDislike(String videoId) throws Exception {
        write("like/dislike",
                new JSONObject().put("target", new JSONObject().put("videoId", videoId)));
    }

    public static void setSubscribed(String channelId, boolean on) throws Exception {
        write(on ? "subscription/subscribe" : "subscription/unsubscribe",
                new JSONObject().put("channelIds", new JSONArray().put(channelId)));
    }

    /** Save/remove an album or playlist in the account library. */
    public static void setSavedCollection(String playlistId, boolean save) throws Exception {
        String id = playlistId;
        if (id.startsWith("VL")) id = id.substring(2);
        write(save ? "like/like" : "like/removelike",
                new JSONObject().put("target", new JSONObject().put("playlistId", id)));
    }

    public static String createPlaylist(String title, List<String> videoIds) throws Exception {
        JSONObject body = webContext();
        body.put("title", title);
        body.put("description", "");
        body.put("privacyStatus", "PRIVATE");
        if (videoIds != null && !videoIds.isEmpty()) {
            JSONArray ids = new JSONArray();
            for (String id : videoIds) ids.put(id);
            body.put("videoIds", ids);
        }
        JSONObject resp = webCallSignedIn("playlist/create", body);
        String id = resp.optString("playlistId", "");
        if (id.isEmpty()) {
            List<JSONObject> created = new ArrayList<>();
            collect(resp, "playlistId", created);
            throw new Exception("Playlist created but no id returned");
        }
        return id;
    }

    public static void addToPlaylist(String playlistId, List<String> videoIds) throws Exception {
        String id = playlistId.startsWith("VL") ? playlistId.substring(2) : playlistId;
        JSONArray actions = new JSONArray();
        for (String videoId : videoIds) {
            actions.put(new JSONObject()
                    .put("action", "ACTION_ADD_VIDEO")
                    .put("addedVideoId", videoId)
                    .put("dedupeOption", "DEDUPE_OPTION_SKIP"));
        }
        write("browse/edit_playlist", new JSONObject()
                .put("playlistId", id).put("actions", actions));
    }

    public static void removeFromPlaylist(String playlistId, String videoId, String setVideoId)
            throws Exception {
        String id = playlistId.startsWith("VL") ? playlistId.substring(2) : playlistId;
        JSONObject action = new JSONObject();
        if (setVideoId != null && !setVideoId.isEmpty()) {
            action.put("action", "ACTION_REMOVE_VIDEO");
            action.put("removedVideoId", videoId);
            action.put("setVideoId", setVideoId);
        } else {
            action.put("action", "ACTION_REMOVE_VIDEO_BY_VIDEO_ID");
            action.put("removedVideoId", videoId);
        }
        write("browse/edit_playlist", new JSONObject()
                .put("playlistId", id)
                .put("actions", new JSONArray().put(action)));
    }

    public static void editPlaylist(String playlistId, String title, String description)
            throws Exception {
        String id = playlistId.startsWith("VL") ? playlistId.substring(2) : playlistId;
        JSONArray actions = new JSONArray();
        actions.put(new JSONObject().put("action", "ACTION_SET_PLAYLIST_NAME")
                .put("playlistName", title));
        actions.put(new JSONObject().put("action", "ACTION_SET_PLAYLIST_DESCRIPTION")
                .put("playlistDescription", description == null ? "" : description));
        write("browse/edit_playlist", new JSONObject()
                .put("playlistId", id).put("actions", actions));
    }

    public static void deletePlaylist(String playlistId) throws Exception {
        String id = playlistId.startsWith("VL") ? playlistId.substring(2) : playlistId;
        write("playlist/delete", new JSONObject().put("playlistId", id));
    }

    /** Tell the account a song played, so history/recommendations learn. */
    public static void reportPlay(String videoId) {
        if (!isSignedIn()) return;
        try {
            JSONObject body = webContext();
            body.put("videoId", videoId);
            body.put("contentCheckOk", true);
            body.put("racyCheckOk", true);
            JSONObject resp = webCallSignedIn("player", body);
            JSONObject tracking = resp.optJSONObject("playbackTracking");
            if (tracking == null) return;
            JSONObject playback = tracking.optJSONObject("videostatsPlaybackUrl");
            if (playback == null) return;
            String url = playback.optString("baseUrl", "");
            if (url.isEmpty()) return;
            String cpn = randomCpn();
            String ping = url + (url.contains("?") ? "&" : "?")
                    + "ver=2&c=WEB_REMIX&cpn=" + cpn;
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("User-Agent", WEB_UA);
            headers.put("Cookie", sessionCookie);
            headers.put("Authorization", authorization(sessionCookie, "https://music.youtube.com"));
            HttpURLConnection conn = (HttpURLConnection) new URL(ping).openConnection(proxy());
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            for (Map.Entry<String, String> h : headers.entrySet()) {
                conn.setRequestProperty(h.getKey(), h.getValue());
            }
            conn.getResponseCode();
            conn.disconnect();
        } catch (Exception ignored) {
        }
    }

    private static String randomCpn() {
        String alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_";
        StringBuilder sb = new StringBuilder();
        java.util.Random random = new java.util.Random();
        for (int i = 0; i < 16; i++) sb.append(alphabet.charAt(random.nextInt(alphabet.length())));
        return sb.toString();
    }

    // ------------------------------------------------- comments

    public static class Comment {
        public String author = "";
        public String text = "";
        public String time = "";
        public String likeCount = "";
        public String replyCount = "";
        public String avatarUrl = "";
        public String createReplyParams;
        public String likeAction;
        public String unlikeAction;
        public boolean liked;
        public String repliesToken;
        public int depth;
    }

    public static class CommentsPage {
        public String countText = "";
        public String createCommentParams;
        public List<Comment> comments = new ArrayList<>();
        public String moreToken;
    }

    public static CommentsPage comments(String videoId) throws Exception {
        JSONObject body = webContext();
        body.put("videoId", videoId);
        JSONObject watch = webCall("next", body);
        List<JSONObject> tabs = new ArrayList<>();
        collect(watch, "tabRenderer", tabs);
        String token = null;
        for (JSONObject tab : tabs) {
            if ("Comments".equals(tab.optString("title"))) {
                token = firstString(tab.optJSONObject("content"), "continuation");
                break;
            }
        }
        if (token == null) {
            for (JSONObject tab : tabs) {
                JSONObject content = tab.optJSONObject("content");
                if (content != null && content.has("sectionListRenderer")) {
                    token = firstString(content, "continuation");
                    if (token != null) break;
                }
            }
        }
        if (token == null) return new CommentsPage();
        return commentsPage(token);
    }

    public static CommentsPage commentsPage(String continuationToken) throws Exception {
        JSONObject body = webContext();
        body.put("continuation", continuationToken);
        JSONObject resp = webCall("next", body);
        return parseComments(resp);
    }

    static CommentsPage parseComments(JSONObject resp) {
        CommentsPage page = new CommentsPage();
        Map<String, JSONObject> entities = new LinkedHashMap<>();
        List<JSONObject> mutations = new ArrayList<>();
        collect(resp, "mutations", mutations);
        for (JSONObject holder : mutations) {
            JSONArray arr = holder.optJSONArray("mutations");
            if (arr == null) continue;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject mutation = arr.optJSONObject(i);
                if (mutation == null) continue;
                String key = mutation.optString("entityKey", "");
                JSONObject payload = mutation.optJSONObject("payload");
                if (!key.isEmpty() && payload != null) entities.put(key, payload);
            }
        }
        List<JSONObject> headers = new ArrayList<>();
        collect(resp, "commentsHeaderRenderer", headers);
        if (!headers.isEmpty()) {
            JSONObject header = headers.get(0);
            page.countText = runsText(header.optJSONObject("countText"));
            page.createCommentParams = firstString(header, "createCommentParams");
        }
        List<JSONObject> threads = new ArrayList<>();
        collect(resp, "commentThreadRenderer", threads);
        for (JSONObject thread : threads) {
            Comment comment = parseCommentThread(thread, entities, 0);
            if (comment != null) page.comments.add(comment);
        }
        if (page.comments.isEmpty()) {
            List<JSONObject> vms = new ArrayList<>();
            collect(resp, "commentViewModel", vms);
            for (JSONObject vm : vms) {
                JSONObject inner = vm.optJSONObject("commentViewModel");
                Comment comment = parseCommentViewModel(
                        inner != null ? inner : vm, entities, 0);
                if (comment != null && !comment.text.isEmpty()) page.comments.add(comment);
            }
        }
        List<JSONObject> more = new ArrayList<>();
        collect(resp, "continuationItemRenderer", more);
        for (JSONObject item : more) {
            String token = firstString(item, "token");
            if (token != null) page.moreToken = token;
        }
        return page;
    }

    private static Comment parseCommentThread(JSONObject thread,
                                              Map<String, JSONObject> entities, int depth) {
        JSONObject vmHolder = thread.optJSONObject("commentViewModel");
        if (vmHolder == null) return null;
        JSONObject vm = vmHolder.optJSONObject("commentViewModel");
        Comment comment = parseCommentViewModel(vm != null ? vm : vmHolder, entities, depth);
        if (comment == null) return null;
        JSONObject replies = thread.optJSONObject("replies");
        if (replies != null) {
            comment.repliesToken = firstString(replies, "token");
        }
        return comment;
    }

    private static Comment parseCommentViewModel(JSONObject vm,
                                                 Map<String, JSONObject> entities, int depth) {
        if (vm == null) return null;
        Comment comment = new Comment();
        comment.depth = depth;
        JSONObject payload = entities.get(vm.optString("commentKey", ""));
        JSONObject entity = payload == null ? null
                : payload.optJSONObject("commentEntityPayload");
        if (entity != null) {
            JSONObject author = entity.optJSONObject("author");
            if (author != null) {
                comment.author = author.optString("displayName", "");
                comment.avatarUrl = author.optString("avatarThumbnailUrl", "");
            }
            JSONObject properties = entity.optJSONObject("properties");
            if (properties != null) {
                comment.time = properties.optString("publishedTime", "");
                JSONObject content = properties.optJSONObject("content");
                if (content != null) comment.text = content.optString("content", "");
            }
            JSONObject toolbar = entity.optJSONObject("toolbar");
            if (toolbar != null) {
                comment.likeCount = toolbar.optString("likeCountNotliked", "");
                comment.replyCount = toolbar.optString("replyCount", "");
            }
        }
        JSONObject statePayload = entities.get(vm.optString("toolbarStateKey", ""));
        JSONObject state = statePayload == null ? null
                : statePayload.optJSONObject("engagementToolbarStateEntityPayload");
        if (state != null) {
            comment.liked = "TOOLBAR_LIKE_STATE_LIKED".equals(state.optString("likeState"));
        }
        JSONObject surfacePayload = entities.get(vm.optString("toolbarSurfaceKey", ""));
        JSONObject surface = surfacePayload == null ? null
                : surfacePayload.optJSONObject("engagementToolbarSurfaceEntityPayload");
        if (surface != null) {
            comment.createReplyParams = firstString(
                    surface.optJSONObject("replyCommand"), "createReplyParams");
            comment.likeAction = firstString(
                    surface.optJSONObject("likeCommand"), "action");
            comment.unlikeAction = firstString(
                    surface.optJSONObject("unlikeCommand"), "action");
        }
        if (comment.text.isEmpty() && comment.author.isEmpty()) return null;
        return comment;
    }

    private static String firstString(Object node, String key) {
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            Object value = obj.opt(key);
            if (value instanceof String && !((String) value).isEmpty()) return (String) value;
            JSONArray names = obj.names();
            if (names != null) {
                for (int i = 0; i < names.length(); i++) {
                    String found = firstString(obj.opt(names.optString(i)), key);
                    if (found != null) return found;
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                String found = firstString(arr.opt(i), key);
                if (found != null) return found;
            }
        }
        return null;
    }

    public static void postComment(String createCommentParams, String text) throws Exception {
        write("comment/create_comment", new JSONObject()
                .put("createCommentParams", createCommentParams)
                .put("commentText", text.trim()));
    }

    public static void replyComment(String createReplyParams, String text) throws Exception {
        write("comment/create_comment_reply", new JSONObject()
                .put("createReplyParams", createReplyParams)
                .put("commentText", text.trim()));
    }

    public static void performCommentAction(String action) throws Exception {
        write("comment/perform_comment_action", new JSONObject()
                .put("actions", new JSONArray().put(action)));
    }

    // ------------------------------------------------- SponsorBlock

    public static class Segment {
        public long startMs;
        public long endMs;
    }

    public static List<Segment> sponsorSegments(String videoId) {
        List<Segment> out = new ArrayList<>();
        try {
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            byte[] hash = sha256.digest(videoId.getBytes(StandardCharsets.UTF_8));
            String prefix = String.format("%02x%02x", hash[0], hash[1]);
            String categories = URLEncoder.encode(
                    "[\"music_offtopic\",\"sponsor\",\"selfpromo\",\"interaction\"]", "UTF-8");
            String url = "https://sponsor.ajay.app/api/skipSegments/" + prefix
                    + "?categories=" + categories + "&actionType=skip";
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("User-Agent", "Aeri Android (RahadyanDev/aeri)");
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection(proxy());
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            for (Map.Entry<String, String> h : headers.entrySet()) {
                conn.setRequestProperty(h.getKey(), h.getValue());
            }
            if (conn.getResponseCode() == 404) return out;
            StringBuilder sb = new StringBuilder();
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) sb.append(line);
            reader.close();
            JSONArray videos = new JSONArray(sb.toString());
            for (int i = 0; i < videos.length(); i++) {
                JSONObject video = videos.optJSONObject(i);
                if (video == null || !videoId.equals(video.optString("videoID"))) continue;
                JSONArray segments = video.optJSONArray("segments");
                if (segments == null) continue;
                for (int j = 0; j < segments.length(); j++) {
                    JSONObject raw = segments.optJSONObject(j);
                    if (raw == null || !"skip".equals(raw.optString("actionType"))) continue;
                    JSONArray range = raw.optJSONArray("segment");
                    if (range == null || range.length() < 2) continue;
                    Segment segment = new Segment();
                    segment.startMs = (long) (range.optDouble(0) * 1000);
                    segment.endMs = (long) (range.optDouble(1) * 1000);
                    if (segment.endMs > segment.startMs) out.add(segment);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    // ------------------------------------------------- lyrics extras

    /** Word-by-word lyrics from Unison (Better Lyrics community), when present. */
    public static List<LyricLine> unisonLyrics(Track track) {
        try {
            String url = "https://unison.betterlyrics.org/lyrics?v="
                    + URLEncoder.encode(track.videoId, "UTF-8")
                    + "&song=" + URLEncoder.encode(track.title, "UTF-8")
                    + "&artist=" + URLEncoder.encode(track.artist, "UTF-8")
                    + "&duration=" + (track.durationMs / 1000);
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("User-Agent", "Aeri Android (RahadyanDev/aeri)");
            JSONObject resp = getJson(url, headers);
            JSONObject data = resp.optJSONObject("data");
            if (data == null) return new ArrayList<>();
            String format = data.optString("format", "");
            String lyrics = data.optString("lyrics", "");
            if ("ttml".equals(format)) return parseTtml(lyrics);
            if ("lrc".equals(format)) return parseLrc(lyrics);
        } catch (Exception ignored) {
        }
        return new ArrayList<>();
    }

    /** TTML with per-word spans; words are kept in LyricLine.parts. */
    static List<LyricLine> parseTtml(String ttml) {
        List<LyricLine> out = new ArrayList<>();
        java.util.regex.Pattern pPattern = java.util.regex.Pattern.compile(
                "<p\\b[^>]*\\bbegin=\"([^\"]+)\"[^>]*>(.*?)</p>",
                java.util.regex.Pattern.DOTALL);
        java.util.regex.Pattern spanPattern = java.util.regex.Pattern.compile(
                "<span\\b[^>]*\\bbegin=\"([^\"]+)\"[^>]*(?:\\bend=\"([^\"]+)\")?[^>]*>([^<]*)</span>");
        java.util.regex.Matcher pMatcher = pPattern.matcher(ttml);
        while (pMatcher.find()) {
            LyricLine line = new LyricLine();
            line.startMs = parseTtmlTime(pMatcher.group(1));
            String inner = pMatcher.group(2);
            StringBuilder text = new StringBuilder();
            java.util.regex.Matcher spanMatcher = spanPattern.matcher(inner);
            boolean anySpan = false;
            while (spanMatcher.find()) {
                anySpan = true;
                LyricPart part = new LyricPart();
                part.startMs = parseTtmlTime(spanMatcher.group(1));
                part.endMs = spanMatcher.group(2) == null ? part.startMs
                        : parseTtmlTime(spanMatcher.group(2));
                part.text = unescapeXml(spanMatcher.group(3));
                line.parts.add(part);
                text.append(part.text);
            }
            if (!anySpan) {
                text.append(unescapeXml(inner.replaceAll("<[^>]+>", "")));
            }
            line.text = text.toString().trim();
            if (!line.text.isEmpty()) out.add(line);
        }
        for (int i = 0; i + 1 < out.size(); i++) {
            if (out.get(i).endMs <= out.get(i).startMs) out.get(i).endMs = out.get(i + 1).startMs;
        }
        return out;
    }

    private static long parseTtmlTime(String value) {
        try {
            String[] parts = value.trim().split(":");
            double seconds = 0;
            for (String part : parts) seconds = seconds * 60 + Double.parseDouble(part);
            return (long) (seconds * 1000);
        } catch (Exception e) {
            return 0;
        }
    }

    private static String unescapeXml(String text) {
        return text.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&apos;", "'").replace("&#39;", "'");
    }

    static List<LyricLine> parseLrc(String lrc) {
        List<LyricLine> out = new ArrayList<>();
        for (String raw : lrc.split("\n")) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("^\\[(\\d+):(\\d+(?:\\.\\d+)?)\\](.*)$").matcher(raw.trim());
            if (!m.matches()) continue;
            LyricLine line = new LyricLine();
            line.startMs = (long) ((Long.parseLong(m.group(1)) * 60
                    + Double.parseDouble(m.group(2))) * 1000);
            String rest = m.group(3);
            // Enhanced LRC word stamps: <mm:ss.xx>word
            java.util.regex.Matcher word = java.util.regex.Pattern
                    .compile("<(\\d+):(\\d+(?:\\.\\d+)?)>([^<]*)").matcher(rest);
            StringBuilder text = new StringBuilder();
            while (word.find()) {
                LyricPart part = new LyricPart();
                part.startMs = (long) ((Long.parseLong(word.group(1)) * 60
                        + Double.parseDouble(word.group(2))) * 1000);
                part.text = word.group(3);
                line.parts.add(part);
                text.append(part.text);
            }
            line.text = (line.parts.isEmpty() ? rest : text.toString()).trim();
            if (!line.text.isEmpty()) out.add(line);
        }
        for (int i = 0; i + 1 < out.size(); i++) {
            out.get(i).endMs = out.get(i + 1).startMs;
            List<LyricPart> parts = out.get(i).parts;
            for (int j = 0; j + 1 < parts.size(); j++) parts.get(j).endMs = parts.get(j + 1).startMs;
        }
        return out;
    }

    public static class TranslatedLine {
        public String translation = "";
        public String romanization = "";
    }

    /** Translation + romanization for lyric lines via Unison, Google fallback. */
    public static List<TranslatedLine> translateLines(List<String> lines, String targetLang) {
        List<TranslatedLine> out = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) out.add(new TranslatedLine());
        try {
            JSONObject body = new JSONObject();
            JSONArray arr = new JSONArray();
            for (String line : lines) arr.put(line);
            body.put("lines", arr);
            body.put("to", targetLang);
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("User-Agent", "Aeri Android (RahadyanDev/aeri)");
            JSONObject resp = postJson("https://unison.betterlyrics.org/translate", body, headers);
            JSONArray result = resp.optJSONArray("lines");
            if (result != null) {
                for (int i = 0; i < Math.min(result.length(), out.size()); i++) {
                    JSONObject item = result.optJSONObject(i);
                    if (item == null) continue;
                    out.get(i).translation = item.optString("translation", "");
                    out.get(i).romanization = item.optString("romanization", "");
                }
                return out;
            }
        } catch (Exception ignored) {
        }
        // Google keyless fallback, one request for all lines.
        try {
            String joined = String.join("\n\n;\n\n", lines);
            String url = "https://translate.googleapis.com/translate_a/single?client=gtx"
                    + "&sl=auto&tl=" + URLEncoder.encode(targetLang, "UTF-8") + "&dt=t&q="
                    + URLEncoder.encode(joined, "UTF-8");
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("User-Agent", WEB_UA);
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection(proxy());
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            for (Map.Entry<String, String> h : headers.entrySet()) {
                conn.setRequestProperty(h.getKey(), h.getValue());
            }
            StringBuilder sb = new StringBuilder();
            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) sb.append(line);
            reader.close();
            JSONArray resp = new JSONArray(sb.toString());
            JSONArray chunks = resp.optJSONArray(0);
            StringBuilder translated = new StringBuilder();
            if (chunks != null) {
                for (int i = 0; i < chunks.length(); i++) {
                    JSONArray chunk = chunks.optJSONArray(i);
                    if (chunk != null) translated.append(chunk.optString(0, ""));
                }
            }
            String[] parts = translated.toString().split("\n\n;\n\n|\n;\n|;");
            for (int i = 0; i < Math.min(parts.length, out.size()); i++) {
                out.get(i).translation = parts[i].trim();
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    // ------------------------------------------------- Spotify links

    public static class SpotifyTrack {
        public String title = "";
        public String artist = "";
    }

    /** Track list of a Spotify playlist/album/track link, via its embed page. */
    public static List<SpotifyTrack> spotifyTracks(String url) throws Exception {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("open\\.spotify\\.com/(?:intl-[\\w-]+/)?(playlist|album|track)/([A-Za-z0-9]+)")
                .matcher(url);
        if (!m.find()) throw new Exception("Not a Spotify link");
        String embed = "https://open.spotify.com/embed/" + m.group(1) + "/" + m.group(2);
        HttpURLConnection conn = (HttpURLConnection) new URL(embed).openConnection(proxy());
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        conn.setRequestProperty("User-Agent", WEB_UA);
        StringBuilder sb = new StringBuilder();
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
        String line;
        while ((line = reader.readLine()) != null) sb.append(line);
        reader.close();
        String html = sb.toString();
        List<SpotifyTrack> out = new ArrayList<>();
        // __NEXT_DATA__ JSON carries the track list.
        int start = html.indexOf("__NEXT_DATA__");
        if (start >= 0) {
            int jsonStart = html.indexOf('>', start) + 1;
            int jsonEnd = html.indexOf("</script>", jsonStart);
            if (jsonEnd > jsonStart) {
                JSONObject data = new JSONObject(html.substring(jsonStart, jsonEnd));
                List<JSONObject> trackLists = new ArrayList<>();
                collect(data, "trackList", trackLists);
                for (JSONObject holder : trackLists) {
                    JSONArray arr = holder.optJSONArray("trackList");
                    if (arr == null) continue;
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject item = arr.optJSONObject(i);
                        if (item == null) continue;
                        SpotifyTrack track = new SpotifyTrack();
                        track.title = item.optString("title", "");
                        track.artist = item.optString("subtitle", "");
                        if (!track.title.isEmpty()) out.add(track);
                    }
                }
                if (out.isEmpty()) {
                    // Single track embed: entity name + artists.
                    List<JSONObject> entities = new ArrayList<>();
                    collect(data, "entity", entities);
                    for (JSONObject holder : entities) {
                        JSONObject entity = holder.optJSONObject("entity");
                        if (entity == null) continue;
                        SpotifyTrack track = new SpotifyTrack();
                        track.title = entity.optString("name", "");
                        JSONArray artists = entity.optJSONArray("artists");
                        if (artists != null && artists.length() > 0) {
                            JSONObject artist = artists.optJSONObject(0);
                            if (artist != null) track.artist = artist.optString("name", "");
                        }
                        if (!track.title.isEmpty()) out.add(track);
                        break;
                    }
                }
            }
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
        return parsePlayer(playerResponse(videoId, iosProducer), iosProducer);
    }

    private static JSONObject playerResponse(String videoId, boolean iosProducer) throws Exception {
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
        return postJson("https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
                body, headers);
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
            if (format.has("loudnessDb")) s.loudnessDb = format.optDouble("loudnessDb");
            return s;
        }
        throw new Exception("No audio stream for this song");
    }

    /** A muxed video+audio stream (for the video toggle), best height <= 720. */
    public static Stream videoStream(String videoId) throws Exception {
        ensureVisitorData();
        JSONObject resp = playerResponse(videoId, false);
        JSONObject streaming = resp.optJSONObject("streamingData");
        JSONArray formats = streaming == null ? null : streaming.optJSONArray("formats");
        Stream best = null;
        if (formats != null) {
            for (int i = 0; i < formats.length(); i++) {
                JSONObject f = formats.optJSONObject(i);
                if (f == null) continue;
                String url = f.optString("url", "");
                int height = f.optInt("height");
                if (url.isEmpty() || height <= 0 || height > 720) continue;
                if (best == null || height > best.height) {
                    best = new Stream();
                    best.url = url;
                    best.itag = f.optInt("itag");
                    best.mimeType = f.optString("mimeType", "");
                    best.height = height;
                    best.durationMs = parseLong(f.optString("approxDurationMs", "0"));
                }
            }
        }
        if (best == null) throw new Exception("No video stream for this song");
        return best;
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
        JSONObject context = new JSONObject().put("client", client);
        if (restrictedMode) {
            context.put("user", new JSONObject().put("enableSafetyMode", true));
        }
        JSONObject body = new JSONObject();
        body.put("context", context);
        return body;
    }

    private static JSONObject webCall(String endpoint, JSONObject body) throws Exception {
        return webCall(endpoint, body, isSignedIn());
    }

    private static JSONObject webCallSignedIn(String endpoint, JSONObject body) throws Exception {
        if (!isSignedIn()) throw new Exception("Not signed in");
        return webCall(endpoint, body, true);
    }

    private static JSONObject webCall(String endpoint, JSONObject body, boolean auth)
            throws Exception {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("User-Agent", WEB_UA);
        headers.put("X-YouTube-Client-Name", "67");
        headers.put("X-YouTube-Client-Version", WEB_VERSION);
        headers.put("Origin", "https://music.youtube.com");
        headers.put("X-Origin", "https://music.youtube.com");
        headers.put("Referer", "https://music.youtube.com/");
        if (!visitorData.isEmpty()) headers.put("X-Goog-Visitor-Id", visitorData);
        if (auth && bearerToken != null) {
            headers.put("Authorization", "Bearer " + bearerToken);
            headers.put("X-Goog-AuthUser", "0");
        } else if (auth && sessionCookie != null) {
            headers.put("Cookie", sessionCookie);
            headers.put("Authorization", authorization(sessionCookie, "https://music.youtube.com"));
            headers.put("X-Goog-AuthUser", "0");
        } else {
            headers.put("Cookie", "SOCS=CAISAiAD");
        }
        JSONObject resp = postJson("https://music.youtube.com/youtubei/v1/" + endpoint
                + "?prettyPrint=false", body, headers);
        if (auth) absorbSetCookies();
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
        List<JSONObject> grids = new ArrayList<>();
        collect(resp, "gridRenderer", grids);
        for (JSONObject grid : grids) {
            Shelf shelf = new Shelf();
            JSONObject header = grid.optJSONObject("header");
            if (header != null) {
                JSONObject gridHeader = header.optJSONObject("gridHeaderRenderer");
                if (gridHeader != null) shelf.title = runsText(gridHeader.optJSONObject("title"));
            }
            JSONArray items = grid.optJSONArray("items");
            if (items != null) {
                for (int i = 0; i < items.length(); i++) {
                    Track t = parseShelfItem(items.optJSONObject(i));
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
        JSONObject multiRow = item.optJSONObject("musicMultiRowListItemRenderer");
        if (multiRow != null) return parseMultiRowItem(multiRow);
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

    /** Podcast episodes and similar multi-row items. */
    private static Track parseMultiRowItem(JSONObject item) {
        Track t = new Track();
        t.title = runsText(item.optJSONObject("title"));
        if (t.title.isEmpty()) return null;
        t.subtitle = runsText(item.optJSONObject("subtitle"));
        t.artist = t.subtitle;
        JSONObject thumbRenderer = item.optJSONObject("thumbnail");
        if (thumbRenderer != null) {
            JSONObject musicThumb = thumbRenderer.optJSONObject("musicThumbnailRenderer");
            if (musicThumb != null) t.thumbUrl = thumbUrl(musicThumb.optJSONObject("thumbnail"));
        }
        applyNavigation(t, item.optJSONObject("navigationEndpoint"));
        JSONObject playNav = item.optJSONObject("playNavigationEndpoint");
        if (playNav != null) applyNavigation(t, playNav);
        t.explicit = hasExplicitBadge(item);
        if (!t.isSong() && t.browseId == null) return null;
        return t;
    }

    private static boolean hasExplicitBadge(JSONObject item) {
        JSONArray badges = item.optJSONArray("badges");
        if (badges == null) return false;
        for (int i = 0; i < badges.length(); i++) {
            JSONObject badge = badges.optJSONObject(i);
            if (badge == null) continue;
            JSONObject renderer = badge.optJSONObject("musicInlineBadgeRenderer");
            if (renderer == null) continue;
            JSONObject icon = renderer.optJSONObject("icon");
            if (icon != null && "MUSIC_EXPLICIT_BADGE".equals(icon.optString("iconType"))) {
                return true;
            }
        }
        return false;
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
        t.explicit = hasExplicitBadge(row);
        // Playlist item id (for remove/move) and artist channel hide in menus/runs.
        String raw = row.toString();
        java.util.regex.Matcher setMatcher =
                java.util.regex.Pattern.compile("\"setVideoId\":\"([^\"]+)\"").matcher(raw);
        if (setMatcher.find()) t.setVideoId = setMatcher.group(1);
        java.util.regex.Matcher channelMatcher =
                java.util.regex.Pattern.compile("\"browseId\":\"(UC[\\w-]{20,})\"").matcher(raw);
        if (channelMatcher.find()) t.channelId = channelMatcher.group(1);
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
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection(proxy());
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
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection(proxy());
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        for (Map.Entry<String, String> h : headers.entrySet()) {
            conn.setRequestProperty(h.getKey(), h.getValue());
        }
        return readJson(conn);
    }

    private static JSONObject readJson(HttpURLConnection conn) throws Exception {
        int code = conn.getResponseCode();
        List<String> setCookies = conn.getHeaderFields().get("Set-Cookie");
        lastSetCookies = setCookies == null ? new ArrayList<String>() : setCookies;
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
