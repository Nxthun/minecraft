package dev.nxile.client.duel;

import dev.nxile.client.phone.PhoneDraw;
import dev.nxile.duel.AnteMenu;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Inventory;

import java.util.ArrayList;
import java.util.List;

/** The Ante window before a minigame boss fight: stake slots, what a win pays, Challenge and Leave. Placeholder look. */
public final class AnteScreen extends AbstractContainerScreen<AnteMenu> {
    private final List<int[]> buttons = new ArrayList<>();

    public AnteScreen(AnteMenu menu, Inventory inv, Component title) {
        super(menu, inv, title);
        imageWidth = AnteMenu.W;
        imageHeight = AnteMenu.H;
    }

    @Override
    protected void init() {
        super.init();
        dev.nxile.Nxile.LOG.info("[nxile-rhythm] ante open ({})", menu.boss);
    }

    private long loggedValue = -1;

    @Override
    protected void containerTick() {
        super.containerTick();
        if (menu.shownValue() != loggedValue) {   // for the tests: what the window shows
            loggedValue = menu.shownValue();
            dev.nxile.Nxile.LOG.info("[nxile-rhythm] ante shows value {} reward {}", menu.shownValue(), menu.shownReward());
        }
    }

    private void press(int action) {
        minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.6f, 0.3f));
        minecraft.gameMode.handleInventoryButtonClick(menu.containerId, action);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        for (int[] b : buttons)
            if (mx >= leftPos + b[0] && mx < leftPos + b[2] && my >= topPos + b[1] && my < topPos + b[3]) { press(b[4]); return true; }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER || key == org.lwjgl.glfw.GLFW.GLFW_KEY_KP_ENTER) { press(AnteMenu.CHALLENGE); return true; }
        return super.keyPressed(key, scan, mods);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float pt) {
        super.render(g, mx, my, pt);
        renderTooltip(g, mx, my);
    }

    @Override
    protected void renderBg(GuiGraphics g, float pt, int mx, int my) {
        int x = leftPos, y = topPos;
        PhoneDraw.deepslate(g, x, y, x + imageWidth, y + imageHeight);
        PhoneDraw.acrylic(g, x + 4, y + 14, x + imageWidth - 4, y + 92, 0xC8);
        PhoneDraw.acrylic(g, x + 4, y + 93, x + imageWidth - 4, y + imageHeight - 4, 0xA0);
        for (var s : menu.slots) {
            int sx = x + s.x, sy = y + s.y;
            g.fill(sx - 1, sy - 1, sx + 17, sy + 17, 0xFF0E0E12);
            g.fill(sx - 1, sy + 16, sx + 17, sy + 17, 0x40FFFFFF);
            g.fill(sx + 16, sy - 1, sx + 17, sy + 17, 0x40FFFFFF);
        }
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mx, int my) {
        buttons.clear();
        var f = font;
        PhoneDraw.text(g, f, menu.boss + "  ·  " + (switch (menu.game) { case "chess" -> "chess duel"; case "rot" -> "the rot"; case "twenty" -> "twenty"; case "debt" -> "debt"; default -> "rhythm duel"; }), 8, 4, PhoneDraw.TEXT);
        String lv = "level " + menu.level.get();
        PhoneDraw.small(g, f, lv, imageWidth - 8 - PhoneDraw.smallWidth(f, lv), 5, PhoneDraw.DIM);
        PhoneDraw.small(g, f, menu.game.equals("twenty") ? "Stakes become cards. Win: stake back, plus" : menu.game.equals("debt") ? "Stakes become charms. Win: stake back, plus" : "Stake items (optional). Win: stake back, plus", 8, 18, PhoneDraw.DIM);
        String win = "+" + PhoneDraw.shards(menu.shownReward());
        PhoneDraw.small(g, f, "up to", 8, 26, PhoneDraw.DIM);
        PhoneDraw.text(g, f, win, 8 + PhoneDraw.smallWidth(f, "up to") + 3, 25, PhoneDraw.SHARD);
        String worth = "stake worth " + PhoneDraw.shards(menu.shownValue());
        PhoneDraw.small(g, f, worth, imageWidth - 8 - PhoneDraw.smallWidth(f, worth), 26, PhoneDraw.DIM);
        PhoneDraw.small(g, f, "Lose: " + menu.boss + " keeps it. Forfeit: half back.", 8, 62, PhoneDraw.DIM);
        button(g, 8, 72, 104, 88, "Challenge", PhoneDraw.BUTTON, AnteMenu.CHALLENGE, mx, my);
        button(g, 110, 72, imageWidth - 8, 88, "Leave", PhoneDraw.DIM, AnteMenu.LEAVE, mx, my);
    }

    private void button(GuiGraphics g, int x0, int y0, int x1, int y1, String label, int col, int action, int mx, int my) {
        boolean hover = mx - leftPos >= x0 && mx - leftPos < x1 && my - topPos >= y0 && my - topPos < y1;
        g.fill(x0, y0, x1, y1, hover ? 0xFF3A3A46 : 0xFF24242C);
        g.fill(x0, y0, x1, y0 + 1, 0x50FFFFFF);
        g.fill(x0, y1 - 1, x1, y1, 0x80000000);
        PhoneDraw.text(g, font, label, (x0 + x1 - font.width(label)) / 2, (y0 + y1 - 8) / 2, col);
        buttons.add(new int[]{x0, y0, x1, y1, action});
    }
}
