package dev.nxile.client.trade;

import dev.nxile.client.phone.PhoneDraw;
import dev.nxile.trade.TradeMenu;
import dev.nxile.trade.Trades;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Inventory;

import java.util.ArrayList;
import java.util.List;

/**
 * The /trade window (realms loop step 3), in the phone's Deepslate pixel style: your offer on the left, theirs on the
 * right, Accept and Cancel between them, and a strip for Shards, IOU and lending. Everything here only asks the server
 * (menu buttons); the server decides.
 */
public final class TradeScreen extends AbstractContainerScreen<TradeMenu> {
    static final String[] STEP = {"1", "10", "100", "1k", "10k"};
    static final int ROW_Y = 75, ROW_H = 10;
    private int step = 2;
    private final List<int[]> buttons = new ArrayList<>();   // x0, y0, x1, y1 (relative), action

    public TradeScreen(TradeMenu menu, Inventory inv, Component title) {
        super(menu, inv, title);
        imageWidth = TradeMenu.W;
        imageHeight = TradeMenu.H;
    }

    // actions >= 0 are server button ids; these are local
    static final int A_STEP = -1;

    private void press(int action) {
        minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.6f, 0.3f));
        if (action == A_STEP) { step = (step + 1) % STEP.length; return; }
        minecraft.gameMode.handleInventoryButtonClick(menu.containerId, action);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        for (int[] b : buttons) {
            if (mx >= leftPos + b[0] && mx < leftPos + b[2] && my >= topPos + b[1] && my < topPos + b[3]) {
                int a = b[4];
                if (button == 1 && a == A_STEP) { step = (step + STEP.length - 1) % STEP.length; return true; }
                press(a);
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean keyPressed(int key, int scan, int mods) {
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_ENTER || key == org.lwjgl.glfw.GLFW.GLFW_KEY_KP_ENTER) { press(Trades.B_ACCEPT); return true; }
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
        PhoneDraw.acrylic(g, x + 4, y + 14, x + imageWidth - 4, y + 107, 0xC8);
        PhoneDraw.acrylic(g, x + 4, y + 108, x + imageWidth - 4, y + imageHeight - 4, 0xA0);
        // slot wells
        for (var s : menu.slots) well(g, x + s.x, y + s.y);
        // accepted glow around each offer
        glow(g, x + TradeMenu.MINE_X, y + TradeMenu.OFFER_Y, TradeView.myAccept);
        glow(g, x + TradeMenu.THEIRS_X, y + TradeMenu.OFFER_Y, TradeView.theirAccept);
    }

    private static void well(GuiGraphics g, int x, int y) {
        g.fill(x - 1, y - 1, x + 17, y + 17, 0xFF0E0E12);
        g.fill(x - 1, y + 16, x + 17, y + 17, 0x40FFFFFF);
        g.fill(x + 16, y - 1, x + 17, y + 17, 0x40FFFFFF);
    }

    private static void glow(GuiGraphics g, int x, int y, boolean on) {
        int c = on ? 0xFF7EE08A : 0x30FFFFFF;
        g.fill(x - 3, y - 3, x + 3 * 18 + 1, y - 2, c);
        g.fill(x - 3, y + 3 * 18 + 1, x + 3 * 18 + 1, y + 3 * 18 + 2, c);
        g.fill(x - 3, y - 2, x - 2, y + 3 * 18 + 1, c);
        g.fill(x + 3 * 18, y - 2, x + 3 * 18 + 1, y + 3 * 18 + 1, c);
    }

    @Override
    protected void renderLabels(GuiGraphics g, int mx, int my) {
        buttons.clear();
        var f = font;
        PhoneDraw.text(g, f, "You", 8, 4, PhoneDraw.TEXT);
        String them = TradeView.partner.isEmpty() ? menu.partner : TradeView.partner;
        PhoneDraw.text(g, f, them, imageWidth - 8 - f.width(them), 4, PhoneDraw.TEXT);
        String wallet = PhoneDraw.shards(TradeView.balance);
        PhoneDraw.small(g, f, "wallet", imageWidth / 2 - (PhoneDraw.smallWidth(f, "wallet") + 3 + f.width(wallet)) / 2, 5, PhoneDraw.DIM);
        PhoneDraw.text(g, f, wallet, imageWidth / 2 - (PhoneDraw.smallWidth(f, "wallet") + 3 + f.width(wallet)) / 2 + PhoneDraw.smallWidth(f, "wallet") + 3, 4, PhoneDraw.SHARD);

        // accept / cancel between the offers
        int cx = imageWidth / 2;
        boolean both = TradeView.myAccept && TradeView.theirAccept;
        button(g, cx - 34, 20, cx + 34, 38, TradeView.myAccept ? "Accepted" : "Accept", TradeView.myAccept ? PhoneDraw.GOOD : PhoneDraw.BUTTON, Trades.B_ACCEPT, mx, my);
        button(g, cx - 34, 42, cx + 34, 54, "Cancel", PhoneDraw.DIM, Trades.B_CANCEL, mx, my);
        String st = !TradeView.note.isEmpty() ? TradeView.note : both ? "Swapping..." : TradeView.theirAccept ? them + " accepted"
                : TradeView.myAccept ? "Waiting for " + them : "Both accept to swap";
        int stc = !TradeView.note.isEmpty() ? PhoneDraw.BAD : TradeView.theirAccept ? PhoneDraw.GOOD : PhoneDraw.DIM;
        List<net.minecraft.util.FormattedCharSequence> sl = font.split(net.minecraft.network.chat.FormattedText.of(st), 128);
        for (int i = 0; i < Math.min(2, sl.size()); i++) {
            g.pose().pushPose(); g.pose().translate(cx - Math.round(font.width(sl.get(i)) * 0.75f) / 2f, 58 + i * 7, 0); g.pose().scale(0.75f, 0.75f, 1);
            g.drawString(font, sl.get(i), 0, 0, stc, false);
            g.pose().popPose();
        }

        // Shards, IOU, lend: your controls on the left, what they offer on the right
        int y = ROW_Y;
        g.fill(8, y - 3, imageWidth - 8, y - 2, 0x30FFFFFF);
        row(g, "Shards", y, TradeView.myShards, TradeView.theirShards, Trades.B_SHARDS_ADD, Trades.B_SHARDS_SUB, Trades.B_SHARDS_CLEAR, PhoneDraw.SHARD, mx, my);
        row(g, "IOU", y + ROW_H, TradeView.myIou, TradeView.theirIou, Trades.B_IOU_ADD, Trades.B_IOU_SUB, Trades.B_IOU_CLEAR, 0xFFFFC46B, mx, my);
        int ly = y + 2 * ROW_H;
        PhoneDraw.small(g, f, "Lend", 8, ly + 2, PhoneDraw.DIM);
        button(g, 40, ly, 92, ly + 10, TradeView.myLend == 0 ? "give" : "lend " + TradeView.myLend + " h", TradeView.myLend == 0 ? PhoneDraw.TEXT : 0xFFB18CFF, Trades.B_LEND, mx, my);
        String tl = TradeView.theirLend == 0 ? "gives" : "lends " + TradeView.theirLend + " h";
        PhoneDraw.small(g, f, tl, imageWidth - 8 - PhoneDraw.smallWidth(f, tl), ly + 2, TradeView.theirLend == 0 ? PhoneDraw.DIM : 0xFFB18CFF);
    }

    private void row(GuiGraphics g, String label, int y, long mine, long theirs, int add, int sub, int clear, int col, int mx, int my) {
        var f = font;
        PhoneDraw.small(g, f, label, 8, y + 2, PhoneDraw.DIM);
        button(g, 40, y, 50, y + 10, "-", PhoneDraw.TEXT, sub + step, mx, my);
        button(g, 51, y, 73, y + 10, STEP[step], PhoneDraw.DIM, A_STEP, mx, my);
        button(g, 74, y, 84, y + 10, "+", PhoneDraw.TEXT, add + step, mx, my);
        button(g, 85, y, 95, y + 10, "x", PhoneDraw.DIM, clear, mx, my);
        PhoneDraw.text(g, f, PhoneDraw.shards(mine), 100, y + 1, mine > 0 ? col : PhoneDraw.DIM);
        String t = PhoneDraw.shards(theirs);
        PhoneDraw.text(g, f, t, imageWidth - 8 - f.width(t), y + 1, theirs > 0 ? col : PhoneDraw.DIM);
    }

    /** A small pixel button (relative coordinates); remembered for clicks. */
    private void button(GuiGraphics g, int x0, int y0, int x1, int y1, String label, int col, int action, int mx, int my) {
        boolean hover = mx - leftPos >= x0 && mx - leftPos < x1 && my - topPos >= y0 && my - topPos < y1;
        g.fill(x0, y0, x1, y1, hover ? 0xFF3A3A46 : 0xFF24242C);
        g.fill(x0, y0, x1, y0 + 1, 0x50FFFFFF);
        g.fill(x0, y1 - 1, x1, y1, 0x80000000);
        boolean big = y1 - y0 >= 14;
        if (big) PhoneDraw.text(g, font, label, (x0 + x1 - font.width(label)) / 2, (y0 + y1 - 8) / 2, col);
        else PhoneDraw.small(g, font, label, (x0 + x1 - PhoneDraw.smallWidth(font, label)) / 2, y0 + 2, col);
        buttons.add(new int[]{x0, y0, x1, y1, action});
    }
}
