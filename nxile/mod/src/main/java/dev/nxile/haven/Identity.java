package dev.nxile.haven;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.nxile.Chat;
import dev.nxile.Nxile;
import dev.nxile.domain.DomainAccess;
import dev.nxile.domain.Domains;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.Scoreboard;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * J1 (design realms-loop-v1.md L60-64, L208-214, L236; owner picks Dec 11): the first-join arrival and the house card.
 * A house is a name, a 2-4 letter tag, one of 12 colours and one of 8 crests, plus where the player starts (the Nexus or
 * their Domain). One colour drives the nameplate, chat and tab name (a scoreboard team with a "[TAG] " prefix) and the
 * OPAC claim colour on the map; the crest and house show on the Hall plaque and on the Domain arrival title card.
 * Crest glyphs, colours, text and the arrival sound are PLACEHOLDERS until the owner approves art.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Identity {
    private Identity() {}

    public static final ChatFormatting[] COLOURS = {ChatFormatting.RED, ChatFormatting.GOLD, ChatFormatting.YELLOW, ChatFormatting.GREEN,
            ChatFormatting.DARK_GREEN, ChatFormatting.AQUA, ChatFormatting.DARK_AQUA, ChatFormatting.BLUE, ChatFormatting.LIGHT_PURPLE,
            ChatFormatting.DARK_PURPLE, ChatFormatting.WHITE, ChatFormatting.DARK_RED};
    public static final String[] CRESTS = {"✦", "☀", "☾", "⚔", "♜", "❖", "✚", "⚑"};
    public static final int NEXUS = 0, DOMAIN = 1;
    static final Pattern HOUSE = Pattern.compile("[A-Za-z0-9' -]{3,20}"), TAG = Pattern.compile("[A-Z0-9]{2,4}");
    static final String TEAM = "nxh_";

    /** rgb: any colour (owner Dec 11: custom colours). crest: 16x16 ARGB pixels drawn by the player, or empty. */
    record House(String name, String tag, int rgb, int[] crest, int spawn, int[] maps) {}   // maps: the Hall banner, 3x3 map ids (J2b)

    public static final int CREST = 32;   // owner Dec 11: 32x32 (was 16)

    static int paletteRgb(int i) {
        Integer c = COLOURS[Math.max(0, Math.min(COLOURS.length - 1, i))].getColor();
        return c == null ? 0xFFFFFF : c;
    }

    /** The server refuses house colours under this contrast against the chat backdrop #0B0E14 (spec: hard to read). */
    public static final double MIN_CONTRAST = 3.0;

    /** WCAG contrast of rgb against #0B0E14. */
    public static double contrast(int rgb) {
        double l1 = lum(rgb), l2 = lum(0x0B0E14);
        return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05);
    }

    public static double lum(int rgb) {
        double[] c = {(rgb >> 16 & 255) / 255.0, (rgb >> 8 & 255) / 255.0, (rgb & 255) / 255.0};
        for (int i = 0; i < 3; i++) c[i] = c[i] <= 0.03928 ? c[i] / 12.92 : Math.pow((c[i] + 0.055) / 1.055, 2.4);
        return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
    }

    /** A crest is empty or CREST x CREST pixels, each fully transparent (0) or an opaque colour. */
    static boolean validCrest(int[] px) {
        if (px.length == 0) return true;
        if (px.length != CREST * CREST) return false;
        for (int v : px) if (v != 0 && (v >>> 24) != 0xFF) return false;
        return true;
    }

    static final class Data extends SavedData {
        final Map<UUID, House> houses = new HashMap<>();
        static Data get(MinecraftServer s) {
            return s.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Data::new, Data::load, null), "nxile_identity");
        }
        static Data load(CompoundTag t, HolderLookup.Provider r) {
            Data d = new Data();
            for (String k : t.getAllKeys()) {
                CompoundTag c = t.getCompound(k);
                int rgb = c.contains("rgb") ? c.getInt("rgb") : paletteRgb(c.getInt("colour"));   // J1 saves had a palette index
                d.houses.put(UUID.fromString(k), new House(c.getString("name"), c.getString("tag"), rgb & 0xFFFFFF, c.getIntArray("crestpx"),
                        c.getInt("spawn"), c.getIntArray("maps")));
            }
            return d;
        }
        @Override public CompoundTag save(CompoundTag t, HolderLookup.Provider r) {
            houses.forEach((u, h) -> {
                CompoundTag c = new CompoundTag();
                c.putString("name", h.name); c.putString("tag", h.tag); c.putInt("rgb", h.rgb); c.putIntArray("crestpx", h.crest); c.putInt("spawn", h.spawn);
                c.putIntArray("maps", h.maps);
                t.put(u.toString(), c);
            });
            return t;
        }
    }

    static House house(MinecraftServer s, UUID u) { return Data.get(s).houses.get(u); }

    /** Players who shut the card this session: their questionnaire goes ahead. Cleared at logout. */
    static final Set<UUID> CLOSED = new HashSet<>();
    /** Login → ticks until the card opens (after the Nexus teleport and the client settling). */
    static final Map<UUID, Integer> PENDING = new HashMap<>();
    static final Map<UUID, Integer> LAST_SET = new HashMap<>();   // tick of the last saved house
    static final Map<UUID, String> LAST_CARD = new HashMap<>();   // "dimension@tick" of the last title card

    /** True while the house card comes first: the Domain questionnaire waits (DomainAccess.ensure). */
    public static boolean holdsQuestions(ServerPlayer p) {
        return house(p.getServer(), p.getUUID()) == null && !CLOSED.contains(p.getUUID()) && IdentityNet.has(p) && !(p instanceof FakePlayer);
    }

    public static boolean prefersNexus(ServerPlayer p) {
        House h = house(p.getServer(), p.getUUID());
        return h != null && h.spawn == NEXUS;
    }

    public static boolean prefersDomain(ServerPlayer p) {
        House h = house(p.getServer(), p.getUUID());
        return h != null && h.spawn == DOMAIN;
    }

    /** "House Ashford" or "" (Hall plaque; the crest itself hangs beside it as a map). */
    public static String houseLine(MinecraftServer s, UUID u) {
        House h = house(s, u);
        return h == null ? "" : "House " + h.name;
    }

    public static int rgb(MinecraftServer s, UUID u) {
        House h = house(s, u);
        return h == null ? 0xFFFFFF : h.rgb;
    }

    static List<IdentityNet.Entry> entries(MinecraftServer s) {
        List<IdentityNet.Entry> out = new ArrayList<>();
        for (ServerPlayer p : s.getPlayerList().getPlayers()) {
            House h = house(s, p.getUUID());
            if (h != null) out.add(new IdentityNet.Entry(p.getUUID(), h.name, h.tag, h.rgb, h.crest));
        }
        return out;
    }

    // ---- the crest on the Hall: a locked map, 128/CREST map pixels per crest pixel ---------------------------------

    static final int[] SHADE = {180, 220, 255, 135};   // MapColor.Brightness LOW, NORMAL, HIGH, LOWEST

    /** The colour a map shows for a packed map colour (0xRRGGBB). */
    public static int mapRgb(byte id) {
        int v = id & 255;
        net.minecraft.world.level.material.MapColor mc = net.minecraft.world.level.material.MapColor.byId(v >> 2);
        int sh = SHADE[v & 3];
        return (mc.col >> 16 & 255) * sh / 255 << 16 | (mc.col >> 8 & 255) * sh / 255 << 8 | (mc.col & 255) * sh / 255;
    }

    public static byte mapColour(int rgb) {
        int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255, best = 0;
        long bestD = Long.MAX_VALUE;
        for (int id = 1; id < 64; id++) {
            net.minecraft.world.level.material.MapColor mc = net.minecraft.world.level.material.MapColor.byId(id);
            if (mc == null || mc.col == 0) continue;
            for (int sh = 0; sh < 4; sh++) {
                int cr = (mc.col >> 16 & 255) * SHADE[sh] / 255, cg = (mc.col >> 8 & 255) * SHADE[sh] / 255, cb = (mc.col & 255) * SHADE[sh] / 255;
                long d = (long) (cr - r) * (cr - r) * 3 + (long) (cg - g) * (cg - g) * 4 + (long) (cb - b) * (cb - b) * 2;
                if (d < bestD) { bestD = d; best = id * 4 + sh; }
            }
        }
        return (byte) best;
    }

    // ---- the Hall banner: 3x3 locked maps (384x384 map pixels) behind the statue, owner Dec 11 ----------------------

    static final int BAN = 384;

    /** Colour of the banner canvas at x,y (0xRRGGBB), or -1 for transparent (the wall shows through). */
    static int bannerPixel(House h, int x, int y) {
        int rgb = h.rgb;
        if (y < 8) return x >= 56 && x < 328 ? (y < 2 ? 0xF6DC9A : y > 5 ? 0x7A5520 : 0xC9973F) : -1;   // the brass rod
        if (x < 72 || x >= 312) return -1;
        int notch = BAN - 72;
        double half = (x + 0.5) - 192;
        if (y >= notch && Math.abs(half) < (y - notch) * (120.0 / 72)) return -1;   // the swallowtail
        boolean edge = x < 78 || x >= 306 || y >= BAN - 6 || (y >= notch - 6 && Math.abs(half) < (y - notch + 6) * (120.0 / 72));
        if (edge) return x < 192 ? 0xF2C14E : 0xC9973F;
        int shade = y < 32 ? 150 : x < 84 ? 255 : x >= 300 ? 175 : 232;   // sleeve, lit left edge, shaded right edge
        int cx = x - 96, cy = y - 56;
        if (cx >= 0 && cx < 192 && cy >= 0 && cy < 192 && h.crest.length == CREST * CREST) {
            int px = h.crest[(cy / 6) * CREST + cx / 6];
            if (px != 0) return px & 0xFFFFFF;
        }
        return (rgb >> 16 & 255) * shade / 255 << 16 | (rgb >> 8 & 255) * shade / 255 << 8 | (rgb & 255) * shade / 255;
    }

    /** Test houses get a plain crest (a framed diamond in the house colour on gold) so the phone and Hall can show one. */
    static int[] testCrest(int rgb) {
        int[] px = new int[CREST * CREST];
        for (int y = 0; y < CREST; y++)
            for (int x = 0; x < CREST; x++) {
                int d = Math.abs(x - 15) + Math.abs(y - 15);
                boolean frame = x < 2 || y < 2 || x >= CREST - 2 || y >= CREST - 2;
                px[y * CREST + x] = 0xFF000000 | (frame ? 0x3A2A12 : d < 10 ? rgb : 0xF2C14E);
            }
        return px;
    }

    /** The banner's maps as they are (drawn when the house was saved); drawn now only when missing. */
    public static net.minecraft.world.level.saveddata.maps.MapId[] bannerMapIds(MinecraftServer s, UUID u) {
        House h = house(s, u);
        if (h == null) return null;
        if (h.maps.length == 9) {
            var out = new net.minecraft.world.level.saveddata.maps.MapId[9];
            boolean all = true;
            for (int m = 0; m < 9 && all; m++) {
                out[m] = new net.minecraft.world.level.saveddata.maps.MapId(h.maps[m]);
                all = s.overworld().getMapData(out[m]) != null;
            }
            if (all) return out;
        }
        return bannerMaps(s, u);
    }

    /** Changes when the crest or colour does (the Hall snapshot rebuilds the statue then). */
    public static int crestHash(MinecraftServer s, UUID u) {
        House h = house(s, u);
        return h == null ? 0 : java.util.Arrays.hashCode(h.crest) * 31 + h.rgb;
    }

    /** The nine maps of u's Hall banner, top-left first (made or redrawn as needed), or null without a house. */
    public static net.minecraft.world.level.saveddata.maps.MapId[] bannerMaps(MinecraftServer s, UUID u) {
        House h = house(s, u);
        if (h == null) return null;
        ServerLevel ow = s.overworld();
        int[] ids = h.maps.length == 9 ? h.maps.clone() : new int[]{-1, -1, -1, -1, -1, -1, -1, -1, -1};
        var out = new net.minecraft.world.level.saveddata.maps.MapId[9];
        boolean changed = false;
        Map<Integer, Byte> near = new HashMap<>();
        for (int m = 0; m < 9; m++) {
            var id = ids[m] >= 0 ? new net.minecraft.world.level.saveddata.maps.MapId(ids[m]) : null;
            var data = id == null ? null : ow.getMapData(id);
            if (data == null) {
                id = ow.getFreeMapId();
                data = net.minecraft.world.level.saveddata.maps.MapItemSavedData.createFresh(0, 0, (byte) 0, false, false, Haven.DIM).locked();
                ow.setMapData(id, data);
                ids[m] = id.id();
                changed = true;
            }
            int ox = (m % 3) * 128, oy = (m / 3) * 128;
            for (int y = 0; y < 128; y++)
                for (int x = 0; x < 128; x++) {
                    int c = bannerPixel(h, ox + x, oy + y);
                    data.setColor(x, y, c < 0 ? 0 : near.computeIfAbsent(c, Identity::mapColour));
                }
            out[m] = id;
        }
        if (changed) {
            Data d = Data.get(s);
            d.houses.put(u, new House(h.name, h.tag, h.rgb, h.crest, h.spawn, ids));
            d.setDirty();
        }
        return out;
    }

    // ---- the card ----------------------------------------------------------------------------------------------

    static void openCard(ServerPlayer p, boolean arrival, String error) { openCard(p, arrival, error, null); }

    /** keep: a refused submission, sent back so the player fixes one field instead of starting over. */
    static void openCard(ServerPlayer p, boolean arrival, String error, IdentityNet.Submit keep) {
        House h = house(p.getServer(), p.getUUID());
        if (arrival) faceHall(p);
        IdentityNet.open(p, keep != null ? new IdentityNet.Open(false, cut(keep.house(), 20), cut(keep.tag(), 4), keep.rgb(), validCrest(keep.crest()) ? keep.crest() : new int[0], keep.spawn(), error)
                : h == null ? new IdentityNet.Open(arrival, "", "", paletteRgb(7), new int[0], DOMAIN, error)
                : new IdentityNet.Open(arrival, h.name, h.tag, h.rgb, h.crest, h.spawn, error));
        Nxile.LOG.info("[identity] card sent to {} (arrival {}{})", p.getGameProfile().getName(), arrival, error.isEmpty() ? "" : ", error: " + error);
    }

    /** The arrival holds on the Hall: turn the player towards it (the Nexus spawn when no Hall is set). */
    static void faceHall(ServerPlayer p) {
        if (p.level().dimension() != Haven.DIM) return;
        BlockPos o = Hall.get(p.getServer()).origin;
        if (o == null) return;
        double dx = o.getX() + 0.5 - p.getX(), dy = o.getY() + 1.5 - p.getEyeY(), dz = o.getZ() + 0.5 - p.getZ();
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        p.teleportTo((ServerLevel) p.level(), p.getX(), p.getY(), p.getZ(), yaw, pitch);
    }

    static void handle(ServerPlayer p, IdentityNet.Submit s) {
        MinecraftServer srv = p.getServer();
        if (s.close()) {
            if (house(srv, p.getUUID()) == null && CLOSED.add(p.getUUID())) {
                Chat.info(p, "No house yet. ", Chat.suggest("make one", "/nxile look", "Open the house card", false), Chat.dim(" any time, or next login."));
                Nxile.LOG.info("[identity] {} closed the card without a house", p.getGameProfile().getName());
                afterCard(p, false);
            }
            return;
        }
        String name = s.house().trim().replaceAll(" +", " "), tag = s.tag().trim().toUpperCase(java.util.Locale.ROOT);
        String err = !HOUSE.matcher(name).matches() ? "House name: 3-20 letters, digits, spaces, ' or -."
                : !TAG.matcher(tag).matches() ? "Tag: 2-4 letters or digits."
                : s.rgb() < 0 || s.rgb() > 0xFFFFFF || !validCrest(s.crest()) || s.spawn() < NEXUS || s.spawn() > DOMAIN ? "Pick a colour, a crest and where you start."
                : contrast(s.rgb()) < MIN_CONTRAST ? "That colour is too dark to read in chat. Pick a brighter one."
                : taken(srv, p.getUUID(), tag) ? "The tag " + tag + " is taken. Pick another." : "";
        if (!err.isEmpty()) {
            Nxile.LOG.info("[identity] refused {}: {}", p.getGameProfile().getName(), err);
            Chat.warn(p, err);
            openCard(p, false, err, s);
            return;
        }
        House old = house(srv, p.getUUID());
        boolean first = old == null;
        Integer lastSet = LAST_SET.get(p.getUUID());
        if (lastSet != null && srv.getTickCount() - lastSet < 40) {   // 2 s between saved houses: each save redraws the Hall map and syncs everyone
            Chat.warn(p, "Wait a moment before changing your house again.");
            openCard(p, false, "Wait a moment before changing your house again.", s);
            return;
        }
        LAST_SET.put(p.getUUID(), srv.getTickCount());
        Data d = Data.get(srv);
        d.houses.put(p.getUUID(), new House(name, tag, s.rgb(), s.crest().clone(), s.spawn(), old == null ? new int[0] : old.maps));
        d.setDirty();
        apply(p);
        int drawn = 0;
        for (int v : s.crest()) if (v != 0) drawn++;
        Nxile.LOG.info("[identity] {} set house {} [{}] colour #{} crest {} px start {}", p.getGameProfile().getName(), name, tag,
                String.format("%06X", s.rgb()), drawn, s.spawn() == NEXUS ? "nexus" : "domain");
        Chat.info(p, "Welcome, ", Component.literal("House " + name).withColor(s.rgb()), ". ",
                Chat.dim("Change it any time: /nxile look"));
        if (first) afterCard(p, s.spawn() == DOMAIN);
    }

    /** The house card again for someone who still has none (they walked into their Domain's portal). */
    public static void reopen(ServerPlayer p) { openCard(p, false, "", null); }

    /** The card is done or shut: the questionnaire (or the trip home) goes ahead. */
    static void afterCard(ServerPlayer p, boolean home) {
        if (!Domains.enabled(p.getServer())) return;
        if (Domains.ownedBy(p.getServer(), p.getUUID()) != null) {
            if (home && p.level().dimension() == Haven.DIM && !DomainAccess.exempt(p)) DomainAccess.goHome(p);
        }
        else DomainAccess.ensure(p);   // asks the questionnaire; the Domain, once made, takes them home if they chose it
    }

    static String cut(String v, int n) { return v.length() > n ? v.substring(0, n) : v; }

    static boolean taken(MinecraftServer s, UUID self, String tag) {
        for (var e : Data.get(s).houses.entrySet()) if (!e.getKey().equals(self) && e.getValue().tag.equalsIgnoreCase(tag)) return true;
        return false;
    }

    // ---- applying a house ------------------------------------------------------------------------------------------

    static void apply(ServerPlayer p) {
        MinecraftServer s = p.getServer();
        House h = house(s, p.getUUID());
        if (h == null) return;
        Scoreboard sb = s.getScoreboard();
        String id = TEAM + p.getUUID().toString().substring(0, 12);
        PlayerTeam t = sb.getPlayerTeam(id);
        if (t == null) t = sb.addPlayerTeam(id);
        t.setColor(ChatFormatting.RESET);   // the name gets the exact colour from NameFormat (server: chat; client: nameplates)
        t.setPlayerPrefix(Component.literal("[" + h.tag + "] ").withColor(h.rgb));
        t.setDisplayName(Component.literal("House " + h.name));
        PlayerTeam cur = sb.getPlayersTeam(p.getScoreboardName());
        if (cur == null || cur != t && cur.getName().startsWith(TEAM)) sb.addPlayerToTeam(p.getScoreboardName(), t);
        else if (cur != t) Nxile.LOG.info("[identity] {} is in team {}; house prefix not applied", p.getGameProfile().getName(), cur.getName());
        claims(s, p.getUUID(), h);
        p.refreshDisplayName();
        p.refreshTabListName();
        bannerMaps(s, p.getUUID());
        Hall.snapshot(p);
        IdentityNet.syncAll(s);
    }

    /** The name in the house colour: chat and the server's copy of the name (the client does the same for nameplates). */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onName(PlayerEvent.NameFormat e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || p.getServer() == null) return;
        House h = house(p.getServer(), p.getUUID());
        if (h == null) return;
        MutableComponent name = e.getDisplayname().copy().withColor(h.rgb);
        if (h.crest.length == CREST * CREST) name = Component.empty().append(crestMark(p.getUUID())).append(name);   // siblings, so the name keeps the default font
        e.setDisplayname(name);
    }

    /** The client draws u's crest over this blank glyph (ChatCrestMixin). A client without the mod shows a missing-glyph box (the pack ships the mod). */
    public static final net.minecraft.resources.ResourceLocation CREST_FONT = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "crest");
    public static final String CREST_MARK = "nxcrest:";

    static MutableComponent crestMark(UUID u) {
        return Component.literal("\ue200").withStyle(s -> s.withFont(CREST_FONT).withInsertion(CREST_MARK + u)).append(Component.literal(" ").withStyle(s -> s.withFont(net.minecraft.network.chat.Style.DEFAULT_FONT)));
    }

    /** OPAC: the claim colour on the map and the claim name. Logged; a failure only skips it. */
    static void claims(MinecraftServer s, UUID u, House h) {
        try {
            var cfg = xaero.pac.common.server.api.OpenPACServerAPI.get(s).getPlayerConfigs().getLoadedConfig(u);
            var a = cfg.tryToSet(xaero.pac.common.server.player.config.api.PlayerConfigOptions.CLAIMS_COLOR, rgb(s, u));
            var b = cfg.tryToSet(xaero.pac.common.server.player.config.api.PlayerConfigOptions.CLAIMS_NAME, "House " + h.name);
            Nxile.LOG.info("[identity] claims colour {} name {}", a, b);
        } catch (Throwable t) {
            Nxile.LOG.warn("[identity] claims colour not set: {}", t.toString());
        }
    }

    /** The tab name in the house colour, before Titles adds a worn title to it (the team colour is RESET since J2). */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onTabBase(PlayerEvent.TabListNameFormat e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || e.getDisplayName() != null) return;
        House h = house(p.getServer(), p.getUUID());
        if (h != null) e.setDisplayName(p.getName().copy().withColor(h.rgb));
    }

    /** A set tab name makes the client skip the team: put the team's prefix back. */
    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onTabName(PlayerEvent.TabListNameFormat e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        House h = house(p.getServer(), p.getUUID());
        PlayerTeam t = p.getServer().getScoreboard().getPlayersTeam(p.getScoreboardName());
        if (h == null || t == null || !t.getName().startsWith(TEAM)) return;
        Component base = e.getDisplayName() != null ? e.getDisplayName() : p.getName().copy().withColor(h.rgb);
        e.setDisplayName(PlayerTeam.formatNameForTeam(t, base));
    }

    // ---- login, arrival card -------------------------------------------------------------------------------------

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || p instanceof FakePlayer) return;
        IdentityNet.forget(p.getUUID());   // also here: a phone request handled after the logout would fill it again
        if (house(p.getServer(), p.getUUID()) != null) apply(p);
        else {
            IdentityNet.syncAll(p.getServer());   // the newcomer learns everyone's house
            if (IdentityNet.has(p)) PENDING.put(p.getUUID(), 60);   // after the Nexus teleport, once the client shows the world
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        CLOSED.remove(e.getEntity().getUUID()); LAST_SET.remove(e.getEntity().getUUID());
        PENDING.remove(e.getEntity().getUUID());
        LAST_CARD.remove(e.getEntity().getUUID());
        IdentityNet.forget(e.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post e) {
        if (PENDING.isEmpty()) return;
        for (Iterator<Map.Entry<UUID, Integer>> it = PENDING.entrySet().iterator(); it.hasNext(); ) {
            var en = it.next();
            if (en.getValue() > 1) { en.setValue(en.getValue() - 1); continue; }
            it.remove();
            ServerPlayer p = e.getServer().getPlayerList().getPlayer(en.getKey());
            if (p != null && house(e.getServer(), p.getUUID()) == null) openCard(p, true, "");
        }
    }

    /** The owner's hunter level: live when online, else the Hall's last snapshot, else 1. */
    static int ownerLevel(MinecraftServer s, UUID u) {
        ServerPlayer o = s.getPlayerList().getPlayer(u);
        if (o != null) return dev.nxile.Hunter.data(o).level;
        CompoundTag c = Hall.get(s).snaps.get(u);
        return c != null && c.contains("level") ? Math.max(1, c.getInt("level")) : 1;
    }

    /** Entering a Domain: the owner's house as a title card, the kingdom word below, one sound. Once a minute per Domain. */
    @SubscribeEvent
    public static void onChangedDim(PlayerEvent.PlayerChangedDimensionEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || p instanceof FakePlayer) return;
        MinecraftServer s = p.getServer();
        Domains.Entry d = Domains.entry(s, e.getTo());
        if (d == null || d.owner == null) return;
        int now = s.getTickCount();
        String last = LAST_CARD.get(p.getUUID()), dim = e.getTo().location().toString();
        if (last != null && last.startsWith(dim + "@") && now - Integer.parseInt(last.substring(dim.length() + 1)) < 1200) return;
        LAST_CARD.put(p.getUUID(), dim + "@" + now);
        House h = house(s, d.owner);
        String word = dev.nxile.domain.Questionnaire.word(s, d.owner);
        String ownerName = DomainAccess.ownerName(s, d);
        MutableComponent title = h == null ? Component.literal(ownerName + "'s Domain").withStyle(ChatFormatting.WHITE)
                : Component.literal("House " + h.name).withColor(h.rgb);
        MutableComponent sub = Component.literal(word == null || word.isEmpty() ? (h == null ? "" : ownerName + "'s Domain") : word).withStyle(ChatFormatting.GRAY);
        int lvl = ownerLevel(s, d.owner);
        if (IdentityNet.has(p)) IdentityNet.arrival(p, new IdentityNet.Arrival(h == null ? "" : h.name, word == null ? "" : word, ownerName,
                dev.nxile.Hunter.rank(lvl), lvl, h == null ? 0xE8E8E8 : h.rgb, h == null ? new int[0] : h.crest));
        else {   // a client without the mod: the vanilla title
            p.connection.send(new ClientboundSetTitlesAnimationPacket(10, 50, 15));
            p.connection.send(new ClientboundSetTitleTextPacket(title));
            p.connection.send(new ClientboundSetSubtitleTextPacket(sub));
            p.playNotifySound(SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.MASTER, 0.8f, 0.9f);   // a modded client plays it when the card shows
        }
        Nxile.LOG.info("[identity] arrival card for {}: {} / {}", p.getGameProfile().getName(), title.getString(), sub.getString());
    }

    // ---- commands --------------------------------------------------------------------------------------------------

    @SubscribeEvent
    public static void onCommands(RegisterCommandsEvent ev) {
        ev.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("look")
                .executes(c -> { ServerPlayer p = c.getSource().getPlayerOrException(); openCard(p, false, ""); return 1; })
                .then(Commands.literal("testset").requires(x -> x.hasPermission(2))
                        .then(Commands.argument("player", StringArgumentType.word()).then(Commands.argument("tag", StringArgumentType.word())
                                .then(Commands.argument("colour", IntegerArgumentType.integer(0, COLOURS.length - 1))
                                        .then(Commands.argument("house", StringArgumentType.greedyString()).executes(c -> {
                                            MinecraftServer s = c.getSource().getServer();
                                            var prof = DomainAccess.profile(s, StringArgumentType.getString(c, "player"), true);
                                            if (prof.isEmpty()) return 0;
                                            String hn = StringArgumentType.getString(c, "house").trim(), tg = StringArgumentType.getString(c, "tag").toUpperCase(java.util.Locale.ROOT);
                                            if (!HOUSE.matcher(hn).matches() || !TAG.matcher(tg).matches() || taken(s, prof.get().getId(), tg)) {
                                                c.getSource().sendFailure(Component.literal("bad house or tag, or the tag is taken"));
                                                return 0;
                                            }
                                            Data d = Data.get(s);
                                            House was = d.houses.get(prof.get().getId());   // keep its banner maps (review: ids leaked on every set)
                                            d.houses.put(prof.get().getId(), new House(hn, tg, paletteRgb(IntegerArgumentType.getInteger(c, "colour")), testCrest(paletteRgb(IntegerArgumentType.getInteger(c, "colour"))), DOMAIN, was == null ? new int[0] : was.maps));
                                            d.setDirty();
                                            ServerPlayer on = s.getPlayerList().getPlayer(prof.get().getId());
                                            if (on != null) apply(on);
                                            else IdentityNet.syncAll(s);   // P1: offline test hunters' houses reach the phone too
                                            Nxile.LOG.info("[identity] test house for {}", prof.get().getName());
                                            return 1;
                                        }))))))
                .then(Commands.literal("testreset").requires(x -> x.hasPermission(2))
                        .then(Commands.argument("player", StringArgumentType.word()).executes(c -> {
                            MinecraftServer s = c.getSource().getServer();
                            var prof = DomainAccess.profile(s, StringArgumentType.getString(c, "player"), true);
                            if (prof.isEmpty()) return 0;
                            Data d = Data.get(s);
                            d.houses.remove(prof.get().getId());
                            d.setDirty();
                            PlayerTeam t = s.getScoreboard().getPlayerTeam(TEAM + prof.get().getId().toString().substring(0, 12));
                            if (t != null) s.getScoreboard().removePlayerTeam(t);
                            CLOSED.remove(prof.get().getId());
                            ServerPlayer on = s.getPlayerList().getPlayer(prof.get().getId());
                            if (on != null) { on.refreshDisplayName(); on.refreshTabListName(); }
                            IdentityNet.syncAll(s);
                            Nxile.LOG.info("[identity] house of {} cleared", prof.get().getName());
                            return 1;
                        })))));
    }
}
