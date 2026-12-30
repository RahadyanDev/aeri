package id.rahadev.aeri;

import android.graphics.Color;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Theme presets and the Aeri themes marketplace (themes.aerimusic.app),
 * applying the subset Android supports: accent, background solids, text dim.
 */
public class Themes {
    public static class Preset {
        public String id;
        public String name;
        public String blurb = "";
        public int accent;          // 0 = from cover art
        public int bgDark;
        public int surfaceDark;
        public int bgLight;
        public int surfaceLight;
        public int textDimDark;
        public boolean animatedBackdrop = true;

        public Preset(String id, String name, int accent, int bgDark, int surfaceDark,
                      int bgLight, int surfaceLight, int textDimDark) {
            this.id = id;
            this.name = name;
            this.accent = accent;
            this.bgDark = bgDark;
            this.surfaceDark = surfaceDark;
            this.bgLight = bgLight;
            this.surfaceLight = surfaceLight;
            this.textDimDark = textDimDark;
        }
    }

    /** Bundled presets; Aeri/Classic mirror the desktop defaults. */
    public static List<Preset> bundled() {
        List<Preset> presets = new ArrayList<>();
        presets.add(new Preset("aeri", "Aeri", 0,
                0xFF0C0A0E, 0xFF1C1820, 0xFFF6F4F8, 0xFFFCFBFD, 0xFFB2ACBA));
        presets.add(new Preset("classic", "Classic", 0xFFFF3048,
                0xFF0C0A0E, 0xFF1C1820, 0xFFF6F4F8, 0xFFFCFBFD, 0xFFB2ACBA));
        presets.add(new Preset("midnight", "Midnight", 0xFF6C8CFF,
                0xFF070B16, 0xFF101827, 0xFFF2F5FB, 0xFFFFFFFF, 0xFF9FB0CC));
        presets.add(new Preset("forest", "Forest", 0xFF3ECF8E,
                0xFF07120C, 0xFF10201A, 0xFFF2F8F4, 0xFFFFFFFF, 0xFF9CC4AE));
        presets.add(new Preset("sunset", "Sunset", 0xFFFF8A3D,
                0xFF160B07, 0xFF271812, 0xFFFBF4EF, 0xFFFFFFFF, 0xFFCCAA9C));
        presets.add(new Preset("grape", "Grape", 0xFFB45CFF,
                0xFF100716, 0xFF1D1029, 0xFFF6F1FB, 0xFFFFFFFF, 0xFFBCA3CC));
        presets.add(new Preset("mono", "Mono", 0xFFFFFFFF,
                0xFF000000, 0xFF141414, 0xFFF4F4F4, 0xFFFFFFFF, 0xFFAAAAAA));
        presets.add(new Preset("ocean", "Ocean", 0xFF22C3D6,
                0xFF04141A, 0xFF0B222B, 0xFFEFF8FA, 0xFFFFFFFF, 0xFF93B8C4));
        return presets;
    }

    public static Preset byId(String id) {
        for (Preset preset : bundled()) {
            if (preset.id.equals(id)) return preset;
        }
        return bundled().get(0);
    }

    /** Top marketplace themes, with their full body ready to apply. */
    public static List<Preset> marketplace() throws Exception {
        JSONObject resp = getJson("https://themes.aerimusic.app/api/themes"
                + "?sort=popular&page=0&limit=32");
        List<Preset> out = new ArrayList<>();
        JSONArray items = resp.optJSONArray("items");
        if (items == null) return out;
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            JSONObject body = item.optJSONObject("body");
            if (body == null) continue;
            Preset preset = fromBody(item.optString("slug", ""), item.optString("name", ""), body);
            preset.blurb = item.optString("blurb", "");
            out.add(preset);
        }
        return out;
    }

    public static Preset fromBody(String id, String name, JSONObject body) {
        Preset base = bundled().get(0);
        int accent = base.accent;
        String accentValue = body.optString("accent", "");
        if (accentValue.startsWith("#")) accent = parseColor(accentValue, accent);
        int bgDark = base.bgDark;
        int bgLight = base.bgLight;
        JSONObject background = body.optJSONObject("background");
        if (background != null) {
            String solid = background.optString("solid", "");
            if (solid.startsWith("#")) bgDark = parseColor(solid, bgDark);
            String solidLight = background.optString("solid_light", "");
            if (solidLight.startsWith("#")) bgLight = parseColor(solidLight, bgLight);
        }
        int textDim = base.textDimDark;
        JSONObject app = body.optJSONObject("app");
        if (app != null) {
            String dim = app.optString("text_dim", "");
            if (dim.startsWith("#")) textDim = parseColor(dim, textDim);
        }
        Preset preset = new Preset(id, name.isEmpty() ? id : name, accent,
                bgDark, lighten(bgDark, 0.08f), bgLight, lighten(bgLight, 0.02f), textDim);
        return preset;
    }

    public static JSONObject presetToJson(Preset preset) {
        JSONObject o = new JSONObject();
        try {
            o.put("id", preset.id);
            o.put("name", preset.name);
            o.put("accent", preset.accent);
            o.put("bgDark", preset.bgDark);
            o.put("surfaceDark", preset.surfaceDark);
            o.put("bgLight", preset.bgLight);
            o.put("surfaceLight", preset.surfaceLight);
            o.put("textDimDark", preset.textDimDark);
        } catch (Exception ignored) {
        }
        return o;
    }

    public static Preset presetFromJson(JSONObject o) {
        Preset base = bundled().get(0);
        return new Preset(o.optString("id", "custom"), o.optString("name", "Custom"),
                o.optInt("accent", base.accent),
                o.optInt("bgDark", base.bgDark), o.optInt("surfaceDark", base.surfaceDark),
                o.optInt("bgLight", base.bgLight), o.optInt("surfaceLight", base.surfaceLight),
                o.optInt("textDimDark", base.textDimDark));
    }

    private static int parseColor(String hex, int fallback) {
        try {
            return Color.parseColor(hex);
        } catch (Exception e) {
            return fallback;
        }
    }

    private static int lighten(int color, float amount) {
        int r = Color.red(color), g = Color.green(color), b = Color.blue(color);
        r = Math.min(255, r + (int) ((255 - r) * amount));
        g = Math.min(255, g + (int) ((255 - g) * amount));
        b = Math.min(255, b + (int) ((255 - b) * amount));
        return Color.rgb(r, g, b);
    }

    private static JSONObject getJson(String url) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        conn.setRequestProperty("User-Agent", "Aeri Android (RahadyanDev/aeri)");
        StringBuilder sb = new StringBuilder();
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
        String line;
        while ((line = reader.readLine()) != null) sb.append(line);
        reader.close();
        return new JSONObject(sb.toString());
    }
}
