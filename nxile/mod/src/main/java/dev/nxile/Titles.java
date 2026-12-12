package dev.nxile;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Equippable titles (locked LD 112; Phase 25). Earned through quest rewards (/nxile title grant), saved in the
 * player's FLAGS ("titles" list, "title" = equipped), one worn at a time, shown before the name in chat and the
 * tab list. Rank titles ("D-Rank Hunter") come from the Reassessment quests and are announced to the server.
 */
@EventBusSubscriber(modid = Nxile.MODID)
public final class Titles {
    private Titles() {}

    record Title(String text, ChatFormatting color, int rank) {}   // rank: -1 = not a rank title

    static final Map<String, Title> ALL = new LinkedHashMap<>();

    static {
        String[] r = {"e", "d", "c", "b", "a", "s"};
        for (int i = 0; i < 6; i++)
            ALL.put("rank_" + r[i], new Title(r[i].toUpperCase() + "-Rank Hunter", Hunter.rankColor(i * 10), i));
        ALL.put("thornbreaker", new Title("Thornbreaker", ChatFormatting.DARK_GREEN, -1));   // Twilight Forest chapter
        ALL.put("deep_5", new Title("Deepwalker", ChatFormatting.LIGHT_PURPLE, -1));   // Deep Rift tier 5: two-tone name
        ALL.put("deep_10", new Title("Abyssal", ChatFormatting.DARK_PURPLE, -1));   // tier 10: and the ember ring
    }

    /** The title's text as players read it ("D-Rank Hunter"); the id itself for an unknown id. */
    public static String label(String id) {
        Title t = ALL.get(id);
        return t == null ? id : t.text();
    }

    public static List<String> owned(ServerPlayer p) {
        List<String> out = new ArrayList<>();
        for (Tag t : p.getData(NxAttachments.FLAGS).getList("titles", Tag.TAG_STRING)) out.add(t.getAsString());
        return out;
    }

    public static String equipped(ServerPlayer p) {
        String t = p.getData(NxAttachments.FLAGS).getString("title");
        return ALL.containsKey(t) && owned(p).contains(t) ? t : "";
    }

    static MutableComponent text(String id) {
        Title t = ALL.get(id);
        return Component.literal(t.text()).withStyle(t.color());
    }

    private static void refresh(ServerPlayer p) {
        p.refreshDisplayName();
        p.refreshTabListName();
    }

    public static int grant(ServerPlayer p, String id) {
        Title t = ALL.get(id);
        if (t == null) return 0;
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        ListTag l = f.getList("titles", Tag.TAG_STRING);
        if (owned(p).contains(id)) return 0;
        l.add(StringTag.valueOf(id));
        f.put("titles", l);
        // a rank title replaces a worn lower rank title; any new title is worn if none is
        String worn = equipped(p);
        boolean hidden = f.getBoolean("title_hidden");   // the player hid titles (/nxile title off): keep it that way
        if (!hidden && (worn.isEmpty() || t.rank() >= 0 && ALL.get(worn).rank() >= 0 && ALL.get(worn).rank() < t.rank()))
            f.putString("title", id);
        p.setData(NxAttachments.FLAGS, f);
        refresh(p);
        Nxile.LOG.info("[nxile-title] {} earned title {}", p.getGameProfile().getName(), id);
        if (t.rank() > 0) announceRank(p, id);
        else Chat.send(p, Chat.Ch.TITLE, "New title ", text(id), "  ", Chat.button("Titles", "/nxile title", "Choose which title you wear"));
        return 1;
    }

    /** The reassessment moment: a server-wide line and a title card for the player. */
    private static void announceRank(ServerPlayer p, String id) {
        Title t = ALL.get(id);
        Chat.broadcast(p.getServer(), Chat.Ch.TITLE, Chat.hi(Chat.Ch.TITLE, p.getGameProfile().getName()), " has been reassessed: ",
                Component.literal(t.text()).withStyle(t.color(), ChatFormatting.BOLD));
        p.connection.send(new ClientboundSetTitlesAnimationPacket(10, 60, 20));
        p.connection.send(new ClientboundSetSubtitleTextPacket(Component.literal(t.text()).withStyle(t.color())));
        p.connection.send(new ClientboundSetTitleTextPacket(Component.literal("REASSESSED").withStyle(t.color(), ChatFormatting.BOLD)));
        p.level().playSound(null, p.blockPosition(), SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, SoundSource.PLAYERS, 1f, 1f);
    }

    public static int revoke(ServerPlayer p, String id) {
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        ListTag l = f.getList("titles", Tag.TAG_STRING);
        boolean had = l.removeIf(t -> t.getAsString().equals(id));
        f.put("titles", l);
        if (f.getString("title").equals(id)) f.remove("title");
        p.setData(NxAttachments.FLAGS, f);
        refresh(p);
        return had ? 1 : 0;
    }

