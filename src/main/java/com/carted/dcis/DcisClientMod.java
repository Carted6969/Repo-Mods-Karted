package com.carted.dcis;

import com.google.gson.JsonObject;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.resources.Identifier;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class DcisClientMod implements ClientModInitializer {
    public static final Logger LOGGER = LoggerFactory.getLogger("dcis-bridge");

    public static DcisConfig config;
    public static final DcisChaosState chaos = new DcisChaosState();
    public static final DcisMediaManager media = new DcisMediaManager();
    public static final DcisWorldScanner scanner = new DcisWorldScanner();
    public static final DcisSocketClient socket = new DcisSocketClient();

    public static int timelapseIntervalSec = 0;
    public static int cctvIntervalSec = 0;
    public static boolean dayCycleActive = false;
    public static boolean afkStatus = false;

    private static long tickCounter = 0;
    private static long lastTimelapseMs = 0;
    private static long lastCctvMs = 0;
    private static int lastDayBucket = -1;
    private static final Random RNG = new Random();

    private static String sweepMode = null;
    private static int sweepRemaining = 0;
    private static float sweepYawStep = 0f;
    private static int sweepCooldownTicks = 0;
    private static final List<String> sweepFrames = new ArrayList<>();

    @Override
    public void onInitializeClient() {
        config = DcisConfig.load();

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
            DcisCommands.register(dispatcher)
        );

        HudElementRegistry.attachElementAfter(VanillaHudElements.HOTBAR, Identifier.fromNamespaceAndPath("dcis-bridge", "hud"), DcisHudRenderer::render);

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            socket.connectIfNeeded();
            if (config.isEnabled("auto_router")) {
                String srv = scanner.currentServerName(client);
                String mapped = config.serverChannels.get(srv);
                if (mapped != null && !mapped.isBlank()) {
                    JsonObject pkt = new JsonObject();
                    pkt.addProperty("type", "channel_switch");
                    pkt.addProperty("channelId", mapped);
                    socket.send(pkt);
                }
            }
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            if (config.isEnabled("watchdog")) {
                scanner.sendEmbed("Watchdog: Disconnected", "Left server: " + scanner.currentServerName(client), 0xE74C3C);
            }
        });

        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (overlay || !config.isEnabled("mention_catcher")) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null) return;
            String raw = message.getString();
            if (raw.startsWith(config.prefix)) return;

            String low = raw.toLowerCase();
            boolean hit = low.contains(mc.player.getName().getString().toLowerCase());
            if (!hit) {
                for (String kw : config.watchKeywords) {
                    if (!kw.isBlank() && low.contains(kw.toLowerCase())) {
                        hit = true;
                        break;
                    }
                }
            }
            if (hit) {
                scanner.sendEmbed("Server Chat Mention", raw, 0xF59E0B);
            }
        });

        ClientTickEvents.END_CLIENT_TICK.register(this::onClientTick);
        socket.connectIfNeeded();
    }

    private void onClientTick(Minecraft mc) {
        tickCounter++;
        if (tickCounter % 40 == 0) {
            socket.connectIfNeeded();
        }

        if (mc.player == null || mc.level == null) return;

        long now = System.currentTimeMillis();
        scanner.tick(mc, tickCounter);

        if (chaos.timerEndMs > 0 && now >= chaos.timerEndMs) {
            String doneLabel = chaos.timerLabel;
            chaos.timerEndMs = 0;
            mc.gui.setTitle(Component.literal("Timer Done"));
            mc.gui.setSubtitle(Component.literal(doneLabel));
            mc.player.playSound(SoundEvents.BELL_RESONATE, 1.3f, 1.0f);
        }

        if (chaos.isActive(chaos.shuffleUntil) && tickCounter % 4 == 0) {
            mc.player.getInventory().setSelectedSlot(RNG.nextInt(9));
            mc.player.playSound(SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.4f);
        }
        if (chaos.isActive(chaos.blizzardUntil)) {
            for (int i = 0; i < 6; i++) {
                mc.level.addParticle(ParticleTypes.SNOWFLAKE,
                    mc.player.getX() + (RNG.nextDouble() - 0.5) * 10,
                    mc.player.getY() + 3 + RNG.nextDouble() * 3,
                    mc.player.getZ() + (RNG.nextDouble() - 0.5) * 10,
                    0, -0.1, 0);
            }
        }
        if (chaos.savedFov >= 0 && !chaos.isActive(chaos.quakeUntil)) {
            mc.options.fov().set(chaos.savedFov);
            chaos.savedFov = -1;
        }
        if (chaos.savedRenderDistance >= 0 && !chaos.isActive(chaos.blindUntil)) {
            mc.options.renderDistance().set(chaos.savedRenderDistance);
            chaos.savedRenderDistance = -1;
        }
        if (chaos.savedSensitivity >= 0 && !chaos.isActive(chaos.heavyUntil) && !chaos.isActive(chaos.hyperUntil)) {
            mc.options.sensitivity().set(chaos.savedSensitivity);
            chaos.savedSensitivity = -1.0;
        }
        if (chaos.f5Until > 0 && !chaos.isActive(chaos.f5Until)) {
            chaos.f5Until = 0;
            mc.options.setCameraType(CameraType.FIRST_PERSON);
        }
        if (chaos.hidGuiForChaos && !chaos.isActive(chaos.vanishHudUntil)) {
            mc.options.hideGui = chaos.savedHideGui;
            chaos.hidGuiForChaos = false;
        }

        if (timelapseIntervalSec > 0 && config.isEnabled("timelapse") && now - lastTimelapseMs >= timelapseIntervalSec * 1000L) {
            lastTimelapseMs = now;
            media.captureAndSend(mc, "timelapse", "", true, null, null, null);
        }
        if (cctvIntervalSec > 0 && config.isEnabled("cctv") && now - lastCctvMs >= cctvIntervalSec * 1000L) {
            lastCctvMs = now;
            media.captureAndSend(mc, "cctv", "", true, null, null, null);
        }
        if (config.isEnabled("replay") && tickCounter % 20 == 0) {
            media.pushReplayFrame(mc);
        }
        if (config.isEnabled("sentry") && tickCounter % 100 == 0) {
            media.checkSentryMotion(mc);
        }
        if (dayCycleActive && config.isEnabled("day_cycle") && tickCounter % 40 == 0) {
            int bucket = (int) ((mc.level.getGameTime() % 24000) / 6000);
            if (bucket != lastDayBucket) {
                lastDayBucket = bucket;
                String[] names = {"Sunrise", "Noon", "Sunset", "Midnight"};
                media.captureAndSend(mc, "normal", "Day Cycle: " + names[bucket], true, null, null, null);
            }
        }

        if (sweepMode != null && sweepRemaining > 0) {
            if (sweepCooldownTicks > 0) {
                sweepCooldownTicks--;
            } else {
                sweepRemaining--;
                sweepCooldownTicks = 8;
                media.captureRaw(mc, true, null, b64 -> {
                    synchronized (sweepFrames) {
                        sweepFrames.add(b64);
                    }
                    if (sweepRemaining == 0) {
                        String doneMode = sweepMode;
                        sweepMode = null;
                        List<String> out;
                        synchronized (sweepFrames) {
                            out = new ArrayList<>(sweepFrames);
                            sweepFrames.clear();
                        }
                        media.sendMultiSnap(doneMode, "Capture Set: " + doneMode, out);
                    }
                });
                if (sweepYawStep != 0f) {
                    mc.player.setYRot(mc.player.getYRot() + sweepYawStep);
                }
            }
        }
    }

    public static void startAngleSweep(String mode, int frames, float yawStep) {
        synchronized (sweepFrames) {
            sweepFrames.clear();
        }
        sweepMode = mode;
        sweepRemaining = frames;
        sweepYawStep = yawStep;
        sweepCooldownTicks = 2;
        localMsg("Capturing " + mode + " (" + frames + " frames)...");
    }

    public static void stopScheduledJobs() {
        timelapseIntervalSec = 0;
        cctvIntervalSec = 0;
        dayCycleActive = false;
        sweepMode = null;
        sweepRemaining = 0;
    }

    public static void localMsg(String text) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.player != null) {
                mc.player.sendSystemMessage(Component.literal(config.prefix + " " + text));
            }
        });
    }
}
