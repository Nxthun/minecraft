package dev.nxile.client.identity;

import dev.nxile.Nxile;
import dev.nxile.client.phone.PhoneDraw;
import dev.nxile.haven.Identity;
import dev.nxile.haven.IdentityNet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import org.lwjgl.glfw.GLFW;

/**
 * J1 house card (owner pick Dec 11): on a first join, a 6 s arrival (the world fades in from black, one line of text),
 * then the card: house name, tag, 12 colours, 8 crests, start in the Nexus or My Domain. Esc shuts it (the server asks
 * again next login). Phone palette and deepslate panel; crest glyphs, text and layout are PLACEHOLDERS.
 */
@net.neoforged.fml.common.EventBusSubscriber(modid = Nxile.MODID, value = net.neoforged.api.distmarker.Dist.CLIENT)
public final class IdentityScreen extends Screen {
    static final long ARRIVAL_MS = 6000;
    static final int W = 280, H = 212;
    static final String LINE = "The Nexus. Every hunter's road starts here.";

    private final IdentityNet.Open o;
    private final long opened = System.currentTimeMillis();
    private boolean arrival, submitted, logged;
    private EditBox house, tag;
    private int colour, crest, spawn;
    private String error;
    private int x0, y0;
    private boolean hidGui;   // the arrival hides the HUD (hotbar, chat); put back after

    IdentityScreen(IdentityNet.Open o) {
        super(Component.literal("Your house"));
        this.o = o;
        this.arrival = o.arrival();
        this.colour = Math.max(0, Math.min(Identity.COLOURS.length - 1, o.colour()));
        this.crest = Math.max(0, Math.min(Identity.CRESTS.length - 1, o.crest()));
        this.spawn = o.spawn() == Identity.NEXUS ? Identity.NEXUS : Identity.DOMAIN;
        this.error = o.error();
    }

    /** A card waiting for the world to show (loading screen) or for another screen (chat, inventory) to close. */
    private static IdentityNet.Open waiting;

    public static void open(IdentityNet.Open o) {
        waiting = o;
        tryOpen();
    }

    private static void tryOpen() {
        Minecraft mc = Minecraft.getInstance();
        if (waiting == null || mc.player == null || mc.level == null) return;
        if (mc.screen != null && !(mc.screen instanceof IdentityScreen)) return;
        IdentityNet.Open o = waiting;
        waiting = null;
        Nxile.LOG.info("[nxile-identity] card open (arrival {})", o.arrival());
        mc.setScreen(new IdentityScreen(o));
    }

    @net.neoforged.bus.api.SubscribeEvent
    public static void onClientTick(net.neoforged.neoforge.client.event.ClientTickEvent.Post e) { if (waiting != null) tryOpen(); }

    @net.neoforged.bus.api.SubscribeEvent
    public static void onLeave(net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut e) { waiting = null; }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    protected void init() {
        x0 = (width - W) / 2;
        y0 = (height - H) / 2;
        if (arrival) {   // the card's widgets come after the arrival
            if (!minecraft.options.hideGui) { minecraft.options.hideGui = true; hidGui = true; }
            return;
        }
        String hv = house != null ? house.getValue() : o.house(), tv = tag != null ? tag.getValue() : o.tag();
        house = new EditBox(font, x0 + 8, y0 + 36, 170, 16, Component.literal("House name"));
        house.setMaxLength(20);
        house.setValue(hv);
        tag = new EditBox(font, x0 + 186, y0 + 36, 50, 16, Component.literal("Tag"));
        tag.setMaxLength(4);
        tag.setFilter(s -> s.matches("[A-Za-z0-9]*"));
        tag.setValue(tv);
        addRenderableWidget(house);
        addRenderableWidget(tag);
        setInitialFocus(house);
        logged = false;
    }

    private void endArrival() {
        if (!arrival) return;
        arrival = false;
        showGui();
        Nxile.LOG.info("[nxile-identity] arrival done");
        rebuildWidgets();
    }

    @Override
    public void tick() {
        super.tick();
        if (arrival && System.currentTimeMillis() - opened >= ARRIVAL_MS) endArrival();
    }

    // ---- layout: x0/y0-relative boxes {x0, y0, x1, y1} ----------------------------------------------------------

    int[] swatch(int i) { int x = x0 + 8 + i * 22; return new int[]{x, y0 + 70, x + 18, y0 + 84}; }
    int[] crestBox(int i) { int x = x0 + 8 + i * 26; return new int[]{x, y0 + 102, x + 22, y0 + 124}; }
    int[] startBox(int which) { int x = which == Identity.NEXUS ? x0 + 8 : x0 + 108; return new int[]{x, y0 + 140, x + 94, y0 + 156}; }
    int[] confirmBox() { return new int[]{x0 + 8, y0 + H - 26, x0 + 120, y0 + H - 10}; }