    public static int equip(ServerPlayer p, String id) {
        if (!id.isEmpty() && !owned(p).contains(id)) {
            Chat.warn(p, "You have not earned that title.");
            return 0;
        }
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        if (id.isEmpty()) f.remove("title");
        else f.putString("title", id);
        f.putBoolean("title_hidden", id.isEmpty());
        p.setData(NxAttachments.FLAGS, f);
        refresh(p);
        if (id.isEmpty()) Chat.send(p, Chat.Ch.TITLE, "Title hidden. ", Chat.dim("Show one with /nxile title"));
        else Chat.send(p, Chat.Ch.TITLE, "Now wearing ", text(id));
        return 1;
    }

    public static int list(ServerPlayer p) {
        List<String> own = owned(p);
        if (own.isEmpty()) {
            Chat.warn(p, "No titles yet. Quests award them.");
            return 0;
        }
        String worn = equipped(p);
        p.sendSystemMessage(Chat.line(Chat.Ch.TITLE, Chat.hi(Chat.Ch.TITLE, "Your titles"), Chat.dim("  click to wear")));
        for (String id : own) {
            if (!ALL.containsKey(id)) continue;
            MutableComponent name = text(id).withStyle(s -> s.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/nxile title equip " + id))
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Wear this title"))));
            p.sendSystemMessage(Component.empty().append(Component.literal(id.equals(worn) ? "  > " : "    ")
                    .withStyle(s -> s.withColor(Chat.DIM))).append(name));
        }
        p.sendSystemMessage(Component.empty().append("  ").append(Chat.button("Hide Title", "/nxile title off", "Stop showing a title before your name")));
        return own.size();
    }

    private static Component prefixed(ServerPlayer p, Component name) {
        String id = equipped(p);
        if (id.isEmpty()) return name;
        name = dev.nxile.rift.Deep.name(p, name);
        // siblings of an empty root: the name keeps its own style (a dark-gray root would colour it too)
        return Component.empty().append(Component.literal("[").withStyle(ChatFormatting.DARK_GRAY)).append(text(id))
                .append(Component.literal("] ").withStyle(ChatFormatting.DARK_GRAY)).append(name);
    }

    @SubscribeEvent
    public static void onName(PlayerEvent.NameFormat e) {
        if (e.getEntity() instanceof ServerPlayer p) e.setDisplayname(prefixed(p, e.getDisplayname()));
    }

    @SubscribeEvent
    public static void onTabName(PlayerEvent.TabListNameFormat e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        Component base = e.getDisplayName() != null ? e.getDisplayName() : p.getName();
        if (!equipped(p).isEmpty()) e.setDisplayName(prefixed(p, base));
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent e) {
        var ids = (com.mojang.brigadier.suggestion.SuggestionProvider<net.minecraft.commands.CommandSourceStack>)
                (c, b) -> SharedSuggestionProvider.suggest(ALL.keySet(), b);
        e.getDispatcher().register(Commands.literal("nxile").then(Commands.literal("title")
                .executes(c -> list(c.getSource().getPlayerOrException()))
                .then(Commands.literal("equip").then(Commands.argument("id", StringArgumentType.word())
                        .suggests((c, b) -> SharedSuggestionProvider.suggest(owned(c.getSource().getPlayerOrException()), b))
                        .executes(c -> equip(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "id")))))
                .then(Commands.literal("off").executes(c -> equip(c.getSource().getPlayerOrException(), "")))
                .then(Commands.literal("grant").requires(s -> s.hasPermission(2))
                        .then(Commands.argument("player", EntityArgument.player()).then(Commands.argument("id", StringArgumentType.word())
                                .suggests(ids)
                                .executes(c -> grant(EntityArgument.getPlayer(c, "player"), StringArgumentType.getString(c, "id"))))))
                .then(Commands.literal("revoke").requires(s -> s.hasPermission(2))
                        .then(Commands.argument("player", EntityArgument.player()).then(Commands.argument("id", StringArgumentType.word())
                                .suggests(ids)
                                .executes(c -> revoke(EntityArgument.getPlayer(c, "player"), StringArgumentType.getString(c, "id"))))))
                .then(Commands.literal("of").requires(s -> s.hasPermission(2))   // test/admin: owned and worn titles
                        .then(Commands.argument("player", EntityArgument.player()).executes(c -> {
                            ServerPlayer p = EntityArgument.getPlayer(c, "player");
                            c.getSource().sendSuccess(() -> Component.literal(p.getGameProfile().getName() + " titles " + owned(p)
                                    + " wearing " + (equipped(p).isEmpty() ? "-" : equipped(p)) + " name "
                                    + Component.Serializer.toJson(p.getDisplayName(), p.registryAccess())), false);
                            return owned(p).size();
                        })))));
    }
}
