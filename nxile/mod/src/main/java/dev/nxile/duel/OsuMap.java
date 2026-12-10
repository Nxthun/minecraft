package dev.nxile.duel;

import java.util.ArrayList;
import java.util.List;

/**
 * An osu! (standard mode) beatmap, read from its .osu text: the difficulty settings and the hit objects. Used on both
 * sides: the client plays it, the server re-scores the client's hit log against it. Sliders keep their head and end
 * time (the duel plays a slider as its head plus a hold); spinners are kept but not judged.
 */
public final class OsuMap {
    public static final int CIRCLE = 0, SLIDER = 1, SPINNER = 2;
    public static final int MAX_OBJECTS = 4000;

    /** One hit object: time and end in ms, position in osu! pixels (512x384), its number in the combo and combo index. */
    public record Obj(int t, int x, int y, int kind, int end, int num, int combo) {}

    public float hp = 5, cs = 4, od = 5, ar = 5, sliderMult = 1.4f;
    public int leadIn;
    public String title = "", artist = "", version = "";
    public final List<Obj> objects = new ArrayList<>();

    public int lengthMs() {
        return objects.isEmpty() ? 0 : objects.get(objects.size() - 1).end();
    }

    /** Parses .osu text; throws IllegalArgumentException when it has no playable objects. */
    public static OsuMap parse(String text) {
        OsuMap m = new OsuMap();
        String section = "";
        boolean arSet = false;
        List<double[]> timing = new ArrayList<>();   // {time, beatLength, uninherited}
        List<String[]> raw = new ArrayList<>();
        for (String line : text.split("\r?\n")) {
            line = line.strip();
            if (line.startsWith("﻿")) line = line.substring(1);
            if (line.isEmpty() || line.startsWith("//")) continue;
            if (line.startsWith("[") && line.endsWith("]")) { section = line; continue; }
            switch (section) {
                case "[General]" -> { if (key(line, "AudioLeadIn")) m.leadIn = (int) num(line); }
                case "[Metadata]" -> {
                    if (key(line, "Title")) m.title = val(line);
                    else if (key(line, "Artist")) m.artist = val(line);
                    else if (key(line, "Version")) m.version = val(line);
                }
                case "[Difficulty]" -> {
                    if (key(line, "HPDrainRate")) m.hp = (float) num(line);
                    else if (key(line, "CircleSize")) m.cs = (float) num(line);
                    else if (key(line, "OverallDifficulty")) m.od = (float) num(line);
                    else if (key(line, "ApproachRate")) { m.ar = (float) num(line); arSet = true; }
                    else if (key(line, "SliderMultiplier")) m.sliderMult = (float) num(line);
                }
                case "[TimingPoints]" -> {
                    String[] f = line.split(",");
                    if (f.length < 2) continue;
                    boolean un = f.length < 7 || f[6].strip().equals("1");
                    timing.add(new double[]{d(f[0]), d(f[1]), un ? 1 : 0});
                }
                case "[HitObjects]" -> { if (raw.size() < MAX_OBJECTS) raw.add(line.split(",")); }
                default -> {}
            }
        }
        if (!arSet) m.ar = m.od;
        m.cs = clamp(m.cs, 0, 10); m.od = clamp(m.od, 0, 10); m.ar = clamp(m.ar, 0, 10); m.hp = clamp(m.hp, 0, 10);
        timing.sort((a, b) -> Double.compare(a[0], b[0]));
        int num = 0, combo = 0;
        for (String[] f : raw) {
            if (f.length < 4) continue;
            int x = (int) d(f[0]), y = (int) d(f[1]), t = (int) d(f[2]), type = (int) d(f[3]);
            if ((type & 4) != 0 || num == 0) { combo++; num = 0; }
            num++;
            if ((type & 2) != 0 && f.length >= 8) {
                int slides = Math.max(1, (int) d(f[6]));
                double length = Math.max(0, d(f[7]));
                double[] tp = at(timing, t);
                int end = t + (int) Math.round(length / (m.sliderMult * 100 * tp[1]) * tp[0] * slides);
                m.objects.add(new Obj(t, x, y, SLIDER, Math.max(t, Math.min(end, t + 60_000)), num, combo));
            } else if ((type & 8) != 0) {
                int end = f.length >= 6 ? (int) d(f[5]) : t;
                m.objects.add(new Obj(t, 256, 192, SPINNER, Math.max(t, end), 0, combo));
                num = 0;
            } else {
                m.objects.add(new Obj(t, x, y, CIRCLE, t, num, combo));
            }
        }
        m.objects.sort((a, b) -> Integer.compare(a.t(), b.t()));
        if (m.objects.stream().noneMatch(o -> o.kind() != SPINNER)) throw new IllegalArgumentException("no hit objects");
        return m;
    }

    /** {beatLength of the uninherited point in effect, slider velocity multiplier} at time t. */
    private static double[] at(List<double[]> timing, int t) {
        double beat = 500, sv = 1;
        for (double[] p : timing) {
            if (p[0] > t + 1) break;
            if (p[2] == 1) { if (p[1] > 0) beat = p[1]; sv = 1; }
            else if (p[1] < 0) sv = clamp(-100.0 / p[1], 0.1, 10);
        }
        return new double[]{beat, sv};
    }

    private static boolean key(String line, String k) {
        return line.startsWith(k) && line.length() > k.length() && line.substring(k.length()).strip().startsWith(":");
    }

    private static String val(String line) {
        return line.substring(line.indexOf(':') + 1).strip();
    }

    private static double num(String line) {
        return d(val(line));
    }

    private static double d(String s) {
        try { return Double.parseDouble(s.strip()); } catch (NumberFormatException e) { return 0; }
    }

    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }
    private static double clamp(double v, double lo, double hi) { return Math.max(lo, Math.min(hi, v)); }
}