    static boolean in(int[] b, double mx, double my) { return mx >= b[0] && mx < b[2] && my >= b[1] && my < b[3]; }

    /** For the tests: where the controls are, in window pixels. */
    private void logLayout() {
        double sx = 1.0 / width, sy = 1.0 / height;   // as fractions of the window (the test client clicks by fraction)
        java.util.function.Function<int[], String> c = b -> String.format(java.util.Locale.ROOT, "%.4f %.4f", (b[0] + b[2]) / 2.0 * sx, (b[1] + b[3]) / 2.0 * sy);
        Nxile.LOG.info("[nxile-identity] layout house {} tag {} colour0 {} colourstep {} crest0 {} creststep {} nexus {} domain {} confirm {}",
                c.apply(new int[]{house.getX(), house.getY(), house.getX() + house.getWidth(), house.getY() + house.getHeight()}),
                c.apply(new int[]{tag.getX(), tag.getY(), tag.getX() + tag.getWidth(), tag.getY() + tag.getHeight()}),
                c.apply(swatch(0)), String.format(java.util.Locale.ROOT, "%.4f", 22 * sx), c.apply(crestBox(0)), String.format(java.util.Locale.ROOT, "%.4f", 26 * sx), c.apply(startBox(Identity.NEXUS)),
                c.apply(startBox(Identity.DOMAIN)), c.apply(confirmBox()));
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (arrival) return true;
        for (int i = 0; i < Identity.COLOURS.length; i++) if (in(swatch(i), mx, my)) { colour = i; click(); return true; }
        for (int i = 0; i < Identity.CRESTS.length; i++) if (in(crestBox(i), mx, my)) { crest = i; click(); return true; }
        if (in(startBox(Identity.NEXUS), mx, my)) { spawn = Identity.NEXUS; click(); return true; }
        if (in(startBox(Identity.DOMAIN), mx, my)) { spawn = Identity.DOMAIN; click(); return true; }
        if (in(confirmBox(), mx, my)) { confirm(); return true; }
        return super.mouseClicked(mx, my, button);
    }

