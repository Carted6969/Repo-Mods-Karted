package com.carted.dcis;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;

public class DcisSocketClient {
    private final HttpClient http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build();

    private volatile WebSocket ws;
    private volatile boolean connecting = false;
    private long lastAttemptMs = 0;

    public boolean isConnected() {
        return ws != null;
    }

    public void reconnect() {
        close();
        lastAttemptMs = 0;
        connectIfNeeded();
    }

    public void close() {
        WebSocket old = ws;
        ws = null;
        if (old != null) {
            try {
                old.sendClose(WebSocket.NORMAL_CLOSURE, "reload");
            } catch (Exception ignored) {}
        }
    }

    public void connectIfNeeded() {
        if (ws != null || connecting) return;
        long now = System.currentTimeMillis();
        if (now - lastAttemptMs < 5000) return;
        lastAttemptMs = now;

        String url = DcisClientMod.config.wsUrl;
        if (url == null || url.isBlank()) return;

        connecting = true;
        http.newWebSocketBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .buildAsync(URI.create(url.trim()), new Listener())
            .whenComplete((socket, err) -> {
                connecting = false;
                if (err != null) {
                    DcisClientMod.LOGGER.warn("[DCIS] Could not connect to {}: {}", url, err.getMessage());
                    ws = null;
                    return;
                }
                ws = socket;
                sendAuth();
            });
    }

    public void sendAuth() {
        Minecraft mc = Minecraft.getInstance();
        String playerName = mc.player != null ? mc.player.getName().getString() : mc.getUser().getName();

        JsonObject pkt = new JsonObject();
        pkt.addProperty("type", "auth");
        pkt.addProperty("secret", DcisClientMod.config.secret);
        pkt.addProperty("player", playerName);
        pkt.addProperty("discordUser", DcisClientMod.config.discordUser == null ? "" : DcisClientMod.config.discordUser);
        String ch = DcisClientMod.config.getActiveChannelId();
        if (!ch.isBlank()) pkt.addProperty("channelId", ch);
        pkt.add("features", featuresJson());
        send(pkt);
    }

    public void syncFeatures() {
        JsonObject pkt = new JsonObject();
        pkt.addProperty("type", "features_sync");
        pkt.addProperty("discordUser", DcisClientMod.config.discordUser == null ? "" : DcisClientMod.config.discordUser);
        String ch = DcisClientMod.config.getActiveChannelId();
        if (!ch.isBlank()) pkt.addProperty("channelId", ch);
        pkt.add("features", featuresJson());
        send(pkt);
    }

    private JsonObject featuresJson() {
        JsonObject f = new JsonObject();
        for (Map.Entry<String, Boolean> e : DcisClientMod.config.features.entrySet()) {
            f.addProperty(e.getKey(), Boolean.TRUE.equals(e.getValue()));
        }
        return f;
    }

    public void send(JsonObject obj) {
        WebSocket socket = ws;
        if (socket == null) return;
        try {
            socket.sendText(obj.toString(), true);
        } catch (Exception e) {
            DcisClientMod.LOGGER.warn("[DCIS] Send failed: {}", e.getMessage());
            ws = null;
        }
    }

    private class Listener implements WebSocket.Listener {
        private final StringBuilder buf = new StringBuilder();

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            buf.append(data);
            if (last) {
                String payload = buf.toString();
                buf.setLength(0);
                handleIncoming(payload);
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            ws = null;
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            ws = null;
        }
    }

