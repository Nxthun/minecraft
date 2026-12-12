package dev.nxile.client.phone;

import dev.nxile.client.identity.ClientHouses;
import net.minecraft.client.gui.GuiGraphics;

import java.util.UUID;

/** The phone's view of the synced houses (J2): a hunter's crest and house colour, or nothing. */
final class ClientHousesBridge {
    private ClientHousesBridge() {}

    static int[] crest(UUID id) {
        int[] c = id == null ? null : ClientHouses.crestOf(id);
        return c != null && c.length == dev.nxile.haven.Identity.CREST * dev.nxile.haven.Identity.CREST ? c : null;
    }

    static int rgb(UUID id) { return id == null ? -1 : ClientHouses.rgbOf(id); }

    static void draw(GuiGraphics g, int[] crest, int x, int y, int size) { ClientHouses.drawCrest(g, crest, x, y, size); }
}
