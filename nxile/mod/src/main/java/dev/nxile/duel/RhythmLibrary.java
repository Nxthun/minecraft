package dev.nxile.duel;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.nxile.Nxile;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The rhythm duel's songs: a folder next to the server (never in the pack or the repo; the owner's osu! songs are
 * private), written by tools/rhythm_import.py from NxOsu's maps. index.json lists them; each has a .osu and an .ogg.
 * The server reads them on demand and sends the chosen one to the player's client.
 */
public final class RhythmLibrary {
    private RhythmLibrary() {}

    public static final String DIR = "nxile-rhythm";
    /** The client refuses bigger songs. */
    static final long MAX_AUDIO = 64L * 1024 * 1024;

    public record Song(String id, String title, String artist, String version, double stars, int lengthMs,
                       String map, String audio, String sha1, long size) {
        public boolean test() { return id.startsWith("test-"); }
    }

    private static final List<Song> SONGS = new ArrayList<>();
    private static Path dir;

    public static Path dir(MinecraftServer s) {
        return s.getServerDirectory().resolve(DIR);
    }

    public static synchronized String reload(MinecraftServer s) {
        SONGS.clear();
        dir = dir(s);
        Path idx = dir.resolve("index.json");
        if (!Files.isRegularFile(idx)) return "no songs (" + idx + " missing)";
        try {
            JsonElement root = JsonParser.parseString(Files.readString(idx, StandardCharsets.UTF_8));
            JsonArray a = root.isJsonObject() ? root.getAsJsonObject().getAsJsonArray("songs") : root.getAsJsonArray();
            for (JsonElement e : a) {
                JsonObject o = e.getAsJsonObject();
                String id = o.get("id").getAsString();
                if (!id.matches("[a-z0-9._-]{1,64}")) continue;
                String map = o.get("map").getAsString(), audio = o.get("audio").getAsString();
                if (!safe(map) || !safe(audio)) continue;
                Path af = dir.resolve(audio);
                if (!Files.isRegularFile(af) || !Files.isRegularFile(dir.resolve(map)) || Files.size(af) > MAX_AUDIO) {
                    Nxile.LOG.warn("[nxile-rhythm] song {} skipped: files missing or audio over {} bytes", id, MAX_AUDIO);
                    continue;
                }
                byte[] bytes = Files.readAllBytes(af);
                String sha = RhythmDuels.sha1(bytes);
                if (!sha.equals(str(o, "sha1"))) Nxile.LOG.info("[nxile-rhythm] song {}: index.json's sha1 is stale, using the file's", id);
                SONGS.add(new Song(id, str(o, "title"), str(o, "artist"), str(o, "version"),
                        o.has("stars") ? o.get("stars").getAsDouble() : 0, o.has("length_ms") ? o.get("length_ms").getAsInt() : 0,
                        map, audio, sha, bytes.length));
            }
        } catch (IOException | RuntimeException e) {
            Nxile.LOG.warn("[nxile-rhythm] index.json unreadable: {}", e.toString());
            return "index.json unreadable: " + e.getMessage();
        }
        Nxile.LOG.info("[nxile-rhythm] {} songs in {}", SONGS.size(), dir);
        return SONGS.size() + " songs";
    }

    /** A file name inside the folder: no paths, no "..". */
    private static boolean safe(String f) {
        return f.matches("[A-Za-z0-9._-]{1,96}") && !f.contains("..");
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
    }

    public static synchronized List<Song> all() { return List.copyOf(SONGS); }

    public static synchronized Song byId(String id) {
        for (Song s : SONGS) if (s.id().equals(id)) return s;
        return null;
    }

    /** A song for ladder level L: stars near 2.5 + 0.5 L (never a test song); null when there are none. */
    public static synchronized Song pick(int level, Random r) {
        double want = 2.5 + 0.5 * Math.max(0, level);
        double best = Double.MAX_VALUE;
        for (Song s : SONGS) if (!s.test()) best = Math.min(best, Math.abs(s.stars() - want));
        List<Song> near = new ArrayList<>();
        for (Song s : SONGS) if (!s.test() && Math.abs(s.stars() - want) <= best + 0.5) near.add(s);
        return near.isEmpty() ? null : near.get(r.nextInt(near.size()));
    }

    public static String mapText(Song s) throws IOException {
        return Files.readString(dir.resolve(s.map()), StandardCharsets.UTF_8);
    }

    public static byte[] audio(Song s) throws IOException {
        return Files.readAllBytes(dir.resolve(s.audio()));
    }
}
