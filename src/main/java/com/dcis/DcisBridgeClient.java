package com.dcis;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public class DcisBridgeClient implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("dcis-bridge");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static final String DEFAULT_WS_URL = "ws://127.0.0.1:8080";
    private static final String DEFAULT_SECRET = "CartedPersonalApiScrewOff";
    private static final String DEFAULT_PREFIX = "[Discord]";

    private static volatile Config config;
    private static volatile boolean viewDiscord = true;
    private static volatile WebSocket activeSocket = null;
    private static final AtomicBoolean connecting = new AtomicBoolean(false);
    private static final Object SEND_LOCK = new Object();

    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private static final ScheduledExecutorService SCHEDULER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "dcis-ws-bridge");
        t.setDaemon(true);
        return t;
    });

    @Override
    public void onInitializeClient() {
        config = loadOrCreateConfig();
        registerCommands();

        SCHEDULER.scheduleWithFixedDelay(this::ensureConnected, 0, 5, TimeUnit.SECONDS);

        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            WebSocket ws = activeSocket;
            activeSocket = null;
            if (ws != null) {
                try {
                    ws.sendClose(WebSocket.NORMAL_CLOSURE, "Client stopping");
                } catch (Exception ignored) {
                }
            }
            SCHEDULER.shutdownNow();
        });
    }

    private void registerCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) -> {
            // /dcis-msg <message>
            dispatcher.register(
                ClientCommands.literal("dcis-msg")
                    .then(ClientCommands.argument("message", StringArgumentType.greedyString())
                        .executes(ctx -> {
                            String msg = StringArgumentType.getString(ctx, "message").trim();
                            if (msg.isEmpty()) return 0;

                            WebSocket ws = activeSocket;
                            if (ws == null || ws.isOutputClosed()) {
                                sendSystemNotice("Not connected to Discord bridge. Retrying...", ChatFormatting.RED);
                                return 0;
                            }

                            String playerName = Minecraft.getInstance().getUser().getName();
                            JsonObject payload = new JsonObject();
                            payload.addProperty("type", "mc_chat");
                            payload.addProperty("player", playerName);
                            payload.addProperty("message", msg);
                            String json = GSON.toJson(payload);

                            SCHEDULER.execute(() -> sendTextSafely(ws, json));
                            return Command.SINGLE_SUCCESS;
                        }))
            );

            // /dcis-view on | off
            dispatcher.register(
                ClientCommands.literal("dcis-view")
                    .then(ClientCommands.literal("on").executes(ctx -> {
                        viewDiscord = true;
                        sendSystemNotice("Discord chat view: ON", ChatFormatting.GREEN);
                        return Command.SINGLE_SUCCESS;
                    }))
                    .then(ClientCommands.literal("off").executes(ctx -> {
                        viewDiscord = false;
                        sendSystemNotice("Discord chat view: OFF", ChatFormatting.YELLOW);
                        return Command.SINGLE_SUCCESS;
                    }))
            );

            // /dcis-reload
            dispatcher.register(
                ClientCommands.literal("dcis-reload").executes(ctx -> {
                    config = loadOrCreateConfig();
                    WebSocket old = activeSocket;
                    activeSocket = null;
                    if (old != null) {
                        try {
                            old.sendClose(WebSocket.NORMAL_CLOSURE, "Reloading config");
                        } catch (Exception ignored) {
                        }
                    }
                    sendSystemNotice("Reloaded dcis-bridge.json. Reconnecting...", ChatFormatting.GREEN);
                    SCHEDULER.execute(this::ensureConnected);
                    return Command.SINGLE_SUCCESS;
                })
            );
        });
    }

    private static void sendTextSafely(WebSocket ws, String json) {
        synchronized (SEND_LOCK) {
            if (ws.isOutputClosed()) {
                sendSystemNotice("Not connected to Discord bridge. Retrying...", ChatFormatting.RED);
                return;
            }
            try {
                ws.sendText(json, true).join();
            } catch (Exception e) {
                LOGGER.warn("[DCIS] Failed to send message: {}", e.getMessage());
                if (activeSocket == ws) {
                    activeSocket = null;
                }
                sendSystemNotice("Failed to send message to Discord bridge.", ChatFormatting.RED);
            }
        }
    }

    private void ensureConnected() {
        WebSocket current = activeSocket;
        if (current != null && !current.isOutputClosed() && !current.isInputClosed()) {
            return;
        }
        if (!connecting.compareAndSet(false, true)) {
            return;
        }

        Config cfg = config;
        try {
            HTTP_CLIENT.newWebSocketBuilder()
                    .header("x-dcis-secret", cfg.secret)
                    .connectTimeout(Duration.ofSeconds(10))
                    .buildAsync(URI.create(cfg.wsUrl), new BridgeSocketListener())
                    .whenComplete((ws, err) -> {
                        connecting.set(false);
                        if (err != null) {
                            LOGGER.warn("[DCIS] Could not connect to {}: {}", cfg.wsUrl, err.getMessage());
                        } else {
                            WebSocket previous = activeSocket;
                            activeSocket = ws;
                            if (previous != null && previous != ws) {
                                try {
                                    previous.abort();
                                } catch (Exception ignored) {
                                }
                            }
                            LOGGER.info("[DCIS] Connected to Discord bridge at {}", cfg.wsUrl);
                        }
                    });
        } catch (Exception e) {
            connecting.set(false);
            LOGGER.warn("[DCIS] Invalid WebSocket URL '{}': {}", cfg.wsUrl, e.getMessage());
        }
    }

    private static class BridgeSocketListener implements WebSocket.Listener {
        private final StringBuilder buffer = new StringBuilder();

        @Override
        public void onOpen(WebSocket webSocket) {
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                String fullText = buffer.toString();
                buffer.setLength(0);
                handleIncomingJson(fullText);
            }
            webSocket.request(1);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            if (activeSocket == webSocket) {
                activeSocket = null;
            }
            LOGGER.info("[DCIS] Disconnected ({}): {}", statusCode, reason);
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            if (activeSocket == webSocket) {
                activeSocket = null;
            }
            LOGGER.warn("[DCIS] WebSocket error: {}", error.getMessage());
        }
    }

    private static void handleIncomingJson(String raw) {
        if (!viewDiscord) return;

        try {
            JsonObject obj = JsonParser.parseString(raw).getAsJsonObject();
            if (!obj.has("type") || !"discord_chat".equals(obj.get("type").getAsString())) {
                return;
            }
            if (!obj.has("username") || !obj.has("content")) {
                return;
            }

            String username = obj.get("username").getAsString();
            String content = obj.get("content").getAsString();

            Component chatLine = Component.literal(config.prefix + " ").withStyle(ChatFormatting.AQUA)
                    .append(Component.literal("<" + username + "> ").withStyle(ChatFormatting.GRAY))
                    .append(Component.literal(content).withStyle(ChatFormatting.WHITE));

            showInChat(chatLine);
        } catch (Exception e) {
            LOGGER.warn("[DCIS] Failed to parse message: {}", e.getMessage());
        }
    }

    private static void sendSystemNotice(String text, ChatFormatting color) {
        Component notice = Component.literal(config.prefix + " ").withStyle(ChatFormatting.AQUA)
                .append(Component.literal(text).withStyle(color));
        showInChat(notice);
    }

    private static void showInChat(Component component) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.gui != null && mc.gui.getChat() != null) {
                mc.gui.getChat().addClientSystemMessage(component);
            }
        });
    }

    private static Config loadOrCreateConfig() {
        Path configPath = FabricLoader.getInstance().getConfigDir().resolve("dcis-bridge.json");
        if (Files.exists(configPath)) {
            try {
                Config loaded = GSON.fromJson(Files.readString(configPath), Config.class);
                if (loaded != null) {
                    loaded.applyDefaults();
                    return loaded;
                }
            } catch (Exception e) {
                LOGGER.warn("[DCIS] Could not read config, using defaults.", e);
            }
        }

        Config defaults = new Config();
        try {
            Files.createDirectories(configPath.getParent());
            Files.writeString(configPath, GSON.toJson(defaults));
        } catch (IOException e) {
            LOGGER.warn("[DCIS] Could not save default config.", e);
        }
        return defaults;
    }

    private static class Config {
        String wsUrl = DEFAULT_WS_URL;
        String secret = DEFAULT_SECRET;
        String prefix = DEFAULT_PREFIX;

        void applyDefaults() {
            if (wsUrl == null || wsUrl.isBlank()) wsUrl = DEFAULT_WS_URL;
            if (secret == null || secret.isBlank()) secret = DEFAULT_SECRET;
            if (prefix == null || prefix.isBlank()) prefix = DEFAULT_PREFIX;
        }
    }
}
