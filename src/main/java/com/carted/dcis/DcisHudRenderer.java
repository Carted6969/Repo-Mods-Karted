package com.carted.dcis;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;

public class DcisHudRenderer {
    public static void render(GuiGraphicsExtractor g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;

        int sw = mc.getWindow().getGuiScaledWidth();
        int sh = mc.getWindow().getGuiScaledHeight();
        long now = System.currentTimeMillis();
        DcisChaosState st = DcisClientMod.chaos;
        DcisConfig cfg = DcisClientMod.config;

        if (st.isActive(st.flashbangUntil)) {
            float frac = Math.min(1f, (st.flashbangUntil - now) / 3000f);
            int alpha = ((int) (frac * 245)) << 24;
            g.fill(0, 0, sw, sh, alpha | 0x00FFFFFF);
        }

        if (st.isActive(st.blackoutUntil)) {
            g.fill(0, 0, sw, sh, 0xE6000000);
        }

        if (st.isActive(st.breachUntil)) {
            float pulse = (float) (0.5 + 0.5 * Math.sin(now / 140.0));
            int alpha = ((int) (pulse * 110)) << 24;
            g.fill(0, 0, sw, sh, alpha | 0x00CC0000);
            g.centeredText(mc.font, "BREACH ALERT", sw / 2, 26, 0xFFFF4444);
        }

        if (st.isActive(st.panicUntil)) {
            float pulse = (float) (0.5 + 0.5 * Math.sin(now / 180.0));
            int alpha = ((int) (40 + pulse * 100)) << 24;
            int border = 26;
            g.fill(0, 0, sw, border, alpha | 0x00990000);
            g.fill(0, sh - border, sw, sh, alpha | 0x00990000);
            g.fill(0, border, border, sh - border, alpha | 0x00990000);
            g.fill(sw - border, border, sw, sh - border, alpha | 0x00990000);
        }

        if (st.isActive(st.blueprintUntil)) {
            g.fill(0, 0, sw, sh, 0x55002266);
            for (int y = 0; y < sh; y += 16) g.fill(0, y, sw, y + 1, 0x4438BDF8);
            for (int x = 0; x < sw; x += 16) g.fill(x, 0, x + 1, sh, 0x4438BDF8);
        }

        if (st.isActive(st.sonarUntil)) {
            g.fill(0, 0, sw, sh, 0xCC020810);
            int ring = (int) ((now / 12) % Math.max(60, sw / 2));
            g.fill(sw / 2 - ring, sh / 2 - 1, sw / 2 + ring, sh / 2 + 1, 0xAA00FFAA);
            g.centeredText(mc.font, "[SONAR ACTIVE]", sw / 2, sh - 46, 0xFF00FFAA);
        }

        if (st.isActive(st.fakeKickUntil)) {
            g.fill(0, 0, sw, sh, 0xF0141414);
            g.centeredText(mc.font, "Disconnected", sw / 2, sh / 2 - 16, 0xFFFFFFFF);
            g.centeredText(mc.font, st.fakeKickReason, sw / 2, sh / 2 + 2, 0xFFAAAAAA);
            return;
        }

        if (cfg.isEnabled("aurora") && st.isActive(st.auroraUntil)) {
            for (int i = 0; i < 4; i++) {
                int y = 8 + i * 7 + (int) (Math.sin(now / 500.0 + i) * 3);
                int col = (i % 2 == 0) ? 0x5522FFAA : 0x448844FF;
                g.fill(sw / 6, y, sw - sw / 6, y + 4, col);
            }
        }

        if (st.isActive(st.voteBarUntil)) {
            float frac = Math.max(0f, Math.min(1f, (st.voteBarUntil - now) / (float) Math.max(1, st.voteBarDurationMs)));
            int bw = 200;
            int bx = (sw - bw) / 2;
            g.fill(bx - 2, 8, bx + bw + 2, 24, 0xAA000000);
            g.fill(bx, 18, bx + (int) (bw * frac), 22, 0xFFFF3344);
            g.centeredText(mc.font, st.voteBarLabel, sw / 2, 9, 0xFFFFFFFF);
        }

        if (cfg.isEnabled("bossbar_chat") && st.isActive(st.bossbarUntil) && !st.bossbarText.isBlank()) {
            int tw = mc.font.width(st.bossbarText) + 14;
            int bx = (sw - tw) / 2;
            g.fill(bx, 28, bx + tw, 42, 0xAA111827);
            g.centeredText(mc.font, st.bossbarText, sw / 2, 31, 0xFF93C5FD);
        }

        int yLeft = 8;

        if (cfg.isEnabled("channels_freq")) {
            drawPill(g, mc, "FREQ " + cfg.activeFrequency, 8, yLeft, 0xFF38BDF8);
            yLeft += 14;
        }

        if (cfg.isEnabled("sticky_notes") && !st.stickyNote.isBlank()) {
            drawPill(g, mc, "PIN: " + st.stickyNote, 8, yLeft, 0xFFFACC15);
            yLeft += 14;
        }

        if (cfg.isEnabled("timer") && st.timerEndMs > now) {
            long rem = (st.timerEndMs - now) / 1000;
            String t = String.format("%02d:%02d", rem / 60, rem % 60);
            drawPill(g, mc, st.timerLabel + " [" + t + "]", 8, yLeft, 0xFF4ADE80);
            yLeft += 14;
        }

        if ((cfg.isEnabled("score_ticker") || cfg.isEnabled("price_ticker")) && !st.tickerText.isBlank()) {
            drawPill(g, mc, st.tickerText, 8, yLeft, 0xFFF97316);
            yLeft += 14;
        }

        if (cfg.isEnabled("music_hud") && !st.musicTitle.isBlank()) {
            String line = "Playing: " + st.musicTitle + (st.musicArtist.isBlank() ? "" : " - " + st.musicArtist);
            drawPill(g, mc, line, 8, yLeft, 0xFF22C55E);
            yLeft += 14;
        }

        if (cfg.isEnabled("vc_hud") && !st.vcMembers.isEmpty()) {
            drawPill(g, mc, "VC (" + st.vcChannel + "): " + String.join(", ", st.vcMembers), 8, yLeft, 0xFFA78BFA);
            yLeft += 14;
        }

        if (cfg.isEnabled("friend_hud") && !st.friendLines.isEmpty()) {
            for (String fl : st.friendLines) {
                drawPill(g, mc, fl, 8, yLeft, 0xFFCBD5E1);
                yLeft += 13;
            }
        }

        if (cfg.isEnabled("typing_indicator") && st.isActive(st.typingUntil) && !st.typingUser.isBlank()) {
            g.centeredText(mc.font, st.typingUser + " is typing...", sw / 2, sh - 54, 0xFFCBD5E1);
        }

        DcisMediaManager.HudImage hi = DcisClientMod.media.activeHudImage;
        if (hi != null) {
            if (now > hi.expiresAt) {
                DcisClientMod.media.clearHudImage();
            } else {
                int maxW = "chaos_popup".equals(hi.mode) ? sw / 2 : (int) (120 * hi.scale);
                int maxH = "chaos_popup".equals(hi.mode) ? sh / 2 : (int) (120 * hi.scale);
                float ratio = Math.min(maxW / (float) Math.max(1, hi.width), maxH / (float) Math.max(1, hi.height));
                int dw = Math.max(24, (int) (hi.width * ratio));
                int dh = Math.max(24, (int) (hi.height * ratio));
                int ix = "chaos_popup".equals(hi.mode) ? (sw - dw) / 2 : (sw - dw - 10);
                int iy = "chaos_popup".equals(hi.mode) ? (sh - dh) / 2 : 10;

                g.fill(ix - 2, iy - 2, ix + dw + 2, iy + dh + 2, 0xAA000000);
                g.blit(RenderPipelines.GUI_TEXTURED, hi.texId, ix, iy, 0.0f, 0.0f, dw, dh, dw, dh);
            }
        }
    }

    private static void drawPill(GuiGraphicsExtractor g, Minecraft mc, String text, int x, int y, int color) {
        int w = mc.font.width(text) + 8;
        g.fill(x - 2, y - 1, x + w, y + 10, 0x99000000);
        g.text(mc.font, text, x + 2, y + 1, color, true);
    }
}
