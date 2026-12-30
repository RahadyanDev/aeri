package id.rahadev.aeri;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Listen-together (jam) client for the public Aeri relay
 * (wss://jam.aerimusic.app), interoperable with desktop rooms.
 * Hand-rolled RFC 6455 WebSocket over TLS; protocol mirrors src/jam.rs.
 */
public class JamClient {
    public interface Listener {
        void onWelcome(String youId, String hostId, boolean control, boolean queue,
                       List<String> memberNames, JSONObject state, JSONObject tick);
        void onMembers(String hostId, List<String> memberNames);
        void onState(JSONObject state);
        void onTick(JSONObject tick);
        void onControl(boolean control, boolean queue);
        void onRequest(String fromName, JSONObject cmd);
        void onError(String code, String message);
        void onEnded();
        void onDisconnected();
    }

    private static final String HOST = "jam.aerimusic.app";
    private static final String CODE_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";

    private final Listener listener;
    private SSLSocket socket;
    private OutputStream out;
    private volatile boolean closed = false;
    private long clockOffsetMs = 0;
    private Thread readerThread;
    private Thread pingThread;

    public JamClient(Listener listener) {
        this.listener = listener;
    }

    public static String generateCode() {
        SecureRandom random = new SecureRandom();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            sb.append(CODE_ALPHABET.charAt(random.nextInt(CODE_ALPHABET.length())));
        }
        return sb.toString();
    }

    public static String normalizeCode(String input) {
        if (input == null) return "";
        String code = input.trim().toUpperCase();
        int cIndex = code.indexOf("C=");
        if (cIndex >= 0) code = code.substring(cIndex + 2);
        code = code.replaceAll("[^A-Z0-9]", "");
        if (code.startsWith("JM") && code.length() == 8) code = code.substring(2);
        return code;
    }

    /** Server clock minus local clock, from welcome/pong. */
    public long clockOffsetMs() {
        return clockOffsetMs;
    }

    public void connect(final String code, final boolean create, final String name) {
        closed = false;
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    handshake(code, create, name);
                    startPing();
                    readLoop();
                } catch (Exception e) {
                    if (!closed) listener.onError("connect", String.valueOf(e.getMessage()));
                } finally {
                    if (!closed) listener.onDisconnected();
                }
            }
        });
        thread.setDaemon(true);
        readerThread = thread;
        thread.start();
    }

    private void handshake(String code, boolean create, String name) throws Exception {
        socket = (SSLSocket) SSLSocketFactory.getDefault().createSocket(HOST, 443);
        socket.setSoTimeout(0);
        out = socket.getOutputStream();
        InputStream in = socket.getInputStream();
        byte[] keyBytes = new byte[16];
        new SecureRandom().nextBytes(keyBytes);
        String key = Base64.encodeToString(keyBytes, Base64.NO_WRAP);
        String path = "/jam/" + code + "?create=" + (create ? "1" : "0")
                + "&name=" + URLEncoder.encode(name, "UTF-8") + "&v=1";
        String request = "GET " + path + " HTTP/1.1\r\n"
                + "Host: " + HOST + "\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + key + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n"
                + "User-Agent: Aeri Android (RahadyanDev/aeri)\r\n"
                + "\r\n";
        out.write(request.getBytes(StandardCharsets.UTF_8));
        out.flush();
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8));
        String status = reader.readLine();
        if (status == null || !status.contains("101")) {
            throw new Exception("Jam server refused: " + status);
        }
        String line;
        while ((line = reader.readLine()) != null && !line.isEmpty()) {
            // headers ignored
        }
        // BufferedReader may have buffered frame bytes; use raw stream from here
        // only if nothing was buffered. To stay safe, read frames via reader's
        // underlying stream is not possible, so frames are read char-wise below
        // through a pushback wrapper.
        frameIn = new PushbackInput(in, reader);
    }

    /** Reads remaining buffered chars first, then the raw stream. */
    private static class PushbackInput {
        private final InputStream raw;
        private final BufferedReader reader;
        private final ByteArrayOutputStream pending = new ByteArrayOutputStream();

        PushbackInput(InputStream raw, BufferedReader reader) throws Exception {
            this.raw = raw;
            this.reader = reader;
            // Drain anything the reader already buffered (non-blocking check).
            while (reader.ready()) {
                int c = reader.read();
                if (c < 0) break;
                pending.write(c);
            }
        }

        int read() throws Exception {
            if (pending.size() > 0) {
                byte[] bytes = pending.toByteArray();
                pending.reset();
                if (bytes.length > 1) pending.write(bytes, 1, bytes.length - 1);
                return bytes[0] & 0xFF;
            }
            return raw.read();
        }

        int read(byte[] buffer, int offset, int length) throws Exception {
            int first = read();
            if (first < 0) return -1;
            buffer[offset] = (byte) first;
            int read = 1;
            while (read < length) {
                int c = read();
                if (c < 0) break;
                buffer[offset + read++] = (byte) c;
            }
            return read;
        }
    }

    private PushbackInput frameIn;

    private void readLoop() throws Exception {
        ByteArrayOutputStream message = new ByteArrayOutputStream();
        while (!closed) {
            int b0 = frameIn.read();
            if (b0 < 0) break;
            int b1 = frameIn.read();
            if (b1 < 0) break;
            boolean fin = (b0 & 0x80) != 0;
            int opcode = b0 & 0x0F;
            boolean masked = (b1 & 0x80) != 0;
            long length = b1 & 0x7F;
            if (length == 126) {
                length = ((long) frameIn.read() << 8) | frameIn.read();
            } else if (length == 127) {
                length = 0;
                for (int i = 0; i < 8; i++) length = (length << 8) | frameIn.read();
            }
            byte[] mask = new byte[4];
            if (masked) readFully(mask);
            byte[] payload = new byte[(int) Math.min(length, 1024 * 1024)];
            readFully(payload);
            if (length > payload.length) {
                long remaining = length - payload.length;
                byte[] skip = new byte[8192];
                while (remaining > 0) {
                    int n = frameIn.read(skip, 0, (int) Math.min(skip.length, remaining));
                    if (n < 0) break;
                    remaining -= n;
                }
            }
            if (masked) {
                for (int i = 0; i < payload.length; i++) {
                    payload[i] = (byte) (payload[i] ^ mask[i % 4]);
                }
            }
            if (opcode == 0x8) break; // close
            if (opcode == 0x9) { // ping -> pong
                sendFrame(0xA, payload);
                continue;
            }
            if (opcode == 0xA) continue; // pong
            if (opcode == 0x1 || opcode == 0x0) {
                message.write(payload);
                if (fin) {
                    handleMessage(new String(message.toByteArray(), StandardCharsets.UTF_8));
                    message.reset();
                }
            }
        }
    }

    private void readFully(byte[] buffer) throws Exception {
        int offset = 0;
        while (offset < buffer.length) {
            int n = frameIn.read(buffer, offset, buffer.length - offset);
            if (n < 0) throw new Exception("Connection closed");
            offset += n;
        }
    }

    private void handleMessage(String text) {
        if ("pong".equals(text)) return;
        try {
            JSONObject msg = new JSONObject(text);
            String type = msg.optString("t");
            switch (type) {
                case "welcome": {
                    long now = msg.optLong("now");
                    if (now > 0) clockOffsetMs = now - System.currentTimeMillis();
                    listener.onWelcome(msg.optString("you"), msg.optString("host"),
                            msg.optBoolean("control"), msg.optBoolean("queue"),
                            memberNames(msg.optJSONArray("members")),
                            msg.optJSONObject("state"), msg.optJSONObject("tick"));
                    sendClockPings();
                    break;
                }
                case "members":
                    listener.onMembers(msg.optString("host"),
                            memberNames(msg.optJSONArray("members")));
                    break;
                case "state":
                    listener.onState(msg);
                    break;
                case "tick":
                    listener.onTick(msg);
                    break;
                case "control":
                    listener.onControl(msg.optBoolean("on"), msg.optBoolean("queue"));
                    break;
                case "req":
                    listener.onRequest(msg.optString("name"), msg.optJSONObject("cmd"));
                    break;
                case "pong": {
                    long client = msg.optLong("c");
                    long server = msg.optLong("s");
                    long rtt = System.currentTimeMillis() - client;
                    if (server > 0) {
                        clockOffsetMs = server - (client + rtt / 2);
                    }
                    break;
                }
                case "error":
                    listener.onError(msg.optString("code"), msg.optString("msg"));
                    break;
                case "ended":
                    listener.onEnded();
                    break;
                default:
                    break;
            }
        } catch (Exception ignored) {
        }
    }

    private List<String> memberNames(JSONArray members) {
        List<String> names = new ArrayList<>();
        if (members != null) {
            for (int i = 0; i < members.length(); i++) {
                JSONObject member = members.optJSONObject(i);
                if (member != null) names.add(member.optString("name", "Guest"));
            }
        }
        return names;
    }

    private void sendClockPings() {
        Thread thread = new Thread(new Runnable() {
            @Override
            public void run() {
                for (int i = 0; i < 5 && !closed; i++) {
                    try {
                        JSONObject ping = new JSONObject();
                        ping.put("t", "ping");
                        ping.put("c", System.currentTimeMillis());
                        sendText(ping.toString());
                        Thread.sleep(200);
                    } catch (Exception ignored) {
                    }
                }
            }
        });
        thread.setDaemon(true);
        thread.start();
    }

    private void startPing() {
        pingThread = new Thread(new Runnable() {
            @Override
            public void run() {
                while (!closed) {
                    try {
                        Thread.sleep(25000);
                        if (!closed) sendText("ping");
                    } catch (Exception ignored) {
                    }
                }
            }
        });
        pingThread.setDaemon(true);
        pingThread.start();
    }

    public synchronized void sendText(String text) {
        try {
            sendFrame(0x1, text.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    private synchronized void sendFrame(int opcode, byte[] payload) throws Exception {
        if (out == null) return;
        ByteArrayOutputStream frame = new ByteArrayOutputStream();
        frame.write(0x80 | opcode);
        byte[] mask = new byte[4];
        new SecureRandom().nextBytes(mask);
        if (payload.length < 126) {
            frame.write(0x80 | payload.length);
        } else if (payload.length <= 0xFFFF) {
            frame.write(0x80 | 126);
            frame.write((payload.length >> 8) & 0xFF);
            frame.write(payload.length & 0xFF);
        } else {
            frame.write(0x80 | 127);
            for (int i = 7; i >= 0; i--) {
                frame.write((int) (((long) payload.length >> (8 * i)) & 0xFF));
            }
        }
        frame.write(mask);
        for (int i = 0; i < payload.length; i++) {
            frame.write(payload[i] ^ mask[i % 4]);
        }
        out.write(frame.toByteArray());
        out.flush();
    }

    public void sendState(JSONObject state) {
        try {
            JSONObject msg = new JSONObject(state.toString());
            msg.put("t", "state");
            sendText(msg.toString());
        } catch (Exception ignored) {
        }
    }

    public void sendTick(String videoId, long positionMs, boolean playing) {
        try {
            JSONObject msg = new JSONObject();
            msg.put("t", "tick");
            msg.put("vid", videoId);
            msg.put("pos", positionMs);
            msg.put("playing", playing);
            sendText(msg.toString());
        } catch (Exception ignored) {
        }
    }

    public void sendControl(boolean control, boolean queue) {
        try {
            JSONObject msg = new JSONObject();
            msg.put("t", "control");
            msg.put("on", control);
            msg.put("queue", queue);
            sendText(msg.toString());
        } catch (Exception ignored) {
        }
    }

    public void sendRequest(JSONObject cmd) {
        try {
            JSONObject msg = new JSONObject();
            msg.put("t", "req");
            msg.put("cmd", cmd);
            sendText(msg.toString());
        } catch (Exception ignored) {
        }
    }

    public void end() {
        try {
            sendText(new JSONObject().put("t", "end").toString());
        } catch (Exception ignored) {
        }
        close();
    }

    public void close() {
        closed = true;
        try {
            sendText(new JSONObject().put("t", "bye").toString());
        } catch (Exception ignored) {
        }
        try {
            if (socket != null) socket.close();
        } catch (Exception ignored) {
        }
    }

    /** Desktop Track JSON shape for jam state. */
    public static JSONObject trackJson(Track track) {
        JSONObject o = new JSONObject();
        try {
            o.put("id", track.videoId);
            o.put("title", track.title);
            JSONArray artists = new JSONArray();
            JSONObject artist = new JSONObject();
            artist.put("name", track.artist);
            artist.put("id", track.channelId == null ? JSONObject.NULL : track.channelId);
            artists.put(artist);
            o.put("artists", artists);
            if (track.album != null && !track.album.isEmpty()) {
                JSONObject album = new JSONObject();
                album.put("name", track.album);
                album.put("id", track.browseId == null ? JSONObject.NULL : track.browseId);
                o.put("album", album);
            } else {
                o.put("album", JSONObject.NULL);
            }
            o.put("duration", track.durationMs > 0 ? track.durationMs / 1000 : JSONObject.NULL);
            JSONArray thumbs = new JSONArray();
            if (track.thumbUrl != null && !track.thumbUrl.isEmpty()) {
                JSONObject thumb = new JSONObject();
                thumb.put("url", track.thumbUrl);
                thumb.put("width", 544);
                thumb.put("height", 544);
                thumbs.put(thumb);
            }
            o.put("thumbs", thumbs);
            o.put("track_nr", JSONObject.NULL);
            o.put("plays", JSONObject.NULL);
            o.put("explicit", track.explicit);
        } catch (Exception ignored) {
        }
        return o;
    }

    public static Track trackFromJson(JSONObject o) {
        if (o == null) return null;
        Track track = new Track();
        track.videoId = o.optString("id", "");
        if (track.videoId.length() != 11) return null;
        track.title = o.optString("title", "");
        JSONArray artists = o.optJSONArray("artists");
        if (artists != null && artists.length() > 0) {
            JSONObject artist = artists.optJSONObject(0);
            if (artist != null) {
                track.artist = artist.optString("name", "");
                track.channelId = artist.isNull("id") ? null : artist.optString("id", null);
            }
        }
        JSONObject album = o.optJSONObject("album");
        if (album != null) track.album = album.optString("name", "");
        if (!o.isNull("duration")) track.durationMs = o.optLong("duration") * 1000;
        JSONArray thumbs = o.optJSONArray("thumbs");
        if (thumbs != null && thumbs.length() > 0) {
            JSONObject thumb = thumbs.optJSONObject(thumbs.length() - 1);
            if (thumb != null) track.thumbUrl = thumb.optString("url", "");
        }
        track.explicit = o.optBoolean("explicit");
        return track;
    }
}
