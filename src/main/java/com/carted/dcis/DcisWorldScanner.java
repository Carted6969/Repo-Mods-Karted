package com.carted.dcis;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class DcisWorldScanner {
    public long sessionStartMs = System.currentTimeMillis();
    public double distanceWalked = 0.0;
    public int snapsTaken = 0;
    public int deaths = 0;
    private double lastX = Double.NaN;
    private double lastZ = Double.NaN;
    private boolean wasDead = false;
    private boolean lowHpWarned = false;
    private long lastNearbyAlert = 0;

    public BlockPos measurePos1 = null;
    public boolean recordingTour = false;
    public final List<double[]> recordedTour = new ArrayList<>();

    public void tick(Minecraft mc, long tickCount) {
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null) return;

        if (!Double.isNaN(lastX)) {
            double dx = player.getX() - lastX;
            double dz = player.getZ() - lastZ;
            double step = Math.hypot(dx, dz);
            if (step < 12.0) distanceWalked += step;
        }
        lastX = player.getX();
        lastZ = player.getZ();

        boolean dead = player.getHealth() <= 0.0f;
        if (dead && !wasDead) {
            deaths++;
            if (DcisClientMod.config.isEnabled("auto_death_snap")) {
                DcisClientMod.media.captureAndSend(mc, "normal",
                    "Died at " + coordsString(player), false, null, null, null);
            }
            if (DcisClientMod.config.isEnabled("replay")) {
                DcisClientMod.media.dumpReplay();
            }
        }
        wasDead = dead;

        if (DcisClientMod.config.isEnabled("watchdog") && tickCount % 40 == 0) {
            if (player.getHealth() > 0 && player.getHealth() <= DcisClientMod.config.watchdogLowHp) {
                if (!lowHpWarned) {
                    lowHpWarned = true;
                    sendEmbed("Watchdog: Low Health",
                        "HP: " + String.format("%.1f", player.getHealth()) + " at " + coordsString(player),
                        0xE74C3C);
                }
            } else {
                lowHpWarned = false;
            }

            if (System.currentTimeMillis() - lastNearbyAlert > 30000) {
                for (Player other : level.players()) {
                    if (other == player) continue;
                    double dist = other.distanceTo(player);
                    if (dist <= DcisClientMod.config.watchdogPlayerRadius) {
                        lastNearbyAlert = System.currentTimeMillis();
                        sendEmbed("Watchdog: Player Nearby",
                            other.getName().getString() + " is " + String.format("%.1f", dist) + " blocks away.",
                            0xF39C12);
                        break;
                    }
                }
            }
        }

        if (recordingTour && tickCount % 15 == 0) {
            recordedTour.add(new double[]{player.getX(), player.getY() + 0.5, player.getZ()});
        }

        if (tickCount % 5 == 0) {
            long now = System.currentTimeMillis();
            DcisClientMod.chaos.waypoints.removeIf(w -> w.expiresAt() < now);
            for (DcisChaosState.Waypoint wp : DcisClientMod.chaos.waypoints) {
                for (int yOff = 0; yOff < 18; yOff += 2) {
                    level.addParticle(ParticleTypes.END_ROD, wp.x(), wp.y() + yOff, wp.z(), 0, 0.05, 0);
                }
            }
            for (DcisChaosState.HoloNote hn : DcisClientMod.chaos.holoNotes) {
                level.addParticle(ParticleTypes.GLOW, hn.x(), hn.y(), hn.z(), 0, 0.01, 0);
            }
            for (double[] pt : DcisClientMod.chaos.tourTrail) {
                level.addParticle(ParticleTypes.HAPPY_VILLAGER, pt[0], pt[1], pt[2], 0, 0.02, 0);
            }
            for (int[] gb : DcisClientMod.chaos.ghostBlocks) {
                level.addParticle(ParticleTypes.ELECTRIC_SPARK, gb[0] + 0.5, gb[1] + 0.5, gb[2] + 0.5, 0, 0, 0);
            }
        }

        if (tickCount % 200 == 0) {
            if (DcisClientMod.config.isEnabled("telemetry")) {
                sendTelemetry(mc);
            }
            if (DcisClientMod.config.isEnabled("friend_hud")) {
                JsonObject fs = new JsonObject();
                fs.addProperty("type", "friend_status");
                fs.addProperty("player", player.getName().getString());
                fs.addProperty("server", currentServerName(mc));
                fs.addProperty("dim", currentDimension(level));
                fs.addProperty("hp", Math.round(player.getHealth()));
                DcisClientMod.socket.send(fs);
            }
        }
    }

    public String coordsString(LocalPlayer p) {
        return p.getBlockX() + ", " + p.getBlockY() + ", " + p.getBlockZ();
    }

    public String currentDimension(ClientLevel level) {
        return level.dimension().location().getPath();
    }

    public String currentBiome(ClientLevel level, BlockPos pos) {
        return level.getBiome(pos).unwrapKey().map(k -> k.location().getPath()).orElse("unknown");
    }

    public String currentServerName(Minecraft mc) {
        if (mc.getCurrentServer() != null) return mc.getCurrentServer().ip;
        return "Singleplayer";
    }

    public String buildMetaSummary(Minecraft mc) {
        LocalPlayer p = mc.player;
        ClientLevel l = mc.level;
        if (p == null || l == null) return "";
        return "Coords: `" + coordsString(p) + "`\n"
            + "Dimension: `" + currentDimension(l) + "`\n"
            + "Biome: `" + currentBiome(l, p.blockPosition()) + "`\n"
            + "Facing: `" + p.getDirection().getName() + "`";
    }

    public void sendLocationCard(Minecraft mc, String label) {
        LocalPlayer p = mc.player;
        ClientLevel l = mc.level;
        if (p == null || l == null) return;
        JsonObject pkt = new JsonObject();
        pkt.addProperty("type", "loc");
        pkt.addProperty("label", label == null || label.isBlank() ? "Location" : label);
        pkt.addProperty("x", p.getBlockX());
        pkt.addProperty("y", p.getBlockY());
        pkt.addProperty("z", p.getBlockZ());
        pkt.addProperty("dimension", currentDimension(l));
        pkt.addProperty("biome", currentBiome(l, p.blockPosition()));
        DcisClientMod.socket.send(pkt);
    }

    public void sendHeldItem(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null) return;
        ItemStack stack = p.getMainHandItem();
        if (stack.isEmpty()) {
            DcisClientMod.localMsg("Hold an item first.");
            return;
        }
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        String body = "Name: **" + stack.getHoverName().getString() + "**\n"
            + "ID: `" + id + "`\n"
            + "Count: `" + stack.getCount() + "`\n"
            + (stack.isDamageableItem() ? "Durability: `" + (stack.getMaxDamage() - stack.getDamageValue()) + "/" + stack.getMaxDamage() + "`\n" : "");
        sendEmbed("Item Showcase", body, 0x9B59B6);
    }

    public void sendHotbarPalette(Minecraft mc, String title) {
        LocalPlayer p = mc.player;
        if (p == null) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 9; i++) {
            ItemStack st = p.getInventory().getItem(i);
            if (!st.isEmpty()) {
                sb.append(i + 1).append(". ").append(st.getHoverName().getString())
                  .append(" (`").append(BuiltInRegistries.ITEM.getKey(st.getItem()).getPath()).append("`)\n");
            }
        }
        if (sb.isEmpty()) {
            DcisClientMod.localMsg("Your hotbar is empty.");
            return;
        }
        sendEmbed(title == null || title.isBlank() ? "Hotbar Palette" : title, sb.toString(), 0x1ABC9C);
    }

    public void sendInventoryManifest(Minecraft mc) {
        LocalPlayer p = mc.player;
        ClientLevel l = mc.level;
        if (p == null || l == null) return;
        Map<String, Integer> counts = new HashMap<>();
        for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
            ItemStack st = p.getInventory().getItem(i);
            if (!st.isEmpty()) {
                String name = st.getHoverName().getString();
                counts.merge(name, st.getCount(), Integer::sum);
            }
        }
        List<Map.Entry<String, Integer>> sorted = new ArrayList<>(counts.entrySet());
        sorted.sort(Comparator.comparingInt((Map.Entry<String, Integer> e) -> e.getValue()).reversed());

        StringBuilder sb = new StringBuilder();
        JsonArray vaultItems = new JsonArray();
        for (Map.Entry<String, Integer> e : sorted) {
            sb.append(e.getValue()).append("x ").append(e.getKey()).append("\n");
            JsonObject it = new JsonObject();
            it.addProperty("name", e.getKey());
            it.addProperty("count", e.getValue());
            vaultItems.add(it);
        }
        sendEmbed("Inventory Manifest", sb.isEmpty() ? "Empty" : sb.toString(), 0x3498DB);

        if (DcisClientMod.config.isEnabled("vault")) {
            JsonObject v = new JsonObject();
            v.addProperty("type", "vault_sync");
            v.addProperty("coords", coordsString(p));
            v.addProperty("dimension", currentDimension(l));
            v.add("items", vaultItems);
            DcisClientMod.socket.send(v);
        }
    }

    public void readSignOrItem(Minecraft mc) {
        LocalPlayer p = mc.player;
        ClientLevel l = mc.level;
        if (p == null || l == null) return;
        if (mc.hitResult instanceof BlockHitResult bhr) {
            BlockEntity be = l.getBlockEntity(bhr.getBlockPos());
            if (be instanceof SignBlockEntity sign) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < 4; i++) {
                    String line = sign.getFrontText().getMessage(i, false).getString();
                    if (!line.isBlank()) sb.append(line).append("\n");
                }
                sendEmbed("Sign Text (" + bhr.getBlockPos().toShortString() + ")",
                    sb.isEmpty() ? "(Blank sign)" : sb.toString(), 0xE67E22);
                return;
            }
        }
        ItemStack held = p.getMainHandItem();
        if (!held.isEmpty()) {
            sendEmbed("Held Text / Item", held.getHoverName().getString(), 0xE67E22);
        } else {
            DcisClientMod.localMsg("Look at a sign or hold a book first.");
        }
    }

    public void scanCrosshair(Minecraft mc) {
        ClientLevel l = mc.level;
        if (l == null || mc.hitResult == null) return;
        if (mc.hitResult.getType() == HitResult.Type.BLOCK && mc.hitResult instanceof BlockHitResult bhr) {
            BlockPos pos = bhr.getBlockPos();
            BlockState state = l.getBlockState(pos);
            int light = l.getMaxLocalRawBrightness(pos.above());
            String body = "Block: `" + state.toString() + "`\n"
                + "Pos: `" + pos.toShortString() + "`\n"
                + "Light Level: `" + light + "`";
            sendEmbed("Block Inspector", body, 0x38BDF8);
        } else if (mc.hitResult.getType() == HitResult.Type.ENTITY && mc.hitResult instanceof EntityHitResult ehr) {
            Entity ent = ehr.getEntity();
            String extra = (ent instanceof LivingEntity le) ? ("\nHP: `" + String.format("%.1f/%.1f", le.getHealth(), le.getMaxHealth()) + "`") : "";
            sendEmbed("Entity Inspector",
                "Name: **" + ent.getName().getString() + "**\nPos: `" + ent.blockPosition().toShortString() + "`" + extra,
                0x38BDF8);
        } else {
            DcisClientMod.localMsg("Look directly at a block or entity.");
        }
    }

    public void measureCorner(Minecraft mc) {
        ClientLevel l = mc.level;
        if (l == null || !(mc.hitResult instanceof BlockHitResult bhr)) {
            DcisClientMod.localMsg("Look at a block to set a corner.");
            return;
        }
        BlockPos pos = bhr.getBlockPos();
        if (measurePos1 == null) {
            measurePos1 = pos;
            DcisClientMod.localMsg("Corner 1 set at " + pos.toShortString() + ". Run /dcis-measure again on Corner 2.");
            return;
        }
        int minX = Math.min(measurePos1.getX(), pos.getX());
        int maxX = Math.max(measurePos1.getX(), pos.getX());
        int minY = Math.min(measurePos1.getY(), pos.getY());
        int maxY = Math.max(measurePos1.getY(), pos.getY());
        int minZ = Math.min(measurePos1.getZ(), pos.getZ());
        int maxZ = Math.max(measurePos1.getZ(), pos.getZ());

        int w = maxX - minX + 1;
        int h = maxY - minY + 1;
        int d = maxZ - minZ + 1;
        long volume = (long) w * h * d;

        Map<String, Integer> top = new HashMap<>();
        if (volume <= 250000) {
            for (int x = minX; x <= maxX; x++) {
                for (int y = minY; y <= maxY; y++) {
                    for (int z = minZ; z <= maxZ; z++) {
                        BlockState bs = l.getBlockState(new BlockPos(x, y, z));
                        if (!bs.isAir()) {
                            String name = BuiltInRegistries.BLOCK.getKey(bs.getBlock()).getPath();
                            top.merge(name, 1, Integer::sum);
                        }
                    }
                }
            }
        }
        List<Map.Entry<String, Integer>> sorted = new ArrayList<>(top.entrySet());
        sorted.sort(Comparator.comparingInt((Map.Entry<String, Integer> e) -> e.getValue()).reversed());
        StringBuilder sb = new StringBuilder();
        sb.append("Size: `").append(w).append(" x ").append(h).append(" x ").append(d).append("` (Volume: `").append(volume).append("`)\n");
        if (!sorted.isEmpty()) {
            sb.append("Top blocks:\n");
            for (int i = 0; i < Math.min(5, sorted.size()); i++) {
                sb.append("- ").append(sorted.get(i).getKey()).append(": ").append(sorted.get(i).getValue()).append("\n");
            }
        }
        measurePos1 = null;
        sendEmbed("Build Dimensions", sb.toString(), 0x2ECC71);
        DcisClientMod.localMsg("Sent build dimensions to Discord.");
    }

    public void sendRadar(Minecraft mc) {
        LocalPlayer p = mc.player;
        ClientLevel l = mc.level;
        if (p == null || l == null) return;
        StringBuilder sb = new StringBuilder();
        for (Player other : l.players()) {
            if (other == p) continue;
            sb.append("- **").append(other.getName().getString()).append("** (")
              .append(String.format("%.1f", other.distanceTo(p))).append("m)\n");
        }
        sendEmbed("Nearby Player Radar", sb.isEmpty() ? "No other players in render range." : sb.toString(), 0xE67E22);
    }

    public void sendTelemetry(Minecraft mc) {
        LocalPlayer p = mc.player;
        ClientLevel l = mc.level;
        if (p == null || l == null) return;
        JsonObject pkt = new JsonObject();
        pkt.addProperty("type", "telemetry");
        pkt.addProperty("server", currentServerName(mc));
        pkt.addProperty("fps", mc.getFps());
        pkt.addProperty("ping", mc.getConnection() != null && mc.getConnection().getPlayerInfo(p.getUUID()) != null
            ? mc.getConnection().getPlayerInfo(p.getUUID()).getLatency() : 0);
        pkt.addProperty("players", l.players().size());
        pkt.addProperty("coords", coordsString(p));
        pkt.addProperty("biome", currentBiome(l, p.blockPosition()));
        pkt.addProperty("time", l.getDayTime() % 24000);
        DcisClientMod.socket.send(pkt);
    }

    public void sendRecap(Minecraft mc) {
        long mins = Math.max(1, (System.currentTimeMillis() - sessionStartMs) / 60000);
        String body = "Session Time: `" + mins + " min`\n"
            + "Distance Walked: `" + String.format("%.1f", distanceWalked) + " blocks`\n"
            + "Snaps Taken: `" + snapsTaken + "`\n"
            + "Deaths: `" + deaths + "`";
        sendEmbed("Session Recap", body, 0x3B82F6);
    }

    public void fire3dPing(Minecraft mc, String label) {
        if (mc.hitResult instanceof BlockHitResult bhr) {
            BlockPos pos = bhr.getBlockPos();
            JsonObject pkt = new JsonObject();
            pkt.addProperty("type", "ping_3d");
            pkt.addProperty("x", pos.getX() + 0.5);
            pkt.addProperty("y", pos.getY() + 1.0);
            pkt.addProperty("z", pos.getZ() + 0.5);
            pkt.addProperty("label", label == null ? "" : label);
            DcisClientMod.socket.send(pkt);
            DcisClientMod.localMsg("Pinged " + pos.toShortString());
        } else {
            DcisClientMod.localMsg("Look at a block to ping.");
        }
    }

    public void sendEmbed(String title, String body, int color) {
        JsonObject pkt = new JsonObject();
        pkt.addProperty("type", "embed");
        pkt.addProperty("title", title);
        pkt.addProperty("body", body);
        pkt.addProperty("color", color);
        DcisClientMod.socket.send(pkt);
    }
}
