package com.carted.dcis;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.levelgen.Heightmap;

import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

public class DcisMediaManager {
    public static class HudImage {
        public ResourceLocation texId;
        public int width;
        public int height;
        public String mode;
        public long expiresAt;
        public float scale;
    }

    public HudImage activeHudImage = null;
    private int textureCounter = 0;

    private final Deque<String> replayBuffer = new ArrayDeque<>();
    private int[] lastSentrySample = null;

    public void captureRaw(Minecraft mc, boolean hideHud, String filter, Consumer<String> onBase64) {
        mc.execute(() -> {
            boolean prevHide = mc.options.hideGui;
            if (hideHud) mc.options.hideGui = true;

            Screenshot.takeScreenshot(mc.getMainRenderTarget(), image -> {
                if (hideHud) mc.execute(() -> mc.options.hideGui = prevHide);
                CompletableFuture.runAsync(() -> {
                    try (NativeImage img = image) {
                        if (filter != null && !filter.isBlank()) {
                            applyFilter(img, filter.toLowerCase());
                        }
                        if (DcisClientMod.config.isEnabled("watermark") && !DcisClientMod.config.watermarkText.isBlank()) {
                            stampCornerTag(img);
                        }
                        Path tmp = Files.createTempFile("dcis-snap-", ".png");
                        img.writeToFile(tmp);
                        byte[] bytes = Files.readAllBytes(tmp);
                        Files.deleteIfExists(tmp);
                        String b64 = Base64.getEncoder().encodeToString(bytes);
                        DcisClientMod.scanner.snapsTaken++;
                        onBase64.accept(b64);
                    } catch (Exception e) {
                        DcisClientMod.LOGGER.warn("[DCIS] Screenshot encode failed: {}", e.getMessage());
                    }
                });
            });
        });
    }

    public void captureAndSend(Minecraft mc, String mode, String caption, boolean hideHud, String filter, String meta, String requestId) {
        String actualFilter = "cutout".equals(mode) ? "chroma" : filter;
        captureRaw(mc, hideHud, actualFilter, b64 -> {
            JsonObject pkt = new JsonObject();
            pkt.addProperty("type", "snap");
            pkt.addProperty("mode", mode);
            pkt.addProperty("caption", caption == null ? "" : caption);
            pkt.addProperty("image", b64);
            if (meta != null && !meta.isBlank()) pkt.addProperty("meta", meta);
            if (requestId != null && !requestId.isBlank()) pkt.addProperty("requestId", requestId);
            DcisClientMod.socket.send(pkt);
        });
    }

    public void sendMultiSnap(String mode, String caption, List<String> frames) {
        if (frames.isEmpty()) return;
        JsonObject pkt = new JsonObject();
        pkt.addProperty("type", "snap_multi");
        pkt.addProperty("mode", mode);
        pkt.addProperty("caption", caption);
        JsonArray arr = new JsonArray();
        for (String f : frames) arr.add(f);
        pkt.add("images", arr);
        DcisClientMod.socket.send(pkt);
    }

    public void pushReplayFrame(Minecraft mc) {
        captureRaw(mc, false, null, b64 -> {
            synchronized (replayBuffer) {
                replayBuffer.addLast(b64);
                while (replayBuffer.size() > 6) replayBuffer.removeFirst();
            }
        });
    }

    public void dumpReplay() {
        List<String> copy;
        synchronized (replayBuffer) {
            copy = new ArrayList<>(replayBuffer);
        }
        if (copy.isEmpty()) {
            DcisClientMod.localMsg("Replay buffer is empty. Wait a few seconds with replay enabled.");
            return;
        }
        sendMultiSnap("replay", "5-Second Instant Replay", copy);
        DcisClientMod.localMsg("Sent " + copy.size() + " replay frames to Discord.");
    }

