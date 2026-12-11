package dev.nxile;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;

import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Hunter Level rules (locked decisions 3, Dec 6; numbers are first-pass placeholders for tuning).
 * Ranks: E 1-9, D 10-19, C 20-29, B 30-39, A 40-49, S 50-60.
 */
public final class Hunter {
    public static final int MAX_LEVEL = 60;
    /** Non-combat Hunter XP allowed per Eastern day. */
    public static final int NONCOMBAT_DAILY_CAP = 400;
    /** Raids and exploring (design L294-297; research_notes/xp-pacing-2026-12-11.md). Placeholder amounts. */
    public static final int RAID_XP_EXTRACT = 500, RAID_XP_DEFEND = 600, RAID_XP_KILL = 400, BIOME_XP = 25;
    /** Rested pool cap and how long it takes to fill (about 3 days offline). */
    public static final int RESTED_CAP = 3000;
    public static final long RESTED_FILL_MS = 72L * 3600 * 1000;
    public static final String SKILL_CATEGORY = "puffish_skills:hunter";
    public static final ZoneId RESET_ZONE = ZoneId.of("America/New_York");
    private static final String[] RANKS = {"E", "D", "C", "B", "A", "S"};
    private static final ChatFormatting[] RANK_COLORS = {ChatFormatting.GRAY, ChatFormatting.GREEN, ChatFormatting.AQUA,
            ChatFormatting.LIGHT_PURPLE, ChatFormatting.GOLD, ChatFormatting.RED};

    public enum Source { COMBAT, NONCOMBAT, ADMIN }

    private Hunter() {}

    public static HunterData data(ServerPlayer p) {
        return p.getData(NxAttachments.HUNTER);
    }

    /** XP needed to go from {@code level} to {@code level + 1}. */
    public static int xpToNext(int level) {
        return 20 + (int) Math.round(80 * Math.pow(level, 1.6));
    }

    public static int rankIndex(int level) {
        return Math.min(5, Math.max(0, level / 10));
    }

    public static String rank(int level) {
        return RANKS[rankIndex(level)];
    }

    public static ChatFormatting rankColor(int level) {
        return RANK_COLORS[rankIndex(level)];
    }

    /** Midnight-Eastern day number used by every daily reset (owner, Dec 6). */
    public static long today() {
        return LocalDate.now(RESET_ZONE).toEpochDay();
    }

    public static int add(ServerPlayer p, int amount, Source src) {
        return add(p, amount, src, src == Source.COMBAT ? "Kill" : src == Source.NONCOMBAT ? "Skill" : "Admin");
    }

    /** Adds Hunter XP; {@code what} names the source on the HUD ("Zombie", "Mining"). */
    public static int add(ServerPlayer p, int amount, Source src, String what) {
        if (p instanceof net.neoforged.neoforge.common.util.FakePlayer) return 0;   // no HUD connection; fake killers (tests, mod machines) earn nothing
        if (amount <= 0 || p.getServer() == null) return 0;
        HunterData d = data(p);
        if (d.level >= MAX_LEVEL) return 0;   // before the daily room and rested pool are spent
        if (src == Source.NONCOMBAT) {
            long day = today();
            if (d.ncDay != day) { d.ncDay = day; d.ncXp = 0; }
            int room = Math.max(0, NONCOMBAT_DAILY_CAP - d.ncXp);
            amount = Math.min(amount, room);
            if (amount <= 0) return 0;
            d.ncXp += amount;
        }
        int bonus = 0;
        if (src == Source.COMBAT && d.rested > 0) {
            bonus = Math.min(amount, d.rested);
            d.rested -= bonus;
        }
        int total = amount + bonus;
        if (d.level >= MAX_LEVEL) return 0;
        d.xp += total;
        int before = d.level;
        while (d.level < MAX_LEVEL && d.xp >= xpToNext(d.level)) {
            d.xp -= xpToNext(d.level);
            d.level++;
        }
        if (d.level >= MAX_LEVEL) d.xp = 0;
        HudNet.xp(p, total, what, d);   // the HUD's XP card (was an action-bar line)
        if (d.level > before) onLevelUp(p, before, d);
        p.setData(NxAttachments.HUNTER, d);
        if (src == Source.ADMIN && total > 0) Nxile.LOG.info("[xp] {} +{} ({})", p.getGameProfile().getName(), total, what);
        return total;
    }

    private static void onLevelUp(ServerPlayer p, int before, HunterData d) {
        syncSkillPoints(p, d);
        HudNet.levelUp(p, before, d.level, rankIndex(d.level) > rankIndex(before));   // the HUD's level card (was a title)
        p.level().playSound(null, p.blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.8f, 1.2f);
        if (rankIndex(d.level) > rankIndex(before)) {
            Progress.syncRank(p, d.level);   // questbook hook (Reassessment quests)
            MinecraftServer s = p.getServer();
            Chat.broadcast(s, Chat.Ch.HUNTER, Chat.hi(Chat.Ch.HUNTER, p.getGameProfile().getName()), " reached ",
                    Component.literal("Rank " + rank(d.level)).withStyle(rankColor(d.level)));
        }
    }

    /** Pufferfish's Skills points = one per Hunter Level above 1. */
    public static void syncSkillPoints(ServerPlayer p, HunterData d) {
        int owed = (d.level - 1) - d.pointsGiven;
        if (owed <= 0 || p.getServer() == null) return;
        String cmd = "puffish_skills points add " + p.getGameProfile().getName() + " " + SKILL_CATEGORY + " " + owed;
        try {
            // only count the points once Pufferfish accepted them, so a config error never eats a player's points
            int r = p.getServer().getCommands().getDispatcher().execute(cmd, p.getServer().createCommandSourceStack().withSuppressedOutput());
            if (r > 0) d.pointsGiven += owed;
        } catch (Exception ex) {
            Nxile.LOG.warn("Nxile: could not give {} skill points to {}: {}", owed, p.getGameProfile().getName(), ex.getMessage());
        }
    }

    public static Component profile(ServerPlayer p) {
        HunterData d = data(p);
        String next = d.level >= MAX_LEVEL ? "max" : d.xp + "/" + xpToNext(d.level);
        long day = today();
        int ncLeft = NONCOMBAT_DAILY_CAP - (d.ncDay == day ? d.ncXp : 0);
        Chat.Ch h = Chat.Ch.HUNTER;
        return Chat.line(h, "Hunter ", Component.literal("Rank " + rank(d.level)).withStyle(rankColor(d.level), ChatFormatting.BOLD),
                Chat.dim("  ·  "), "Level ", Chat.hi(h, d.level), Chat.dim("  ·  XP " + next),
                "\n   ", Chat.dim("Rested bonus: "), Chat.hi(h, d.rested), Chat.dim("   Non-combat XP left today: "), Chat.hi(h, ncLeft),
                "\n   ", Chat.dim("Daily streak: "), Chat.hi(Chat.Ch.SHARD, d.streak),
                d.claimDay == day ? Chat.dim(" (claimed today)") : Component.empty().append(" ").append(Chat.button("Claim", "/nxile daily", "Claim today's Shards")),
                "\n   ", Chat.dim("Rift tokens: "), Chat.hi(Chat.Ch.RIFT, d.tokens));
    }
}
