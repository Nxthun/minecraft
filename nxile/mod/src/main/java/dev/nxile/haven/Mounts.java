package dev.nxile.haven;

import dev.nxile.Chat;
import dev.nxile.NxAttachments;
import dev.nxile.Nxile;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.core.Holder;

import java.util.UUID;

/**
 * Starter mount (locked decision 9): one of 3 bases, picked once. Placeholder looks (vanilla horses); each base has
 * its niche: ground = fastest on flat land, climber = steps up 2.5 blocks but slow, swimmer = skeleton horse (rides
 * underwater) that jumps best. The customise screen (colours, markings, saddle, name) comes later.
 */
public final class Mounts {
    public enum Base {
        GROUND("Ground", "Fastest on roads and flat land"),
        CLIMBER("Climber", "Walks up 2-3 block ledges, slow on flat land"),
        SWIMMER("Swimmer", "Fast in water, the best jumper");

        final String title, niche;

        Base(String title, String niche) {
            this.title = title;
            this.niche = niche;
        }
    }

    private Mounts() {}

    static void offer(ServerPlayer p) {
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        if (f.contains("mount")) {
            Chat.info(p, "Your ", Chat.hi(Chat.Ch.SYSTEM, f.getString("mount").toLowerCase()), " mount is yours for good.  ",
                    Chat.button("Call It", "/nxile mount call", "Bring your mount to you"));
            return;
        }
        Chat.info(p, "Choose your starter mount. ", Chat.dim("You only get one."));
        for (Base b : Base.values())
            p.sendSystemMessage(Component.empty().append("  ").append(Chat.button(b.title, "/nxile mount choose " + b.name().toLowerCase(), b.niche))
                    .append(Chat.dim("  " + b.niche)));
    }

    private static MutableComponent button(String text, String cmd, String hover) {
        return Component.literal(text).withStyle(s -> s.withColor(ChatFormatting.GREEN).withBold(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, cmd))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(hover))));
    }

    public static int choose(ServerPlayer p, Base b) {
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        if (f.contains("mount")) {
            Chat.warn(p, "You already chose a " + f.getString("mount").toLowerCase() + " mount.");
            return 0;
        }
        f.putString("mount", b.name());
        p.setData(NxAttachments.FLAGS, f);
        spawn(p, b);
        Chat.info(p, "Your ", Chat.hi(Chat.Ch.SYSTEM, b.title.toLowerCase()), " mount is ready.  ",
                Chat.button("Call It", "/nxile mount call", "Lost it? Bring your mount to you"));
        Nxile.LOG.info("[nxile-mount] {} chose {}", p.getGameProfile().getName(), b);
        dev.nxile.Progress.grant(p, "mount/chosen");   // questbook hook
        return 1;
    }

    /** Brings the player's mount to them: the old one (if loaded anywhere) is removed and a fresh one appears. */
    public static int call(ServerPlayer p) {
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        if (!f.contains("mount")) {
            Chat.warn(p, "Choose a starter mount at the Nexus stable first.");
            return 0;
        }
        if (dev.nxile.rift.Rifts.inRift(p)) {
            Chat.warn(p, "Mounts can't follow you into a rift.");
            return 0;
        }
        if (f.hasUUID("mount_id")) {
            UUID id = f.getUUID("mount_id");
            for (ServerLevel l : p.getServer().getAllLevels()) {
                Entity e = l.getEntity(id);
                if (e != null) e.discard();
            }
        }
        spawn(p, Base.valueOf(f.getString("mount")));
        return 1;
    }

    /** A mount that was replaced while its chunk was unloaded: remove it when it loads (owner online only). */
    static boolean stale(Entity e) {
        if (!e.getTags().contains("nxile_mount") || !(e instanceof AbstractHorse h) || h.getOwnerUUID() == null || e.getServer() == null) return false;
        ServerPlayer owner = e.getServer().getPlayerList().getPlayer(h.getOwnerUUID());
        if (owner == null) return false;
        CompoundTag f = owner.getData(NxAttachments.FLAGS);
        return f.hasUUID("mount_id") && !f.getUUID("mount_id").equals(e.getUUID());
    }

    private static void spawn(ServerPlayer p, Base b) {
        ServerLevel lvl = p.serverLevel();
        EntityType<? extends AbstractHorse> type = b == Base.SWIMMER ? EntityType.SKELETON_HORSE : EntityType.HORSE;
        AbstractHorse h = type.create(lvl);
        if (h == null) return;
        h.moveTo(p.getX() + 1.5, p.getY(), p.getZ(), p.getYRot(), 0);
        h.tameWithName(p);
        h.setOwnerUUID(p.getUUID());
        h.equipSaddle(new ItemStack(Items.SADDLE), null);
        h.setPersistenceRequired();
        h.setCustomName(Component.literal(p.getGameProfile().getName() + "'s " + b.title));
        switch (b) {
            case GROUND -> {
                base(h, Attributes.MOVEMENT_SPEED, 0.3375);
                base(h, Attributes.JUMP_STRENGTH, 0.75);
                base(h, Attributes.MAX_HEALTH, 26);
            }
            case CLIMBER -> {
                base(h, Attributes.MOVEMENT_SPEED, 0.2);
                base(h, Attributes.JUMP_STRENGTH, 0.6);
                base(h, Attributes.STEP_HEIGHT, 2.5);
                base(h, Attributes.SAFE_FALL_DISTANCE, 8);
                base(h, Attributes.MAX_HEALTH, 30);
            }
            case SWIMMER -> {
                base(h, Attributes.MOVEMENT_SPEED, 0.25);
                base(h, Attributes.JUMP_STRENGTH, 1.0);
                base(h, Attributes.WATER_MOVEMENT_EFFICIENCY, 1.0);
                base(h, Attributes.MAX_HEALTH, 22);
            }
        }
        h.setHealth(h.getMaxHealth());
        h.addTag("nxile_mount");
        lvl.addFreshEntity(h);
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        f.putUUID("mount_id", h.getUUID());
        p.setData(NxAttachments.FLAGS, f);
    }

    private static void base(AbstractHorse h, Holder<Attribute> a, double v) {
        var inst = h.getAttribute(a);
        if (inst != null) inst.setBaseValue(v);
    }
}