    private void click() { minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.6f, 0.3f)); }

    private void confirm() {
        click();
        submitted = true;
        Nxile.LOG.info("[nxile-identity] confirm {} [{}] colour {} crest {} start {}", house.getValue(), tag.getValue(), colour, crest, spawn);
        IdentityNet.send(new IdentityNet.Submit(false, house.getValue(), tag.getValue(), colour, crest, spawn));
        minecraft.setScreen(null);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (arrival) {
            if (key == GLFW.GLFW_KEY_ESCAPE || key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_SPACE) endArrival();
            return true;
        }
        if (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER) { confirm(); return true; }
        return super.keyPressed(key, scan, mods);
    }

    private void showGui() { if (hidGui) { minecraft.options.hideGui = false; hidGui = false; } }

    @Override
    public void removed() {
        showGui();
        if (!submitted) {
            submitted = true;
            Nxile.LOG.info("[nxile-identity] card closed");
            IdentityNet.send(new IdentityNet.Submit(true, "", "", colour, crest, spawn));
        }
        super.removed();
    }

    @Override
    public void renderBackground(GuiGraphics g, int mx, int my, float pt) {
        if (!arrival) g.fill(0, 0, width, height, 0x60000000);   // the world stays visible behind the card
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        if (arrival) { renderArrival(g); return; }
        super.render(g, mx, my, pt);   // background + edit boxes
        if (!logged) { logged = true; logLayout(); }
        int rgb = 0xFF000000 | (Identity.COLOURS[colour].getColor() == null ? 0xFFFFFF : Identity.COLOURS[colour].getColor());
        PhoneDraw.deepslate(g, x0, y0, x0 + W, y0 + H);
        PhoneDraw.acrylic(g, x0 + 4, y0 + 20, x0 + W - 4, y0 + H - 4, 0xB0);
        PhoneDraw.text(g, font, "Your house", x0 + 8, y0 + 6, PhoneDraw.TEXT);
        String later = "change it later: /nxile look";
        PhoneDraw.small(g, font, later, x0 + W - 8 - PhoneDraw.smallWidth(font, later), y0 + 7, PhoneDraw.DIM);
        PhoneDraw.small(g, font, "House name", x0 + 8, y0 + 27, PhoneDraw.DIM);
        PhoneDraw.small(g, font, "Tag", x0 + 186, y0 + 27, PhoneDraw.DIM);
        house.render(g, mx, my, pt);
        tag.render(g, mx, my, pt);
        PhoneDraw.small(g, font, "Colour", x0 + 8, y0 + 61, PhoneDraw.DIM);
        for (int i = 0; i < Identity.COLOURS.length; i++) {
            int[] b = swatch(i);
            Integer c = Identity.COLOURS[i].getColor();
            if (i == colour) g.fill(b[0] - 2, b[1] - 2, b[2] + 2, b[3] + 2, 0xFFFFFFFF);
            g.fill(b[0], b[1], b[2], b[3], 0xFF000000 | (c == null ? 0xFFFFFF : c));
        }
        PhoneDraw.small(g, font, "Crest", x0 + 8, y0 + 93, PhoneDraw.DIM);
        for (int i = 0; i < Identity.CRESTS.length; i++) {
            int[] b = crestBox(i);
            boolean hover = in(b, mx, my);
            g.fill(b[0], b[1], b[2], b[3], i == crest ? 0xFF3A3A46 : hover ? 0xFF2C2C36 : 0xFF1C1C22);
            if (i == crest) { g.fill(b[0], b[1], b[2], b[1] + 1, rgb); g.fill(b[0], b[3] - 1, b[2], b[3], rgb); }
            String gl = Identity.CRESTS[i];
            g.drawString(font, gl, (b[0] + b[2] - font.width(gl)) / 2, (b[1] + b[3] - 8) / 2, i == crest ? rgb : PhoneDraw.DIM, false);
        }
        PhoneDraw.small(g, font, "Start in", x0 + 8, y0 + 131, PhoneDraw.DIM);
        toggle(g, startBox(Identity.NEXUS), "The Nexus", spawn == Identity.NEXUS, mx, my);
        toggle(g, startBox(Identity.DOMAIN), "My Domain", spawn == Identity.DOMAIN, mx, my);
        // preview: how the name reads in chat and on the plaque
        String t = tag.getValue().isEmpty() ? "TAG" : tag.getValue().toUpperCase(java.util.Locale.ROOT);
        String me = "[" + t + "] " + minecraft.getUser().getName();
        g.drawString(font, me, x0 + 8, y0 + 166, rgb, false);
        String hl = Identity.CRESTS[crest] + " House " + (house.getValue().isBlank() ? "…" : house.getValue().trim());
        g.drawString(font, hl, x0 + W - 8 - font.width(hl), y0 + 166, rgb, false);
        int[] cb = confirmBox();
        boolean hover = in(cb, mx, my);
        g.fill(cb[0], cb[1], cb[2], cb[3], hover ? 0xFF3A3A46 : 0xFF24242C);
        g.fill(cb[0], cb[1], cb[2], cb[1] + 1, 0x50FFFFFF);
        PhoneDraw.text(g, font, "Confirm", (cb[0] + cb[2] - font.width("Confirm")) / 2, (cb[1] + cb[3] - 8) / 2, PhoneDraw.BUTTON);
        if (!error.isEmpty()) PhoneDraw.small(g, font, PhoneDraw.fitSmall(font, error, W - 140), cb[2] + 8, cb[1] + 5, PhoneDraw.BAD);
    }

    private void toggle(GuiGraphics g, int[] b, String label, boolean on, int mx, int my) {
        g.fill(b[0], b[1], b[2], b[3], on ? 0xFF3A3A46 : in(b, mx, my) ? 0xFF2C2C36 : 0xFF1C1C22);
        if (on) g.fill(b[0], b[3] - 2, b[2], b[3], PhoneDraw.BUTTON);
        PhoneDraw.text(g, font, label, (b[0] + b[2] - font.width(label)) / 2, (b[1] + b[3] - 8) / 2, on ? PhoneDraw.TEXT : PhoneDraw.DIM);
    }

    /** Black, fading out over 2.5 s; the line fades in at 1 s and out by 5.5 s. */
    private void renderArrival(GuiGraphics g) {
        float t = (System.currentTimeMillis() - opened) / 1000f;
        int black = (int) (255 * Math.max(0f, 1f - t / 2.5f));
        if (black > 0) g.fill(0, 0, width, height, black << 24);
        float a = t < 1f ? 0f : t < 2f ? t - 1f : t < 4.5f ? 1f : Math.max(0f, 1f - (t - 4.5f));
        if (a > 0.02f) {
            int alpha = Math.max(8, (int) (255 * a));
            g.pose().pushPose();
            g.pose().translate(width / 2f, height * 0.42f, 0);
            g.pose().scale(1.5f, 1.5f, 1f);
            g.drawString(font, LINE, -font.width(LINE) / 2, -4, (alpha << 24) | 0xD6DAE3, true);
            g.pose().popPose();
        }
    }
}