    public void checkSentryMotion(Minecraft mc) {
        mc.execute(() -> Screenshot.takeScreenshot(mc.getMainRenderTarget(), image -> {
            CompletableFuture.runAsync(() -> {
                try (NativeImage img = image) {
                    int w = img.getWidth();
                    int h = img.getHeight();
                    int cols = 16;
                    int rows = 9;
                    int[] sample = new int[cols * rows];
                    int idx = 0;
                    for (int r = 0; r < rows; r++) {
                        int py = (r * h) / rows;
                        for (int c = 0; c < cols; c++) {
                            int px = (c * w) / cols;
                            int argb = img.getPixel(px, py);
                            int lum = (((argb >> 16) & 0xFF) + ((argb >> 8) & 0xFF) + (argb & 0xFF)) / 3;
                            sample[idx++] = lum;
                        }
                    }
                    boolean changed = false;
                    if (lastSentrySample != null && lastSentrySample.length == sample.length) {
                        int diffSum = 0;
                        for (int i = 0; i < sample.length; i++) {
                            diffSum += Math.abs(sample[i] - lastSentrySample[i]);
                        }
                        if ((diffSum / sample.length) > 14) changed = true;
                    }
                    lastSentrySample = sample;
                    if (changed) {
                        Path tmp = Files.createTempFile("dcis-sentry-", ".png");
                        img.writeToFile(tmp);
                        byte[] bytes = Files.readAllBytes(tmp);
                        Files.deleteIfExists(tmp);
                        JsonObject pkt = new JsonObject();
                        pkt.addProperty("type", "snap");
                        pkt.addProperty("mode", "normal");
                        pkt.addProperty("caption", "[SENTRY] Motion detected!");
                        pkt.addProperty("image", Base64.getEncoder().encodeToString(bytes));
                        DcisClientMod.socket.send(pkt);
                    }
                } catch (Exception e) {
                    DcisClientMod.LOGGER.warn("[DCIS] Sentry check error: {}", e.getMessage());
                }
            });
        }));
    }

    public void captureTopDownMap(Minecraft mc) {
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null) return;

        int radius = 32;
        int grid = radius * 2;
        int scale = 2;
        int size = grid * scale;
        int cx = player.getBlockX();
        int cz = player.getBlockZ();
        float yawRad = (float) Math.toRadians(player.getYRot());

