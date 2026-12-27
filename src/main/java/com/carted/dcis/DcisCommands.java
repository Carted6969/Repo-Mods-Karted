package com.carted.dcis;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.EntityHitResult;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public class DcisCommands {
    public static void register(CommandDispatcher<FabricClientCommandSource> d) {
        d.register(ClientCommandManager.literal("dcis-reload").executes(ctx -> {
            DcisClientMod.config = DcisConfig.load();
            DcisClientMod.socket.reconnect();
            DcisClientMod.localMsg("Reloaded dcis-bridge.json. Reconnecting...");
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-link")
            .then(ClientCommandManager.argument("username", StringArgumentType.word()).executes(ctx -> {
                String u = StringArgumentType.getString(ctx, "username");
                DcisClientMod.config.discordUser = "off".equalsIgnoreCase(u) ? "" : u;
                DcisClientMod.config.save();
                DcisClientMod.socket.syncFeatures();
                DcisClientMod.localMsg(DcisClientMod.config.discordUser.isBlank()
                    ? "Unlinked Discord username."
                    : "Linked Discord username for music_hud: " + DcisClientMod.config.discordUser);
                return 1;
            })));

        d.register(ClientCommandManager.literal("dcis-msg")
            .then(ClientCommandManager.argument("text", StringArgumentType.greedyString()).executes(ctx -> {
                JsonObject pkt = new JsonObject();
                pkt.addProperty("type", "chat");
                pkt.addProperty("text", StringArgumentType.getString(ctx, "text"));
                DcisClientMod.socket.send(pkt);
                return 1;
            })));

        d.register(ClientCommandManager.literal("dcis-reply")
            .then(ClientCommandManager.argument("text", StringArgumentType.greedyString()).executes(ctx -> {
                JsonObject pkt = new JsonObject();
                pkt.addProperty("type", "chat");
                pkt.addProperty("reply", true);
                pkt.addProperty("text", StringArgumentType.getString(ctx, "text"));
                DcisClientMod.socket.send(pkt);
                return 1;
            })));

        d.register(ClientCommandManager.literal("dcis-view")
            .then(ClientCommandManager.argument("mode", StringArgumentType.word()).executes(ctx -> {
                String m = StringArgumentType.getString(ctx, "mode").toLowerCase();
                if (!m.equals("on") && !m.equals("off") && !m.equals("mentions")) {
                    DcisClientMod.localMsg("Use: /dcis-view on|mentions|off");
                    return 0;
                }
                DcisClientMod.config.discordView = m;
                DcisClientMod.config.save();
                DcisClientMod.localMsg("Discord view mode set to: " + m);
                return 1;
            })));

        d.register(ClientCommandManager.literal("dcis-toggle")
            .then(ClientCommandManager.literal("list").executes(ctx -> {
                StringBuilder on = new StringBuilder();
                int count = 0;
                for (Map.Entry<String, Boolean> e : DcisClientMod.config.features.entrySet()) {
                    if (Boolean.TRUE.equals(e.getValue())) {
                        if (count > 0) on.append(", ");
                        on.append(e.getKey());
                        count++;
                    }
                }
                DcisClientMod.localMsg("Enabled (" + count + "/" + DcisClientMod.config.features.size() + "): "
                    + (count == 0 ? "none" : on.toString()));
                DcisClientMod.localMsg("Groups: snaps, chaos, hud, web, utility, sync, all");
                return 1;
            }))
            .then(ClientCommandManager.literal("offall").executes(ctx -> {
                DcisClientMod.config.disableAll();
                DcisClientMod.chaos.clearChaos();
                DcisClientMod.stopScheduledJobs();
                DcisClientMod.socket.syncFeatures();
                DcisClientMod.localMsg("All optional DCIS features turned OFF.");
                return 1;
            }))
            .then(ClientCommandManager.literal("group")
                .then(ClientCommandManager.argument("group", StringArgumentType.word())
                    .then(ClientCommandManager.argument("state", StringArgumentType.word()).executes(ctx -> {
                        String g = StringArgumentType.getString(ctx, "group");
                        boolean val = parseOnOff(StringArgumentType.getString(ctx, "state"));
                        if (!DcisClientMod.config.setGroup(g, val)) {
                            DcisClientMod.localMsg("Unknown group. Use: snaps, chaos, hud, web, utility, sync, all");
                            return 0;
                        }
                        if (!val) DcisClientMod.chaos.clearChaos();
                        DcisClientMod.socket.syncFeatures();
                        DcisClientMod.localMsg("Group '" + g + "' set to " + (val ? "ON" : "OFF"));
                        return 1;
                    }))))
            .then(ClientCommandManager.argument("feature", StringArgumentType.word())
                .then(ClientCommandManager.argument("state", StringArgumentType.word()).executes(ctx -> {
                    String feat = StringArgumentType.getString(ctx, "feature").toLowerCase();
                    boolean val = parseOnOff(StringArgumentType.getString(ctx, "state"));
                    if (!DcisClientMod.config.setFeature(feat, val)) {
                        DcisClientMod.localMsg("Unknown feature '" + feat + "'. Check config/dcis-bridge.json for exact names.");
                        return 0;
                    }
                    if ("chaos".equals(feat) && !val) DcisClientMod.chaos.clearChaos();
                    DcisClientMod.socket.syncFeatures();
                    DcisClientMod.localMsg("Feature '" + feat + "' is now " + (val ? "ON" : "OFF"));
                    return 1;
                }))));

        d.register(ClientCommandManager.literal("dcis-chaos")
            .then(ClientCommandManager.argument("state", StringArgumentType.word()).executes(ctx -> {
                String arg = StringArgumentType.getString(ctx, "state").toLowerCase();
                if ("extreme".equals(arg)) {
                    boolean next = !DcisClientMod.config.isEnabled("chaos_extreme");
                    DcisClientMod.config.setFeature("chaos_extreme", next);
                    DcisClientMod.socket.syncFeatures();
                    DcisClientMod.localMsg("Chaos Extreme (#dcis drop): " + (next ? "ON" : "OFF"));
                    return 1;
                }
                boolean val = parseOnOff(arg);
                DcisClientMod.config.setFeature("chaos", val);
                if (!val) DcisClientMod.chaos.clearChaos();
                DcisClientMod.socket.syncFeatures();
                DcisClientMod.localMsg("Chaos Mode is now " + (val ? "ON" : "OFF"));
                return 1;
            })));

        d.register(ClientCommandManager.literal("dcis-snap")
            .executes(ctx -> runSnap("snap", "normal", "", false, null))
            .then(ClientCommandManager.argument("caption", StringArgumentType.greedyString())
                .executes(ctx -> runSnap("snap", "normal", StringArgumentType.getString(ctx, "caption"), false, null))));

        d.register(ClientCommandManager.literal("dcis-clean")
            .executes(ctx -> runSnap("clean_snap", "normal", "", true, null))
            .then(ClientCommandManager.argument("caption", StringArgumentType.greedyString())
                .executes(ctx -> runSnap("clean_snap", "normal", StringArgumentType.getString(ctx, "caption"), true, null))));

        d.register(ClientCommandManager.literal("dcis-before")
            .executes(ctx -> runSnap("before_after", "before", "", false, null)));

        d.register(ClientCommandManager.literal("dcis-after")
            .executes(ctx -> runSnap("before_after", "after", "", false, null))
            .then(ClientCommandManager.argument("caption", StringArgumentType.greedyString())
                .executes(ctx -> runSnap("before_after", "after", StringArgumentType.getString(ctx, "caption"), false, null))));

        d.register(ClientCommandManager.literal("dcis-card")
            .executes(ctx -> runCard("card", "Build Survey Card"))
            .then(ClientCommandManager.argument("title", StringArgumentType.greedyString())
                .executes(ctx -> runCard("card", StringArgumentType.getString(ctx, "title")))));

        d.register(ClientCommandManager.literal("dcis-poster")
            .executes(ctx -> runCard("poster", "Snapshot Poster"))
            .then(ClientCommandManager.argument("title", StringArgumentType.greedyString())
                .executes(ctx -> runCard("poster", StringArgumentType.getString(ctx, "title")))));

        d.register(ClientCommandManager.literal("dcis-filter")
            .then(ClientCommandManager.argument("style", StringArgumentType.word()).executes(ctx -> {
                String style = StringArgumentType.getString(ctx, "style").toLowerCase();
                return runSnap("filter_snap", "normal", "Filter: " + style, false, style);
            })));

        d.register(ClientCommandManager.literal("dcis-cutout")
            .executes(ctx -> runSnap("cutout", "cutout", "", true, null)));

        d.register(ClientCommandManager.literal("dcis-critique")
            .executes(ctx -> runSnap("critique", "critique", "", true, null)));

        d.register(ClientCommandManager.literal("dcis-mugshot").executes(ctx -> {
            if (!requireFeature("mugshot")) return 0;
            Minecraft mc = Minecraft.getInstance();
            String target = "Unknown";
            if (mc.hitResult instanceof EntityHitResult ehr) target = ehr.getEntity().getName().getString();
            DcisClientMod.media.captureAndSend(mc, "mugshot", target, false, null,
                "Target: " + target + "\n" + DcisClientMod.scanner.buildMetaSummary(mc), null);
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-skin").executes(ctx -> {
            if (!requireFeature("skin")) return 0;
            Minecraft mc = Minecraft.getInstance();
            String target = mc.player != null ? mc.player.getName().getString() : "Steve";
            if (mc.hitResult instanceof EntityHitResult ehr && ehr.getEntity() instanceof Player pl) {
                target = pl.getName().getString();
            }
            JsonObject pkt = new JsonObject();
            pkt.addProperty("type", "skin");
            pkt.addProperty("target", target);
            DcisClientMod.socket.send(pkt);
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-brand")
            .then(ClientCommandManager.argument("text", StringArgumentType.greedyString()).executes(ctx -> {
                String txt = StringArgumentType.getString(ctx, "text");
                if ("off".equalsIgnoreCase(txt)) {
                    DcisClientMod.config.setFeature("watermark", false);
                    DcisClientMod.localMsg("Watermark disabled.");
                } else {
                    DcisClientMod.config.watermarkText = txt;
                    DcisClientMod.config.setFeature("watermark", true);
                    DcisClientMod.localMsg("Watermark set to: " + txt);
                }
                return 1;
            })));

        d.register(ClientCommandManager.literal("dcis-map").executes(ctx -> {
            if (!requireFeature("map_snap")) return 0;
            DcisClientMod.media.captureTopDownMap(Minecraft.getInstance());
            DcisClientMod.localMsg("Generating top-down map...");
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-timelapse")
            .then(ClientCommandManager.argument("minutes", IntegerArgumentType.integer(0, 120)).executes(ctx -> {
                if (!requireFeature("timelapse")) return 0;
                int mins = IntegerArgumentType.getInteger(ctx, "minutes");
                DcisClientMod.timelapseIntervalSec = mins * 60;
                DcisClientMod.localMsg(mins == 0 ? "Timelapse stopped." : "Timelapse active every " + mins + " min.");
                return 1;
            })));

        d.register(ClientCommandManager.literal("dcis-cctv")
            .then(ClientCommandManager.argument("seconds", IntegerArgumentType.integer(0, 300)).executes(ctx -> {
                if (!requireFeature("cctv")) return 0;
                int secs = IntegerArgumentType.getInteger(ctx, "seconds");
                DcisClientMod.cctvIntervalSec = secs;
                DcisClientMod.localMsg(secs == 0 ? "CCTV stopped." : "CCTV live feed active every " + secs + "s.");
                return 1;
            })));

        d.register(ClientCommandManager.literal("dcis-360").executes(ctx -> {
            if (!requireFeature("snap_360")) return 0;
            DcisClientMod.startAngleSweep("360", 4, 90f);
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-pano").executes(ctx -> {
            if (!requireFeature("pano")) return 0;
            DcisClientMod.startAngleSweep("pano", 5, 25f);
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-orbit").executes(ctx -> {
            if (!requireFeature("orbit")) return 0;
            DcisClientMod.startAngleSweep("orbit", 8, 45f);
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-burst").executes(ctx -> {
            if (!requireFeature("burst")) return 0;
            DcisClientMod.startAngleSweep("burst", 6, 0f);
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-replay").executes(ctx -> {
            if (!requireFeature("replay")) return 0;
            DcisClientMod.media.dumpReplay();
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-cycle").executes(ctx -> {
            if (!requireFeature("day_cycle")) return 0;
            DcisClientMod.dayCycleActive = !DcisClientMod.dayCycleActive;
            DcisClientMod.localMsg("Day-to-Night lighting capture: " + (DcisClientMod.dayCycleActive ? "ON" : "OFF"));
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-sentry").executes(ctx -> {
            boolean next = !DcisClientMod.config.isEnabled("sentry");
            DcisClientMod.config.setFeature("sentry", next);
            DcisClientMod.socket.syncFeatures();
            DcisClientMod.localMsg("Motion Sentry Cam: " + (next ? "ON" : "OFF"));
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-rip").executes(ctx -> {
            if (!requireFeature("rip")) return 0;
            DcisClientMod.scanner.scanCrosshair(Minecraft.getInstance());
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-wiki")
            .then(ClientCommandManager.argument("topic", StringArgumentType.greedyString()).executes(ctx -> {
                if (!requireFeature("wiki")) return 0;
                JsonObject pkt = new JsonObject();
                pkt.addProperty("type", "wiki_req");
                pkt.addProperty("topic", StringArgumentType.getString(ctx, "topic"));
                DcisClientMod.socket.send(pkt);
                return 1;
            })));

        d.register(ClientCommandManager.literal("dcis-tr")
            .then(ClientCommandManager.argument("lang", StringArgumentType.word())
                .then(ClientCommandManager.argument("text", StringArgumentType.greedyString()).executes(ctx -> {
                    if (!requireFeature("translate")) return 0;
                    JsonObject pkt = new JsonObject();
                    pkt.addProperty("type", "translate_req");
                    pkt.addProperty("lang", StringArgumentType.getString(ctx, "lang"));
                    pkt.addProperty("text", StringArgumentType.getString(ctx, "text"));
                    DcisClientMod.socket.send(pkt);
                    return 1;
                }))));

        d.register(ClientCommandManager.literal("dcis-irl")
            .then(ClientCommandManager.argument("city", StringArgumentType.greedyString()).executes(ctx -> {
                if (!requireFeature("irl_weather")) return 0;
                JsonObject pkt = new JsonObject();
                pkt.addProperty("type", "irl_req");
                pkt.addProperty("city", StringArgumentType.getString(ctx, "city"));
                DcisClientMod.socket.send(pkt);
                return 1;
            })));

        d.register(ClientCommandManager.literal("dcis-sky").executes(ctx -> {
            if (!requireFeature("sky_radar")) return 0;
            JsonObject pkt = new JsonObject();
            pkt.addProperty("type", "sky_req");
            DcisClientMod.socket.send(pkt);
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-aurora").executes(ctx -> {
            if (!requireFeature("aurora")) return 0;
            JsonObject pkt = new JsonObject();
            pkt.addProperty("type", "aurora_req");
            DcisClientMod.socket.send(pkt);
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-ask")
            .then(ClientCommandManager.argument("question", StringArgumentType.greedyString()).executes(ctx -> {
                if (!requireFeature("ai_ask")) return 0;
                JsonObject pkt = new JsonObject();
                pkt.addProperty("type", "ask_req");
                pkt.addProperty("question", StringArgumentType.getString(ctx, "question"));
                DcisClientMod.socket.send(pkt);
                return 1;
            })));

        d.register(ClientCommandManager.literal("dcis-logdump").executes(ctx -> {
            if (!requireFeature("logdump")) return 0;
            try {
                Path log = Minecraft.getInstance().gameDirectory.toPath().resolve("logs").resolve("latest.log");
                List<String> lines = Files.readAllLines(log);
                int start = Math.max(0, lines.size() - 100);
                String tail = String.join("\n", lines.subList(start, lines.size()));
                JsonObject pkt = new JsonObject();
                pkt.addProperty("type", "logdump_req");
                pkt.addProperty("content", tail);
                DcisClientMod.socket.send(pkt);
                DcisClientMod.localMsg("Uploading last 100 log lines...");
            } catch (Exception e) {
                DcisClientMod.localMsg("Could not read latest.log: " + e.getMessage());
            }
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-color")
            .then(ClientCommandManager.argument("hex", StringArgumentType.word()).executes(ctx -> {
                if (!requireFeature("color_gradient")) return 0;
                JsonObject pkt = new JsonObject();
                pkt.addProperty("type", "color_req");
                pkt.addProperty("hex", StringArgumentType.getString(ctx, "hex"));
                DcisClientMod.socket.send(pkt);
                return 1;
            })));

        d.register(ClientCommandManager.literal("dcis-gradient")
            .then(ClientCommandManager.argument("block1", StringArgumentType.word())
                .then(ClientCommandManager.argument("block2", StringArgumentType.word())
                    .then(ClientCommandManager.argument("steps", IntegerArgumentType.integer(2, 12)).executes(ctx -> {
                        if (!requireFeature("color_gradient")) return 0;
                        JsonObject pkt = new JsonObject();
                        pkt.addProperty("type", "gradient_req");
                        pkt.addProperty("block1", StringArgumentType.getString(ctx, "block1"));
                        pkt.addProperty("block2", StringArgumentType.getString(ctx, "block2"));
                        pkt.addProperty("steps", IntegerArgumentType.getInteger(ctx, "steps"));
                        DcisClientMod.socket.send(pkt);
                        return 1;
                    })))));

        d.register(ClientCommandManager.literal("dcis-loc")
            .executes(ctx -> {
                if (!requireFeature("loc")) return 0;
                DcisClientMod.scanner.sendLocationCard(Minecraft.getInstance(), "Location");
                return 1;
            })
            .then(ClientCommandManager.argument("label", StringArgumentType.greedyString()).executes(ctx -> {
                if (!requireFeature("loc")) return 0;
                DcisClientMod.scanner.sendLocationCard(Minecraft.getInstance(), StringArgumentType.getString(ctx, "label"));
                return 1;
            })));

        d.register(ClientCommandManager.literal("dcis-item").executes(ctx -> {
            if (!requireFeature("item_lore")) return 0;
            DcisClientMod.scanner.sendHeldItem(Minecraft.getInstance());
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-read").executes(ctx -> {
            if (!requireFeature("item_lore")) return 0;
            DcisClientMod.scanner.readSignOrItem(Minecraft.getInstance());
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-archive").executes(ctx -> {
            if (!requireFeature("vault")) return 0;
            DcisClientMod.scanner.readSignOrItem(Minecraft.getInstance());
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-palette")
            .executes(ctx -> {
                if (!requireFeature("item_lore")) return 0;
                DcisClientMod.scanner.sendHotbarPalette(Minecraft.getInstance(), "Hotbar Palette");
                return 1;
            })
            .then(ClientCommandManager.argument("name", StringArgumentType.greedyString()).executes(ctx -> {
                if (!requireFeature("item_lore")) return 0;
                DcisClientMod.scanner.sendHotbarPalette(Minecraft.getInstance(), StringArgumentType.getString(ctx, "name"));
                return 1;
            })));

        d.register(ClientCommandManager.literal("dcis-inv").executes(ctx -> {
            if (!requireFeature("item_lore")) return 0;
            DcisClientMod.scanner.sendInventoryManifest(Minecraft.getInstance());
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-scan").executes(ctx -> {
            if (!requireFeature("item_lore")) return 0;
            DcisClientMod.scanner.scanCrosshair(Minecraft.getInstance());
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-measure").executes(ctx -> {
            if (!requireFeature("item_lore")) return 0;
            DcisClientMod.scanner.measureCorner(Minecraft.getInstance());
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-radar").executes(ctx -> {
            if (!requireFeature("radar")) return 0;
            DcisClientMod.scanner.sendRadar(Minecraft.getInstance());
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-poll")
            .then(ClientCommandManager.argument("spec", StringArgumentType.greedyString()).executes(ctx -> {
                if (!requireFeature("polls")) return 0;
                String[] parts = StringArgumentType.getString(ctx, "spec").split("\\|");
                if (parts.length < 3) {
                    DcisClientMod.localMsg("Use: /dcis-poll Question | Opt1 | Opt2");
                    return 0;
                }
                JsonObject pkt = new JsonObject();
                pkt.addProperty("type", "poll");
                pkt.addProperty("question", parts[0].trim());
                JsonArray opts = new JsonArray();
                for (int i = 1; i < parts.length; i++) opts.add(parts[i].trim());
                pkt.add("options", opts);
                DcisClientMod.socket.send(pkt);
                return 1;
            })));

        d.register(ClientCommandManager.literal("dcis-todo")
            .then(ClientCommandManager.argument("task", StringArgumentType.greedyString()).executes(ctx -> {
                if (!requireFeature("todo")) return 0;
                JsonObject pkt = new JsonObject();
                pkt.addProperty("type", "todo");
                pkt.addProperty("action", "add");
                pkt.addProperty("task", StringArgumentType.getString(ctx, "task"));
                DcisClientMod.socket.send(pkt);
                return 1;
            })));

        d.register(ClientCommandManager.literal("dcis-done")
            .then(ClientCommandManager.argument("num", IntegerArgumentType.integer(1)).executes(ctx -> {
                if (!requireFeature("todo")) return 0;
                JsonObject pkt = new JsonObject();
                pkt.addProperty("type", "todo");
                pkt.addProperty("action", "done");
                pkt.addProperty("index", IntegerArgumentType.getInteger(ctx, "num"));
                DcisClientMod.socket.send(pkt);
                return 1;
            })));

        d.register(ClientCommandManager.literal("dcis-history")
            .executes(ctx -> requestHistory(10))
            .then(ClientCommandManager.argument("count", IntegerArgumentType.integer(1, 20))
                .executes(ctx -> requestHistory(IntegerArgumentType.getInteger(ctx, "count")))));

        d.register(ClientCommandManager.literal("dcis-paste").executes(ctx -> {
            if (!requireFeature("clipboard")) return 0;
            Minecraft mc = Minecraft.getInstance();
            String clip = mc.keyboardHandler.getClipboard();
            if (mc.player != null && clip != null && !clip.isBlank()) {
                if (clip.startsWith("/")) mc.player.connection.sendCommand(clip.substring(1));
                else mc.player.connection.sendChat(clip);
            }
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-freq")
            .then(ClientCommandManager.argument("num", IntegerArgumentType.integer(1, 5)).executes(ctx -> {
                if (!requireFeature("channels_freq")) return 0;
                DcisClientMod.config.activeFrequency = String.valueOf(IntegerArgumentType.getInteger(ctx, "num"));
                DcisClientMod.config.save();
                DcisClientMod.socket.syncFeatures();
                DcisClientMod.localMsg("Switched to Radio Frequency " + DcisClientMod.config.activeFrequency);
                return 1;
            })));

        d.register(ClientCommandManager.literal("dcis-afk").executes(ctx -> {
            if (!requireFeature("presence")) return 0;
            DcisClientMod.afkStatus = !DcisClientMod.afkStatus;
            JsonObject pkt = new JsonObject();
            pkt.addProperty("type", "presence");
            pkt.addProperty("text", DcisClientMod.afkStatus ? "Minecraft | AFK" : "Minecraft | Active");
            DcisClientMod.socket.send(pkt);
            DcisClientMod.localMsg("AFK presence: " + (DcisClientMod.afkStatus ? "ON" : "OFF"));
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-ping")
            .executes(ctx -> {
                if (!requireFeature("multi_client")) return 0;
                DcisClientMod.scanner.fire3dPing(Minecraft.getInstance(), "Ping");
                return 1;
            })
            .then(ClientCommandManager.argument("label", StringArgumentType.greedyString()).executes(ctx -> {
                if (!requireFeature("multi_client")) return 0;
                DcisClientMod.scanner.fire3dPing(Minecraft.getInstance(), StringArgumentType.getString(ctx, "label"));
                return 1;
            })));

        d.register(ClientCommandManager.literal("dcis-holo")
            .then(ClientCommandManager.literal("clear").executes(ctx -> {
                DcisClientMod.chaos.holoNotes.clear();
                DcisClientMod.localMsg("Cleared all AR notes.");
                return 1;
            })));

        d.register(ClientCommandManager.literal("dcis-tour")
            .then(ClientCommandManager.argument("mode", StringArgumentType.word()).executes(ctx -> {
                if (!requireFeature("multi_client")) return 0;
                String mode = StringArgumentType.getString(ctx, "mode").toLowerCase();
                if ("start".equals(mode)) {
                    DcisClientMod.scanner.recordedTour.clear();
                    DcisClientMod.scanner.recordingTour = true;
                    DcisClientMod.localMsg("Recording walking tour...");
                } else if ("stop".equals(mode)) {
                    DcisClientMod.scanner.recordingTour = false;
                    JsonObject pkt = new JsonObject();
                    pkt.addProperty("type", "tour");
                    JsonArray pts = new JsonArray();
                    for (double[] pt : DcisClientMod.scanner.recordedTour) {
                        JsonArray a = new JsonArray();
                        a.add(pt[0]); a.add(pt[1]); a.add(pt[2]);
                        pts.add(a);
                    }
                    pkt.add("points", pts);
                    DcisClientMod.socket.send(pkt);
                    DcisClientMod.localMsg("Stopped tour & shared " + pts.size() + " points.");
                }
                return 1;
            })));

        d.register(ClientCommandManager.literal("dcis-log")
            .then(ClientCommandManager.argument("title", StringArgumentType.greedyString()).executes(ctx -> {
                return runCard("wiki_log", StringArgumentType.getString(ctx, "title"));
            })));

        d.register(ClientCommandManager.literal("dcis-recap").executes(ctx -> {
            if (!requireFeature("recap")) return 0;
            DcisClientMod.scanner.sendRecap(Minecraft.getInstance());
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-sos").executes(ctx -> {
            if (!requireFeature("snap")) return 0;
            Minecraft mc = Minecraft.getInstance();
            String hp = mc.player != null ? String.format("%.1f HP", mc.player.getHealth()) : "";
            DcisClientMod.media.captureAndSend(mc, "sos", "SOS", false, null,
                hp + "\n" + DcisClientMod.scanner.buildMetaSummary(mc), null);
            return 1;
        }));

        d.register(ClientCommandManager.literal("dcis-timer")
            .then(ClientCommandManager.argument("mins", FloatArgumentType.floatArg(0.1f, 360f))
                .executes(ctx -> startLocalTimer(FloatArgumentType.getFloat(ctx, "mins"), "Timer"))
                .then(ClientCommandManager.argument("label", StringArgumentType.greedyString())
                    .executes(ctx -> startLocalTimer(FloatArgumentType.getFloat(ctx, "mins"), StringArgumentType.getString(ctx, "label"))))));

        d.register(ClientCommandManager.literal("dcis-tts")
            .then(ClientCommandManager.argument("state", StringArgumentType.word()).executes(ctx -> {
                boolean val = parseOnOff(StringArgumentType.getString(ctx, "state"));
                DcisClientMod.config.setFeature("tts", val);
                DcisClientMod.socket.syncFeatures();
                DcisClientMod.localMsg("Discord TTS: " + (val ? "ON" : "OFF"));
                return 1;
            })));

        d.register(ClientCommandManager.literal("dcis-img")
            .then(ClientCommandManager.literal("off").executes(ctx -> {
                DcisClientMod.media.clearHudImage();
                DcisClientMod.localMsg("Cleared HUD image.");
                return 1;
            })));
    }

    private static int runSnap(String featureKey, String mode, String caption, boolean hideHud, String filter) {
        if (!requireFeature(featureKey)) return 0;
        DcisClientMod.media.captureAndSend(Minecraft.getInstance(), mode, caption, hideHud, filter, null, null);
        return 1;
    }

    private static int runCard(String mode, String title) {
        String key = "wiki_log".equals(mode) ? "wiki_log" : mode;
        if (!requireFeature(key)) return 0;
        Minecraft mc = Minecraft.getInstance();
        DcisClientMod.media.captureAndSend(mc, mode, title, false, null, DcisClientMod.scanner.buildMetaSummary(mc), null);
        return 1;
    }

    private static int requestHistory(int count) {
        if (!requireFeature("history")) return 0;
        JsonObject pkt = new JsonObject();
        pkt.addProperty("type", "history_req");
        pkt.addProperty("count", count);
        DcisClientMod.socket.send(pkt);
        return 1;
    }

    private static int startLocalTimer(float mins, String label) {
        if (!requireFeature("timer")) return 0;
        DcisClientMod.chaos.timerLabel = label;
        DcisClientMod.chaos.timerEndMs = System.currentTimeMillis() + (long) (mins * 60000f);
        DcisClientMod.localMsg("Started timer: " + label + " (" + mins + "m)");
        return 1;
    }

    private static boolean requireFeature(String key) {
        if (DcisClientMod.config.isEnabled(key)) return true;
        DcisClientMod.localMsg("Feature '" + key + "' is OFF. Run /dcis-toggle " + key + " on");
        return false;
    }

    private static boolean parseOnOff(String s) {
        return "on".equalsIgnoreCase(s) || "true".equalsIgnoreCase(s) || "1".equals(s);
    }
}
