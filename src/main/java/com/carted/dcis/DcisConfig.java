package com.carted.dcis;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class DcisConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve("dcis-bridge.json");

    public String wsUrl = "";
    public String secret = "";
    public String prefix = "[Discord]";
    public String discordView = "on";
    public String discordUser = "";
    public String watermarkText = "";
    public String activeFrequency = "1";
    public Map<String, String> frequencyChannels = new LinkedHashMap<>();
    public Map<String, String> serverChannels = new LinkedHashMap<>();
    public List<String> watchKeywords = new ArrayList<>();
    public float watchdogLowHp = 6.0f;
    public double watchdogPlayerRadius = 24.0;
    public Map<String, Boolean> features = new LinkedHashMap<>();

    public static final String[] SNAP_FEATURES = {
        "snap", "clean_snap", "before_after", "card", "remote_snap",
        "auto_death_snap", "timelapse", "cctv", "snap_360", "day_cycle",
        "pano", "orbit", "burst", "replay", "sentry", "poster",
        "filter_snap", "mugshot", "skin", "cutout", "dualsnap",
        "watermark", "cam_tripod", "map_snap", "rip", "critique"
    };

    public static final String[] CHAOS_FEATURES = {
        "chaos", "chaos_extreme", "chaos_macros"
    };

    public static final String[] HUD_FEATURES = {
        "img_viewer", "ref_canvas", "qr_hud", "voice_note", "alerts",
        "sticky_notes", "bossbar_chat", "soundboard", "tts", "score_ticker",
        "price_ticker", "music_hud", "vc_hud", "friend_hud", "timer",
        "typing_indicator", "reaction_toast", "webhook_mirror"
    };

    public static final String[] WEB_FEATURES = {
        "irl_weather", "sky_radar", "aurora", "wiki", "translate",
        "logdump", "ai_ask", "color_gradient"
    };

    public static final String[] UTILITY_FEATURES = {
        "loc", "item_lore", "radar", "watchdog", "mention_catcher",
        "telemetry", "polls", "todo", "clipboard", "control_deck",
        "channels_freq", "auto_router", "presence", "vault", "recap",
        "wiki_log", "history"
    };

    public static final String[] SYNC_FEATURES = {
        "waypoints", "holo_notes", "multi_client"
    };

    public void ensureDefaults() {
        if (features == null) features = new LinkedHashMap<>();
        if (frequencyChannels == null) frequencyChannels = new LinkedHashMap<>();
        if (serverChannels == null) serverChannels = new LinkedHashMap<>();
        if (watchKeywords == null) watchKeywords = new ArrayList<>();
        if (discordUser == null) discordUser = "";

        addDefaults(SNAP_FEATURES);
        addDefaults(CHAOS_FEATURES);
        addDefaults(HUD_FEATURES);
        addDefaults(WEB_FEATURES);
        addDefaults(UTILITY_FEATURES);
        addDefaults(SYNC_FEATURES);

        for (int i = 1; i <= 5; i++) {
            frequencyChannels.putIfAbsent(String.valueOf(i), "");
        }
    }

    private void addDefaults(String[] keys) {
        for (String key : keys) {
            features.putIfAbsent(key, false);
        }
    }

    public boolean isEnabled(String key) {
        return Boolean.TRUE.equals(features.get(key));
    }

    public boolean setFeature(String key, boolean enabled) {
        if (!features.containsKey(key)) return false;
        features.put(key, enabled);
        save();
        return true;
    }

    public boolean setGroup(String group, boolean enabled) {
        String g = group.toLowerCase();
        String[] list = switch (g) {
            case "snaps", "snap" -> SNAP_FEATURES;
            case "chaos" -> CHAOS_FEATURES;
            case "hud", "media" -> HUD_FEATURES;
            case "web", "api" -> WEB_FEATURES;
            case "utility", "util" -> UTILITY_FEATURES;
            case "sync" -> SYNC_FEATURES;
            case "all" -> null;
            default -> new String[0];
        };
        if ("all".equals(g)) {
            for (String key : features.keySet()) {
                features.put(key, enabled);
            }
            save();
            return true;
        }
        if (list.length == 0) return false;
        for (String key : list) {
            features.put(key, enabled);
        }
        save();
        return true;
    }

    public void disableAll() {
        for (String key : features.keySet()) {
            features.put(key, false);
        }
        save();
    }

    public String getActiveChannelId() {
        if (isEnabled("channels_freq")) {
            String ch = frequencyChannels.getOrDefault(activeFrequency, "");
            if (ch != null && !ch.isBlank()) return ch.trim();
        }
        return "";
    }

    public static DcisConfig load() {
        DcisConfig cfg = new DcisConfig();
        if (Files.exists(CONFIG_PATH)) {
            try {
                String raw = Files.readString(CONFIG_PATH);
                DcisConfig parsed = GSON.fromJson(raw, DcisConfig.class);
                if (parsed != null) cfg = parsed;
            } catch (Exception e) {
                DcisClientMod.LOGGER.warn("[DCIS] Could not read config, using defaults: {}", e.getMessage());
            }
        }
        cfg.ensureDefaults();
        cfg.save();
        return cfg;
    }

    public void save() {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            Files.writeString(CONFIG_PATH, GSON.toJson(this));
        } catch (IOException e) {
            DcisClientMod.LOGGER.warn("[DCIS] Could not save config: {}", e.getMessage());
        }
    }
}
