package dev.nxile.client.identity;

import com.mojang.blaze3d.platform.NativeImage;
import dev.nxile.Nxile;
import dev.nxile.haven.IdentityNet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * J2 client side: every online house (name colour on nameplates), crest textures, and the Domain arrival card drawn with
 * the owner's crest. While that card shows, Traveler's Titles' popup is hidden (owner Dec 11: only the house card).
 */
@EventBusSubscriber(modid = Nxile.MODID, value = Dist.CLIENT)
public final class ClientHouses {
    private ClientHouses() {}

    static final Map<UUID, IdentityNet.Entry> HOUSES = new HashMap<>();
    /** Crest pixels (compared whole) -> texture; cleared past 256 so textures can't pile up. */
    record Key(int[] px, int size) {
        @Override public boolean equals(Object o) { return o instanceof Key k && k.size == size && Arrays.equals(k.px, px); }
        @Override public int hashCode() { return Arrays.hashCode(px) * 31 + size; }
    }
    static final Map<Key, ResourceLocation> TEXTURES = new HashMap<>();
    static int made;

    static ResourceLocation upload(int[] px, int s) {
        if (TEXTURES.size() >= 256) {
            for (ResourceLocation r : TEXTURES.values()) Minecraft.getInstance().getTextureManager().release(r);
            TEXTURES.clear();
        }
        NativeImage img = new NativeImage(s, s, true);
        fill(img, px, s);
        ResourceLocation id = ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "crest/" + (made++));
        Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(img));
        TEXTURES.put(new Key(px.clone(), s), id);
        return id;
    }

    static void fill(NativeImage img, int[] px, int s) {
        for (int i = 0; i < s * s; i++) {
            int argb = px[i];
            img.setPixelRGBA(i % s, i / s, (argb >>> 24) == 0 ? 0 : (argb & 0xFF00FF00) | (argb >> 16 & 0xFF) | (argb & 0xFF) << 16);
        }
    }

    /** The Workshop's live drawing: one texture, uploaded again when the pixels change. */
    static DynamicTexture live;
    static final ResourceLocation LIVE = ResourceLocation.fromNamespaceAndPath(Nxile.MODID, "crest/live");
    static int[] liveOf;

    static void drawLive(GuiGraphics g, int[] px, int x, int y) {
        int n = dev.nxile.haven.Identity.CREST;
        live(px);
        com.mojang.blaze3d.systems.RenderSystem.enableBlend();
        g.blit(LIVE, x, y, n, n, 0, 0, n, n, n, n);
    }

    /** The crest being edited as a texture, uploaded again only when it changed. */
    static ResourceLocation live(int[] px) {
        int n = dev.nxile.haven.Identity.CREST;
        if (live == null) {
            live = new DynamicTexture(n, n, true);
            Minecraft.getInstance().getTextureManager().register(LIVE, live);
        }
        if (liveOf == null || !Arrays.equals(liveOf, px)) {
            fill(live.getPixels(), px, n);
            live.upload();
            liveOf = px.clone();
        }
        return LIVE;
    }
    static final ResourceLocation TT_OVERLAY = ResourceLocation.fromNamespaceAndPath("travelerstitles", "overlay");

    static IdentityNet.Arrival card;
    static long cardAt;
    static final long CARD_MS = ArrivalCard.MS;

    public static void sync(IdentityNet.Sync s) {
        HOUSES.clear();
        for (IdentityNet.Entry e : s.houses()) HOUSES.put(e.id(), e);
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null) for (Player p : mc.level.players()) p.refreshDisplayName();
        Nxile.LOG.info("[nxile-identity] houses synced: {}", HOUSES.size());
    }

    public static void arrival(IdentityNet.Arrival a) {
        card = a;
        cardAt = 0;   // the clock starts once the world shows (the packet comes during the dimension change)
        Nxile.LOG.info("[nxile-identity] arrival card House {} / {} / {} rank {} lv {} (crest {} px)", a.house(), a.kingdom(), a.owner(), a.rank(), a.level(), a.crest().length);
    }

    static boolean cardShowing() { return card != null && (cardAt == 0 || System.currentTimeMillis() - cardAt < CARD_MS); }

    /** A crest as a 16x16 texture, made once per distinct drawing; null for no crest. */
    public static ResourceLocation texture(int[] px) {
        int n = dev.nxile.haven.Identity.CREST;
        if (px == null || px.length != n * n) return null;
        ResourceLocation have = TEXTURES.get(new Key(px, n));
        return have != null ? have : upload(px, n);
    }

    /** Offline hunters' houses the server sent for the phone (P1); online ones are in HOUSES. */
    static final Map<UUID, IdentityNet.Entry> KNOWN = new HashMap<>();

    public static void known(IdentityNet.Known k) {
        for (IdentityNet.Entry e : k.houses()) KNOWN.put(e.id(), e);
        Nxile.LOG.info("[nxile-identity] offline houses known: {}", KNOWN.size());
    }

    static IdentityNet.Entry entry(UUID u) { IdentityNet.Entry e = HOUSES.get(u); return e != null ? e : KNOWN.get(u); }

    public static int rgbOf(UUID u) { IdentityNet.Entry e = entry(u); return e == null ? -1 : e.rgb() & 0xFFFFFF; }
    public static int[] crestOf(UUID u) { IdentityNet.Entry e = entry(u); return e == null ? null : e.crest(); }

    /** The crest shrunk to s x s by box averaging (a cell is drawn when at least half of it is painted). */
    static int[] shrink(int[] px, int s) {
        int n = dev.nxile.haven.Identity.CREST, k = n / s;
        int[] out = new int[s * s];
        for (int y = 0; y < s; y++)
            for (int x = 0; x < s; x++) {
                int r = 0, gg = 0, b = 0, c = 0;
                for (int j = 0; j < k; j++)
                    for (int i = 0; i < k; i++) {
                        int v = px[(y * k + j) * n + x * k + i];
                        if (v == 0) continue;
                        r += v >> 16 & 255; gg += v >> 8 & 255; b += v & 255; c++;
                    }
                if (c * 2 >= k * k) out[y * s + x] = 0xFF000000 | (r / c) << 16 | (gg / c) << 8 | (b / c);
            }
        return out;
    }

    /** Draws a crest at x,y, size pixels square: the full crest from size 32 up, a shrunk copy (16, 8) below. */
    public static void drawCrest(GuiGraphics g, int[] px, int x, int y, int size) { drawCrestAlpha(g, px, x, y, size, 1f); }

    public static void drawCrestAlpha(GuiGraphics g, int[] px, int x, int y, int size, float alpha) {
        int n = dev.nxile.haven.Identity.CREST;
        if (px == null || px.length != n * n) return;
        ResourceLocation t;
        int ts = n;
        if (size >= n) t = texture(px);
        else {
            ts = size >= 16 ? 16 : 8;
            int[] sm = shrink(px, ts);
            t = TEXTURES.get(new Key(sm, ts));
            if (t == null) t = upload(sm, ts);
        }
        if (t == null) return;
        com.mojang.blaze3d.systems.RenderSystem.enableBlend();
        if (alpha < 1f) g.setColor(1f, 1f, 1f, alpha);
        g.blit(t, x, y, size, size, 0, 0, ts, ts, ts, ts);
        if (alpha < 1f) g.setColor(1f, 1f, 1f, 1f);
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onName(PlayerEvent.NameFormat e) {
        if (!e.getEntity().level().isClientSide) return;
        IdentityNet.Entry h = HOUSES.get(e.getEntity().getUUID());
        if (h != null) e.setDisplayname(e.getDisplayname().copy().withColor(h.rgb()));
    }

    @SubscribeEvent
    public static void onLayer(RenderGuiLayerEvent.Pre e) {
        if (TT_OVERLAY.equals(e.getName()) && cardShowing()) e.setCanceled(true);
    }

    @SubscribeEvent
    public static void onGui(RenderGuiEvent.Post e) {
        if (!cardShowing()) return;
        Minecraft mc = Minecraft.getInstance();
        if (cardAt == 0) {
            if (mc.screen != null || mc.player == null) return;
            cardAt = System.currentTimeMillis();
            mc.player.playSound(net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_RESONATE, 0.8f, 1.0f);
            Nxile.LOG.info("[nxile-identity] arrival card shown");
        }
        if (mc.options.hideGui) return;
        ArrivalCard.draw(e.getGuiGraphics(), mc.font, card, System.currentTimeMillis() - cardAt, e.getGuiGraphics().guiWidth());
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) {
        HOUSES.clear(); KNOWN.clear();
        card = null;
    }
}
