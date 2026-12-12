package dev.nxile.haven;

import dev.nxile.Chat;
import dev.nxile.NxAttachments;
import dev.nxile.Nxile;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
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

    static String chosen(ServerPlayer p) { return p.getData(NxAttachments.FLAGS).getString("mount"); }

    static void offer(ServerPlayer p) {
        if (dev.nxile.menu.MenuNet.has(p)) { HubMenus.stable(p); return; }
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
        if (p.isPassenger()) p.stopRiding();
        ItemStack armor = ItemStack.EMPTY;
        if (f.hasUUID("mount_id")) {
            UUID id = f.getUUID("mount_id");
            for (ServerLevel l : p.getServer().getAllLevels()) {
                Entity e = l.getEntity(id);
                if (e == null) continue;
                if (e instanceof AbstractHorse h && !h.getBodyArmorItem().isEmpty()) armor = h.getBodyArmorItem().copy();
                e.discard();
            }
        }
        if (!spawn(p, Base.valueOf(f.getString("mount")))) {
            if (!armor.isEmpty()) p.getInventory().placeItemBackInInventory(armor);
            Chat.warn(p, "Your mount can't come here.");
            return 0;
        }
        if (!armor.isEmpty()) {   // it keeps what it wore
            if (p.serverLevel().getEntity(p.getData(NxAttachments.FLAGS).getUUID("mount_id")) instanceof AbstractHorse h) h.setBodyArmorItem(armor);
            else p.getInventory().placeItemBackInInventory(armor);
        }
        p.level().playSound(null, p.blockPosition(), net.minecraft.sounds.SoundEvents.HORSE_AMBIENT, net.minecraft.sounds.SoundSource.NEUTRAL, 0.8f, 1f);
        Nxile.LOG.info("[nxile-mount] {} called a {} mount", p.getGameProfile().getName(), f.getString("mount").toLowerCase());
        Chat.info(p, "Your mount is here.");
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

    /** A mount left behind whose chunk loaded while its owner was away: gone when they log in. */
    static void sweep(ServerPlayer p) {
        for (ServerLevel l : p.getServer().getAllLevels()) {
            java.util.List<Entity> old = new java.util.ArrayList<>();
            for (Entity e : l.getAllEntities())
                if (e instanceof AbstractHorse h && e.getTags().contains("nxile_mount") && p.getUUID().equals(h.getOwnerUUID()) && stale(e)) old.add(e);
            for (Entity e : old) {
                giveBackArmor(e);
                e.discard();
                Nxile.LOG.info("[nxile-mount] removed an old mount of {}", p.getGameProfile().getName());
            }
        }
    }

    /** What a removed mount wore goes to its owner (online: stale() only knows those). */
    static void giveBackArmor(Entity e) {
        if (!(e instanceof AbstractHorse h) || h.getBodyArmorItem().isEmpty() || e.getServer() == null || h.getOwnerUUID() == null) return;
        ServerPlayer p = e.getServer().getPlayerList().getPlayer(h.getOwnerUUID());
        if (p != null) p.getInventory().placeItemBackInInventory(h.getBodyArmorItem().copy());
    }

    /** The saddle a mount comes with: a new one each call, so it sells for nothing and never drops. */
    static boolean isMountSaddle(ItemStack s) {
        var d = s.get(net.minecraft.core.component.DataComponents.CUSTOM_DATA);
        return d != null && d.contains("nxile_mount");
    }

    private static ItemStack saddle() {
        ItemStack s = new ItemStack(Items.SADDLE);
        CompoundTag t = new CompoundTag();
        t.putBoolean("nxile_mount", true);
        s.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(t));
        return s;
    }

    private static boolean spawn(ServerPlayer p, Base b) {
        ServerLevel lvl = p.serverLevel();
        EntityType<? extends AbstractHorse> type = b == Base.SWIMMER ? EntityType.SKELETON_HORSE : EntityType.HORSE;
        AbstractHorse h = type.create(lvl);
        if (h == null) return false;
        var at = beside(p, h);
        h.moveTo(at.x, at.y, at.z, p.getYRot(), 0);
        h.tameWithName(p);
        h.setOwnerUUID(p.getUUID());
        h.equipSaddle(saddle(), null);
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
        // the new id first: stale() removes any mount that isn't the one on record, the new one included
        CompoundTag f = p.getData(NxAttachments.FLAGS);
        f.putUUID("mount_id", h.getUUID());
        p.setData(NxAttachments.FLAGS, f);
        if (!lvl.addFreshEntity(h)) {
            Nxile.LOG.warn("[nxile-mount] the mount of {} was refused by {}", p.getGameProfile().getName(), lvl.dimension().location());
            return false;
        }
        return true;
    }

    /** The first free spot around the player with ground under it (in front first), else where they stand. */
    private static net.minecraft.world.phys.Vec3 beside(ServerPlayer p, AbstractHorse h) {
        for (double d : new double[]{2, 3, 1.5})
            for (int i = 0; i < 8; i++) {
                double a = Math.toRadians(p.getYRot() + (i % 2 == 0 ? 1 : -1) * ((i + 1) / 2) * 45);
                for (int dy : new int[]{0, 1, -1, 2, -2}) {
                    net.minecraft.world.phys.Vec3 v = new net.minecraft.world.phys.Vec3(p.getX() - Math.sin(a) * d, p.getY() + dy, p.getZ() + Math.cos(a) * d);
                    var box = h.getDimensions(h.getPose()).makeBoundingBox(v);
                    if (p.level().noCollision(h, box) && !p.level().noCollision(h, box.move(0, -1, 0))) return v;
                }
            }
        return p.position();
    }

    private static void base(AbstractHorse h, Holder<Attribute> a, double v) {
        var inst = h.getAttribute(a);
        if (inst != null) inst.setBaseValue(v);
    }
}