    private void handleIncoming(String raw) {
        JsonObject msg;
        try {
            msg = JsonParser.parseString(raw).getAsJsonObject();
        } catch (Exception e) {
            return;
        }

        String type = msg.has("type") ? msg.get("type").getAsString() : "";
        Minecraft mc = Minecraft.getInstance();
        DcisConfig cfg = DcisClientMod.config;
        DcisChaosState st = DcisClientMod.chaos;

        mc.execute(() -> {
            switch (type) {
                case "authed" -> DcisClientMod.localMsg("Connected to Discord bridge.");

                case "error", "system" -> DcisClientMod.localMsg(str(msg, "text"));

                case "discord_chat" -> {
                    String author = str(msg, "author");
                    String text = str(msg, "text");
                    boolean mention = msg.has("mention") && msg.get("mention").getAsBoolean();

                    if ("off".equalsIgnoreCase(cfg.discordView)) return;
                    if ("mentions".equalsIgnoreCase(cfg.discordView) && !mention) return;

                    if (st.isActive(st.redactUntil)) {
                        text = redactText(text);
                    }

                    String line = cfg.prefix + " <" + author + "> " + text;
                    if (cfg.isEnabled("bossbar_chat")) {
                        st.bossbarText = line;
                        st.bossbarUntil = System.currentTimeMillis() + 5000;
                    } else if (mc.player != null) {
                        mc.player.displayClientMessage(Component.literal(line), false);
                    }

                    if (mention && mc.player != null) {
                        mc.player.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, 1.0f, 1.2f);
                    }
                    if (cfg.isEnabled("tts")) {
                        mc.getNarrator().sayNow(author + " says " + text);
                    }
                }

                case "toast" -> {
                    mc.getToastManager().addToast(SystemToast.multiline(
                        mc, SystemToast.SystemToastId.NARRATOR_TOGGLE,
                        Component.literal(str(msg, "title")),
                        Component.literal(str(msg, "desc"))
                    ));
                }

                case "alert" -> {
                    if (!cfg.isEnabled("alerts")) return;
                    mc.gui.setTitle(Component.literal(str(msg, "title")));
                    mc.gui.setSubtitle(Component.literal(str(msg, "subtitle")));
                    if (mc.player != null) mc.player.playSound(SoundEvents.NOTE_BLOCK_BELL.value(), 1.0f, 1.0f);
                }

                case "pin" -> {
                    if (!cfg.isEnabled("sticky_notes")) return;
                    st.stickyNote = str(msg, "text");
                }

                case "sfx" -> {
                    if (!cfg.isEnabled("soundboard") || mc.player == null) return;
                    playNamedSfx(mc, str(msg, "name"));
                }

                case "clipboard" -> {
                    if (!cfg.isEnabled("clipboard")) return;
                    mc.keyboardHandler.setClipboard(str(msg, "text"));
                    DcisClientMod.localMsg("Loaded Discord text into clipboard.");
                }

                case "beam" -> {
                    if (!cfg.isEnabled("waypoints")) return;
                    st.waypoints.add(new DcisChaosState.Waypoint(
                        msg.get("x").getAsDouble(),
                        msg.get("y").getAsDouble(),
                        msg.get("z").getAsDouble(),
                        str(msg, "label"),
                        System.currentTimeMillis() + 120000
                    ));
                    DcisClientMod.localMsg("Waypoint placed: " + str(msg, "label"));
                }

                case "holo" -> {
                    if (!cfg.isEnabled("holo_notes") || mc.player == null) return;
                    String text = str(msg, "text");
                    if ("clear".equalsIgnoreCase(text)) {
                        st.holoNotes.clear();
                        DcisClientMod.localMsg("Cleared AR notes.");
                    } else {
                        var look = mc.player.getLookAngle();
                        st.holoNotes.add(new DcisChaosState.HoloNote(
                            mc.player.getX() + look.x * 3.0,
                            mc.player.getEyeY() + look.y * 3.0,
                            mc.player.getZ() + look.z * 3.0,
                            text
                        ));
                        DcisClientMod.localMsg("Placed AR note: " + text);
                    }
                }

                case "timer" -> {
                    if (!cfg.isEnabled("timer")) return;
                    int secs = msg.get("seconds").getAsInt();
                    st.timerLabel = str(msg, "label");
                    st.timerEndMs = System.currentTimeMillis() + secs * 1000L;
                }

                case "ticker" -> st.tickerText = str(msg, "text");

                case "typing" -> {
                    if (!cfg.isEnabled("typing_indicator")) return;
                    st.typingUser = str(msg, "user");
                    st.typingUntil = System.currentTimeMillis() + 5000;
                }

                case "reaction" -> {
                    if (!cfg.isEnabled("reaction_toast") || mc.player == null) return;
                    mc.player.displayClientMessage(
                        Component.literal(cfg.prefix + " " + str(msg, "user") + " reacted :" + str(msg, "emoji") + ":"),
                        true
                    );
                }

                case "vc_hud" -> {
                    if (!cfg.isEnabled("vc_hud")) return;
                    st.vcChannel = str(msg, "channel");
                    List<String> list = new ArrayList<>();
                    if (msg.has("members") && msg.get("members").isJsonArray()) {
                        for (JsonElement el : msg.getAsJsonArray("members")) list.add(el.getAsString());
                    }
                    st.vcMembers = list;
                }

                case "music_hud" -> {
                    if (!cfg.isEnabled("music_hud")) return;
                    st.musicTitle = str(msg, "title");
                    st.musicArtist = str(msg, "artist");
                }

                case "friend_hud" -> {
                    if (!cfg.isEnabled("friend_hud")) return;
                    List<String> lines = new ArrayList<>();
                    if (msg.has("friends") && msg.get("friends").isJsonArray()) {
                        for (JsonElement el : msg.getAsJsonArray("friends")) {
                            JsonObject f = el.getAsJsonObject();
                            lines.add(str(f, "player") + " | " + str(f, "server") + " (" + str(f, "dim") + ")");
                        }
                    }
                    st.friendLines = lines;
                }

                case "ping_3d" -> {
                    if (!cfg.isEnabled("multi_client")) return;
                    st.waypoints.add(new DcisChaosState.Waypoint(
                        msg.get("x").getAsDouble(),
                        msg.get("y").getAsDouble(),
                        msg.get("z").getAsDouble(),
                        str(msg, "label"),
                        System.currentTimeMillis() + 30000
                    ));
                    if (mc.player != null) mc.player.playSound(SoundEvents.NOTE_BLOCK_CHIME.value(), 1.0f, 1.4f);
                }

                case "tour" -> {
                    if (!cfg.isEnabled("multi_client")) return;
                    st.tourTrail.clear();
                    if (msg.has("points") && msg.get("points").isJsonArray()) {
                        for (JsonElement el : msg.getAsJsonArray("points")) {
                            JsonArray a = el.getAsJsonArray();
                            st.tourTrail.add(new double[]{a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble()});
                        }
                    }
                    DcisClientMod.localMsg("Loaded tour trail (" + st.tourTrail.size() + " points).");
                }

                case "image_hud" -> {
                    String mode = str(msg, "mode");
                    long dur = msg.has("durationMs") ? msg.get("durationMs").getAsLong() : 5000L;
                    float scale = msg.has("scale") ? msg.get("scale").getAsFloat() : 1.0f;
                    DcisClientMod.media.showHudImage(mc, str(msg, "data"), mode, dur, scale);
                }

                case "voice_note" -> {
                    if (!cfg.isEnabled("voice_note")) return;
                    DcisClientMod.media.playWavAsync(str(msg, "data"));
                }

                case "irl_weather" -> {
                    if (!cfg.isEnabled("irl_weather")) return;
                    String w = str(msg, "weather");
                    st.skyOverride = w;
                    if ("snow".equals(w)) st.blizzardUntil = System.currentTimeMillis() + 30000;
                }

                case "sky_radar" -> {
                    if (!cfg.isEnabled("sky_radar") || mc.player == null || mc.level == null) return;
                    for (int i = -10; i <= 10; i++) {
                        mc.level.addParticle(ParticleTypes.END_ROD,
                            mc.player.getX() + i * 2.0, mc.player.getY() + 30, mc.player.getZ() + i, 0, 0, 0);
                    }
                }

                case "aurora" -> {
                    if (!cfg.isEnabled("aurora")) return;
                    st.auroraKp = msg.has("kp") ? msg.get("kp").getAsFloat() : 3.0f;
                    st.auroraUntil = System.currentTimeMillis() + 60000;
                }

                case "cam_tripod" -> {
                    if (!cfg.isEnabled("cam_tripod") || mc.player == null) return;
                    mc.player.setYRot(msg.get("yaw").getAsFloat());
                    mc.player.setXRot(msg.get("pitch").getAsFloat());
                }

                case "remote_snap" -> {
                    String mode = msg.has("mode") ? str(msg, "mode") : "normal";
                    boolean ok = "dualsnap".equals(mode) ? cfg.isEnabled("dualsnap") : cfg.isEnabled("remote_snap");
                    if (!ok) return;
                    DcisClientMod.media.captureAndSend(mc, mode, str(msg, "caption"), false, null, null, str(msg, "requestId"));
                }

                case "deck_action" -> {
                    if (!cfg.isEnabled("control_deck")) return;
                    handleDeckAction(mc, str(msg, "action"));
                }

                case "chaos" -> {
                    if (!cfg.isEnabled("chaos")) return;
                    handleChaos(mc, msg);
                }
            }
        });
    }

    private void handleDeckAction(Minecraft mc, String action) {
        switch (action) {
            case "snap" -> DcisClientMod.media.captureAndSend(mc, "normal", "Deck Snap", false, null, null, null);
            case "clean" -> DcisClientMod.media.captureAndSend(mc, "normal", "Deck Clean Snap", true, null, null, null);
            case "chaos" -> {
                boolean next = !DcisClientMod.config.isEnabled("chaos");
                DcisClientMod.config.setFeature("chaos", next);
                if (!next) DcisClientMod.chaos.clearChaos();
                syncFeatures();
                DcisClientMod.localMsg("Chaos Mode: " + (next ? "ON" : "OFF"));
            }
            case "view" -> {
                String cur = DcisClientMod.config.discordView;
                DcisClientMod.config.discordView = "on".equals(cur) ? "mentions" : ("mentions".equals(cur) ? "off" : "on");
                DcisClientMod.config.save();
                DcisClientMod.localMsg("Discord view: " + DcisClientMod.config.discordView);
            }
            case "telemetry" -> DcisClientMod.scanner.sendTelemetry(mc);
        }
    }

    private void handleChaos(Minecraft mc, JsonObject msg) {
        if (mc.player == null || mc.level == null) return;
        String action = str(msg, "action");
        long now = System.currentTimeMillis();
        DcisChaosState st = DcisClientMod.chaos;

        switch (action) {
            case "creeper" -> mc.player.playSound(SoundEvents.CREEPER_PRIMED, 1.5f, 1.0f);
            case "guardian" -> {
                mc.player.playSound(SoundEvents.ELDER_GUARDIAN_CURSE, 1.2f, 1.0f);
                mc.level.addParticle(ParticleTypes.ELDER_GUARDIAN, mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(), 0, 0, 0);
            }
            case "warden" -> mc.player.playSound(SoundEvents.WARDEN_HEARTBEAT, 1.4f, 1.0f);
            case "flashbang" -> {
                st.flashbangUntil = now + 3000;
                mc.player.playSound(SoundEvents.AMETHYST_BLOCK_CHIME, 1.5f, 2.0f);
            }
            case "shuffle" -> st.shuffleUntil = now + 4000;
            case "drop" -> {
                if (DcisClientMod.config.isEnabled("chaos_extreme")) {
                    mc.player.drop(false);
                }
            }
            case "bonk" -> {
                mc.player.playSound(SoundEvents.PLAYER_HURT, 1.2f, 1.0f);
                st.panicUntil = now + 1200;
            }
            case "jump" -> mc.player.jumpFromGround();
            case "f5" -> {
                st.f5Until = now + 5000;
                mc.options.setCameraType(CameraType.THIRD_PERSON_FRONT);
            }
            case "quake" -> {
                if (st.savedFov < 0) st.savedFov = mc.options.fov().get();
                mc.options.fov().set(110);
                st.quakeUntil = now + 6000;
            }
            case "blind" -> {
                if (st.savedRenderDistance < 0) st.savedRenderDistance = mc.options.renderDistance().get();
                mc.options.renderDistance().set(2);
                st.blindUntil = now + 8000;
            }
            case "drunk" -> st.drunkUntil = now + 6000;
            case "flip" -> st.flipUntil = now + 8000;
            case "invert" -> st.invertUntil = now + 6000;
            case "heavy" -> {
                if (st.savedSensitivity < 0) st.savedSensitivity = mc.options.sensitivity().get();
                mc.options.sensitivity().set(0.08);
                st.heavyUntil = now + 5000;
            }
            case "hyper" -> {
                if (st.savedSensitivity < 0) st.savedSensitivity = mc.options.sensitivity().get();
                mc.options.sensitivity().set(1.0);
                st.hyperUntil = now + 5000;
            }
            case "blueprint" -> st.blueprintUntil = now + 8000;
            case "sonar" -> st.sonarUntil = now + 10000;
            case "panic" -> {
                st.panicUntil = now + 8000;
                mc.player.playSound(SoundEvents.WARDEN_HEARTBEAT, 1.2f, 1.1f);
            }
            case "vanishhud" -> {
                if (!st.hidGuiForChaos) {
                    st.savedHideGui = mc.options.hideGui;
                    st.hidGuiForChaos = true;
                }
                mc.options.hideGui = true;
                st.vanishHudUntil = now + 10000;
            }
            case "toast" -> mc.getToastManager().addToast(SystemToast.multiline(
                mc, SystemToast.SystemToastId.NARRATOR_TOGGLE,
                Component.literal(str(msg, "title")),
                Component.literal(str(msg, "desc"))
            ));
            case "fakemsg" -> mc.player.displayClientMessage(Component.literal(str(msg, "value")), false);
            case "fakekick" -> {
                st.fakeKickReason = str(msg, "value").isBlank() ? "Connection Lost: Timed out" : str(msg, "value");
                st.fakeKickUntil = now + 2200;
            }
            case "crack" -> {
                mc.player.playSound(SoundEvents.ITEM_BREAK.value(), 1.3f, 1.0f);
                for (int i = 0; i < 12; i++) {
                    mc.level.addParticle(ParticleTypes.CRIT, mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(),
                        (Math.random() - 0.5) * 0.4, 0.2, (Math.random() - 0.5) * 0.4);
                }
            }
            case "ghost" -> {
                var look = mc.player.getLookAngle();
                double gx = mc.player.getX() + look.x * 2.5;
                double gy = mc.player.getY() + 1.0;
                double gz = mc.player.getZ() + look.z * 2.5;
                for (int i = 0; i < 20; i++) {
                    mc.level.addParticle(ParticleTypes.LARGE_SMOKE, gx, gy, gz,
                        (Math.random() - 0.5) * 0.2, 0.1, (Math.random() - 0.5) * 0.2);
                }
                mc.player.playSound(SoundEvents.ENDERMAN_SCREAM, 1.2f, 0.9f);
            }
            case "redact" -> st.redactUntil = now + 20000;
            case "blizzard" -> st.blizzardUntil = now + 12000;
            case "sky" -> st.skyOverride = str(msg, "value");
            case "handscale" -> {
                st.handScaleMode = str(msg, "value").isBlank() ? "big" : str(msg, "value");
                st.handScaleUntil = now + 10000;
            }
            case "breach" -> {
                st.breachUntil = now + 10000;
                mc.player.playSound(SoundEvents.BELL_RESONATE, 1.2f, 0.8f);
                mc.player.displayClientMessage(Component.literal("[SYSTEM] CONTAINMENT BREACH DETECTED"), false);
            }
            case "blackout" -> {
                st.blackoutUntil = now + 8000;
                mc.player.playSound(SoundEvents.BEACON_DEACTIVATE, 1.3f, 0.6f);
            }
            case "macro_boom" -> {
                mc.player.playSound(SoundEvents.GENERIC_EXPLODE.value(), 1.0f, 0.9f);
                mc.level.addParticle(ParticleTypes.EXPLOSION, mc.player.getX(), mc.player.getY() + 1, mc.player.getZ(), 0, 0, 0);
            }
            case "vote_bar" -> {
                int secs = msg.has("seconds") ? msg.get("seconds").getAsInt() : 15;
                st.voteBarDurationMs = secs * 1000L;
                st.voteBarUntil = now + st.voteBarDurationMs;
                st.voteBarLabel = str(msg, "label");
            }
        }
    }

    private void playNamedSfx(Minecraft mc, String name) {
        SoundEvent ev = switch (name.toLowerCase()) {
            case "alarm" -> SoundEvents.BELL_RESONATE;
            case "thunder" -> SoundEvents.LIGHTNING_BOLT_THUNDER;
            case "cave" -> SoundEvents.AMBIENT_CAVE.value();
            case "warden" -> SoundEvents.WARDEN_HEARTBEAT;
            case "beacon" -> SoundEvents.BEACON_ACTIVATE;
            case "portal" -> SoundEvents.PORTAL_TRAVEL;
            case "ping" -> SoundEvents.EXPERIENCE_ORB_PICKUP;
            default -> SoundEvents.BELL_BLOCK;
        };
        mc.player.playSound(ev, 1.1f, 1.0f);
    }

    private String redactText(String text) {
        String[] words = text.split(" ");
        for (int i = 0; i < words.length; i++) {
            if (i % 2 == 1) words[i] = "[REDACTED]";
        }
        return String.join(" ", words);
    }

    private String str(JsonObject obj, String key) {
        return obj.has(key) && !obj.get(key).isJsonNull() ? obj.get(key).getAsString() : "";
    }
}
