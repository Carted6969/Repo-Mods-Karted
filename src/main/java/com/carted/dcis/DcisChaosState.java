package com.carted.dcis;

import java.util.ArrayList;
import java.util.List;

public class DcisChaosState {
    public long flashbangUntil = 0;
    public long flipUntil = 0;
    public long drunkUntil = 0;
    public long quakeUntil = 0;
    public long blindUntil = 0;
    public long f5Until = 0;
    public long invertUntil = 0;
    public long heavyUntil = 0;
    public long hyperUntil = 0;
    public long shuffleUntil = 0;
    public long blueprintUntil = 0;
    public long sonarUntil = 0;
    public long panicUntil = 0;
    public long vanishHudUntil = 0;
    public long redactUntil = 0;
    public long blizzardUntil = 0;
    public long breachUntil = 0;
    public long blackoutUntil = 0;
    public long fakeKickUntil = 0;
    public long handScaleUntil = 0;
    public long voteBarUntil = 0;
    public long voteBarDurationMs = 15000;

    public String fakeKickReason = "Connection Lost: Timed out";
    public String handScaleMode = "normal";
    public String skyOverride = "";
    public String voteBarLabel = "";

    public double savedSensitivity = -1.0;
    public int savedFov = -1;
    public int savedRenderDistance = -1;
    public boolean savedHideGui = false;
    public boolean hidGuiForChaos = false;

    public String stickyNote = "";
    public String bossbarText = "";
    public long bossbarUntil = 0;
    public String tickerText = "";
    public String musicTitle = "";
    public String musicArtist = "";
    public String vcChannel = "";
    public List<String> vcMembers = new ArrayList<>();
    public List<String> friendLines = new ArrayList<>();
    public String timerLabel = "";
    public long timerEndMs = 0;
    public String typingUser = "";
    public long typingUntil = 0;
    public float auroraKp = 0f;
    public long auroraUntil = 0;

    public record Waypoint(double x, double y, double z, String label, long expiresAt) {}
    public record HoloNote(double x, double y, double z, String text) {}

    public final List<Waypoint> waypoints = new ArrayList<>();
    public final List<HoloNote> holoNotes = new ArrayList<>();
    public final List<double[]> tourTrail = new ArrayList<>();
    public final List<int[]> ghostBlocks = new ArrayList<>();

    public boolean isActive(long until) {
        return until > System.currentTimeMillis();
    }

    public boolean isFlipped() {
        return isActive(flipUntil);
    }

    public boolean isDrunk() {
        return isActive(drunkUntil);
    }

    public float getHandScale() {
        if (!isActive(handScaleUntil)) return 1.0f;
        if ("big".equalsIgnoreCase(handScaleMode)) return 2.8f;
        if ("tiny".equalsIgnoreCase(handScaleMode)) return 0.25f;
        return 1.0f;
    }

    public void clearChaos() {
        flashbangUntil = 0;
        flipUntil = 0;
        drunkUntil = 0;
        quakeUntil = 0;
        blindUntil = 0;
        f5Until = 0;
        invertUntil = 0;
        heavyUntil = 0;
        hyperUntil = 0;
        shuffleUntil = 0;
        blueprintUntil = 0;
        sonarUntil = 0;
        panicUntil = 0;
        vanishHudUntil = 0;
        redactUntil = 0;
        blizzardUntil = 0;
        breachUntil = 0;
        blackoutUntil = 0;
        fakeKickUntil = 0;
        handScaleUntil = 0;
        voteBarUntil = 0;
        skyOverride = "";
    }
}
