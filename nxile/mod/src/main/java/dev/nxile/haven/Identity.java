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

import java.util.HashMap;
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

    record House(String name, String tag, int colour, int crest, int spawn) {}

    static final class Data extends SavedData {
        final Map<UUID, House> houses = new HashMap<>();
        static Data get(MinecraftServer s) {
            return s.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(Data::new, Data::load, null), "nxile_identity");
        }
        static Data load(CompoundTag t, HolderLookup.Provider r) {
            Data d = new Data();
            for (String k : t.getAllKeys()) {
                CompoundTag c = t.getCompound(k);
                d.houses.put(UUID.fromString(k), new House(c.getString("name"), c.getString("tag"), c.getInt("colour"), c.getInt("crest"), c.getInt("spawn")));
            }
            return d;
        }
        @Override public CompoundTag save(CompoundTag t, HolderLookup.Provider r) {
            houses.forEach((u, h) -> {
                CompoundTag c = new CompoundTag();
                c.putString("name", h.name); c.putString("tag", h.tag); c.putInt("colour", h.colour); c.putInt("crest", h.crest); c.putInt("spawn", h.spawn);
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

    /** "✦ House Ashford" or "" (Hall plaque). */
    public static String houseLine(MinecraftServer s, UUID u) {
        House h = house(s, u);
        return h == null ? "" : CRESTS[h.crest] + " House " + h.name;
    }

    public static int rgb(MinecraftServer s, UUID u) {
        House h = house(s, u);
        Integer c = h == null ? null : COLOURS[h.colour].getColor();
        return c == null ? 0xFFFFFF : c;
    }

    // ---- the card ----------------------------------------------------------------------------------------------

    static void openCard(ServerPlayer p, boolean arrival, String error) { openCard(p, arrival, error, null); }

    /** keep: a refused submission, sent back so the player fixes one field instead of starting over. */
    static void openCard(ServerPlayer p, boolean arrival, String error, IdentityNet.Submit keep) {
        House h = house(p.getServer(), p.getUUID());
        if (arrival) faceHall(p);
        IdentityNet.open(p, keep != null ? new IdentityNet.Open(false, cut(keep.house(), 20), cut(keep.tag(), 4), keep.colour(), keep.crest(), keep.spawn(), error)
                : h == null ? new IdentityNet.Open(arrival, "", "", 7, 0, DOMAIN, error)
                : new IdentityNet.Open(arrival, h.name, h.tag, h.colour, h.crest, h.spawn, error));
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
                Chat.info(p, "No house yet. ", Chat.suggest("[make one]", "/nxile look", "Open the house card", false), Chat.dim(" any time, or next login."));
                Nxile.LOG.info("[identity] {} closed the card without a house", p.getGameProfile().getName());
                afterCard(p, false);
            }
            return;
        }
        String name = s.house().trim().replaceAll(" +", " "), tag = s.tag().trim().toUpperCase(java.util.Locale.ROOT);
        String err = !HOUSE.matcher(name).matches() ? "House name: 3-20 letters, digits, spaces, ' or -."
                : !TAG.matcher(tag).matches() ? "Tag: 2-4 letters or digits."
                : s.colour() < 0 || s.colour() >= COLOURS.length || s.crest() < 0 || s.crest() >= CRESTS.length || s.spawn() < NEXUS || s.spawn() > DOMAIN ? "Pick a colour, a crest and where you start."
                : taken(srv, p.getUUID(), tag) ? "The tag " + tag + " is taken. Pick another." : "";
        if (!err.isEmpty()) {
            Nxile.LOG.info("[identity] refused {}: {}", p.getGameProfile().getName(), err);
            Chat.warn(p, err);
            openCard(p, false, err, s);
            return;
        }
        boolean first = house(srv, p.getUUID()) == null;
        Data d = Data.get(srv);
        d.houses.put(p.getUUID(), new House(name, tag, s.colour(), s.crest(), s.spawn()));
        d.setDirty();
        apply(p);
        Nxile.LOG.info("[identity] {} set house {} [{}] colour {} crest {} start {}", p.getGameProfile().getName(), name, tag, s.colour(), s.crest(),
                s.spawn() == NEXUS ? "nexus" : "domain");
        Chat.info(p, "Welcome, ", Component.literal(CRESTS[s.crest()] + " House " + name).withStyle(COLOURS[s.colour()]), ". ",
                Chat.dim("Change it any time: /nxile look"));
        if (first) afterCard(p, s.spawn() == DOMAIN);
    }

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
        ChatFormatting c = COLOURS[h.colour];
        t.setColor(c);
        t.setPlayerPrefix(Component.literal("[" + h.tag + "] ").withStyle(c));
        t.setDisplayName(Component.literal("House " + h.name));
        PlayerTeam cur = sb.getPlayersTeam(p.getScoreboardName());
        if (cur == null || cur != t && cur.getName().startsWith(TEAM)) sb.addPlayerToTeam(p.getScoreboardName(), t);
        else if (cur != t) Nxile.LOG.info("[identity] {} is in team {}; house prefix not applied", p.getGameProfile().getName(), cur.getName());
        claims(s, p.getUUID(), h);
        p.refreshDisplayName();
        p.refreshTabListName();
        Hall.snapshot(p);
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

    /** With a title worn, the tab name is set (Titles) and the client skips the team: put the team's prefix and colour back. */
    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onTabName(PlayerEvent.TabListNameFormat e) {
        if (e.getDisplayName() == null || !(e.getEntity() instanceof ServerPlayer p)) return;
        PlayerTeam t = p.getServer().getScoreboard().getPlayersTeam(p.getScoreboardName());
        if (t != null && t.getName().startsWith(TEAM)) e.setDisplayName(PlayerTeam.formatNameForTeam(t, e.getDisplayName()));
    }

    // ---- login, arrival card -------------------------------------------------------------------------------------

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || p instanceof FakePlayer) return;
        if (house(p.getServer(), p.getUUID()) != null) apply(p);
        else if (IdentityNet.has(p)) PENDING.put(p.getUUID(), 60);   // after the Nexus teleport, once the client shows the world
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        CLOSED.remove(e.getEntity().getUUID());
        PENDING.remove(e.getEntity().getUUID());
        LAST_CARD.remove(e.getEntity().getUUID());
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
                : Component.literal(CRESTS[h.crest] + " House " + h.name).withStyle(COLOURS[h.colour]);
        MutableComponent sub = Component.literal(word == null || word.isEmpty() ? (h == null ? "" : ownerName + "'s Domain") : word).withStyle(ChatFormatting.GRAY);
        p.connection.send(new ClientboundSetTitlesAnimationPacket(10, 50, 15));
        p.connection.send(new ClientboundSetTitleTextPacket(title));
        p.connection.send(new ClientboundSetSubtitleTextPacket(sub));
        p.playNotifySound(SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.MASTER, 0.8f, 0.9f);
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
                                            d.houses.put(prof.get().getId(), new House(hn, tg, IntegerArgumentType.getInteger(c, "colour"), 0, DOMAIN));
                                            d.setDirty();
                                            ServerPlayer on = s.getPlayerList().getPlayer(prof.get().getId());
                                            if (on != null) apply(on);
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
                            Nxile.LOG.info("[identity] house of {} cleared", prof.get().getName());
                            return 1;
                        })))));
    }
}