        CompletableFuture.runAsync(() -> {
            try (NativeImage img = new NativeImage(size, size, false)) {
                for (int dz = -radius; dz < radius; dz++) {
                    for (int dx = -radius; dx < radius; dx++) {
                        int wx = cx + dx;
                        int wz = cz + dz;
                        int wy = level.getHeight(Heightmap.Types.WORLD_SURFACE, wx, wz) - 1;
                        BlockPos pos = new BlockPos(wx, wy, wz);
                        int rgb = level.getBlockState(pos).getMapColor(level, pos).col;
                        int argb = 0xFF000000 | (rgb & 0xFFFFFF);
                        int px = (dx + radius) * scale;
                        int py = (dz + radius) * scale;
                        for (int sy = 0; sy < scale; sy++) {
                            for (int sx = 0; sx < scale; sx++) {
                                img.setPixel(px + sx, py + sy, argb);
                            }
                        }
                    }
                }
                int mid = size / 2;
                for (int dy = -2; dy <= 2; dy++) {
                    for (int dx = -2; dx <= 2; dx++) {
                        img.setPixel(mid + dx, mid + dy, 0xFFFF2222);
                    }
                }
                for (int step = 3; step <= 9; step++) {
                    int ax = mid + (int) Math.round(-Math.sin(yawRad) * step);
                    int az = mid + (int) Math.round(Math.cos(yawRad) * step);
                    if (ax >= 0 && ax < size && az >= 0 && az < size) {
                        img.setPixel(ax, az, 0xFFFFFF00);
                    }
                }

                Path tmp = Files.createTempFile("dcis-map-", ".png");
                img.writeToFile(tmp);
                byte[] bytes = Files.readAllBytes(tmp);
                Files.deleteIfExists(tmp);

                JsonObject pkt = new JsonObject();
                pkt.addProperty("type", "snap");
                pkt.addProperty("mode", "card");
                pkt.addProperty("caption", "Top-Down Map (" + cx + ", " + cz + ")");
                pkt.addProperty("meta", "64x64 surface scan around " + cx + ", " + player.getBlockY() + ", " + cz);
                pkt.addProperty("image", Base64.getEncoder().encodeToString(bytes));
                DcisClientMod.socket.send(pkt);
            } catch (Exception e) {
                DcisClientMod.LOGGER.warn("[DCIS] Map snap failed: {}", e.getMessage());
            }
        });
    }

    private void applyFilter(NativeImage img, String filter) {
        int w = img.getWidth();
        int h = img.getHeight();

        // Local chroma-key background cutout (samples top-left corner, no external API)
        if ("chroma".equals(filter)) {
            int key = img.getPixel(2, 2);
            int kr = (key >>> 16) & 0xFF;
            int kg = (key >>> 8) & 0xFF;
            int kb = key & 0xFF;
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int argb = img.getPixel(x, y);
                    int r = (argb >>> 16) & 0xFF;
                    int g = (argb >>> 8) & 0xFF;
                    int b = argb & 0xFF;
                    int dist = Math.abs(r - kr) + Math.abs(g - kg) + Math.abs(b - kb);
                    if (dist < 68) {
                        img.setPixel(x, y, 0x00000000);
                    }
                }
            }
            return;
        }

        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int argb = img.getPixel(x, y);
                int a = (argb >>> 24) & 0xFF;
                int r = (argb >>> 16) & 0xFF;
                int g = (argb >>> 8) & 0xFF;
                int b = argb & 0xFF;
                int lum = (r * 30 + g * 59 + b * 11) / 100;

                switch (filter) {
                    case "noir" -> {
                        int c = Math.min(255, Math.max(0, (int) ((lum - 128) * 1.35 + 128)));
                        img.setPixel(x, y, (a << 24) | (c << 16) | (c << 8) | c);
                    }
                    case "gameboy" -> {
                        int nr, ng, nb;
                        if (lum < 64) { nr = 15; ng = 56; nb = 15; }
                        else if (lum < 128) { nr = 48; ng = 98; nb = 48; }
                        else if (lum < 192) { nr = 139; ng = 172; nb = 15; }
                        else { nr = 155; ng = 188; nb = 15; }
                        img.setPixel(x, y, (a << 24) | (nr << 16) | (ng << 8) | nb);
                    }
                    case "thermal" -> {
                        int nr = Math.min(255, lum * 2);
                        int ng = lum > 128 ? (lum - 128) * 2 : lum / 2;
                        int nb = Math.max(0, 255 - lum * 2);
                        img.setPixel(x, y, (a << 24) | (nr << 16) | (ng << 8) | nb);
                    }
                    case "vhs" -> {
                        int nr = (x + 4 < w) ? ((img.getPixel(x + 4, y) >>> 16) & 0xFF) : r;
                        int nb = (x - 4 >= 0) ? (img.getPixel(x - 4, y) & 0xFF) : b;
                        if (y % 3 == 0) {
                            nr = (int) (nr * 0.72);
                            g = (int) (g * 0.72);
                            nb = (int) (nb * 0.72);
                        }
                        img.setPixel(x, y, (a << 24) | (nr << 16) | (g << 8) | nb);
                    }
                }
            }
        }
    }

    private void stampCornerTag(NativeImage img) {
        int w = img.getWidth();
        int h = img.getHeight();
        int bw = Math.min(90, w / 6);
        int bh = Math.min(18, h / 20);
        int x0 = Math.max(4, w - bw - 8);
        int y0 = Math.max(4, h - bh - 8);
        for (int y = y0; y < y0 + bh; y++) {
            for (int x = x0; x < x0 + bw; x++) {
                boolean border = (x == x0 || x == x0 + bw - 1 || y == y0 || y == y0 + bh - 1);
                img.setPixel(x, y, border ? 0xFF38BDF8 : 0xAA0F172A);
            }
        }
    }

    public void showHudImage(Minecraft mc, String base64, String mode, long durationMs, float scale) {
        byte[] bytes = Base64.getDecoder().decode(base64);
        mc.execute(() -> {
            try {
                NativeImage img = NativeImage.read(new ByteArrayInputStream(bytes));
                ResourceLocation id = ResourceLocation.fromNamespaceAndPath("dcis-bridge", "hud_img_" + (++textureCounter));
                DynamicTexture dyn = new DynamicTexture(() -> id.toString(), img);
                mc.getTextureManager().register(id, dyn);

                HudImage hi = new HudImage();
                hi.texId = id;
                hi.width = img.getWidth();
                hi.height = img.getHeight();
                hi.mode = mode;
                hi.scale = scale <= 0 ? 1.0f : scale;
                hi.expiresAt = durationMs > 0 ? (System.currentTimeMillis() + durationMs) : Long.MAX_VALUE;
                activeHudImage = hi;
            } catch (Exception e) {
                DcisClientMod.LOGGER.warn("[DCIS] Could not load HUD image: {}", e.getMessage());
            }
        });
    }

    public void clearHudImage() {
        activeHudImage = null;
    }

    public void playWavAsync(String base64) {
        CompletableFuture.runAsync(() -> {
            try {
                byte[] bytes = Base64.getDecoder().decode(base64);
                try (AudioInputStream ais = AudioSystem.getAudioInputStream(new ByteArrayInputStream(bytes))) {
                    Clip clip = AudioSystem.getClip();
                    clip.open(ais);
                    clip.start();
                }
            } catch (Exception e) {
                DcisClientMod.LOGGER.warn("[DCIS] Could not play WAV clip: {}", e.getMessage());
            }
        });
    }
}
