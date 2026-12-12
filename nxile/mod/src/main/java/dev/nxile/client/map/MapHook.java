package dev.nxile.client.map;

import dev.nxile.Nxile;
import net.minecraft.world.level.chunk.LevelChunk;

/** The one place that touches Xaero's World Map classes outside the mixin. */
final class MapHook {
    private static boolean off;

    private MapHook() {}

    /** Xaero writes a chunk into its map once and marks it clean; clearing the mark makes it write the chunk again. */
    static void rewrite(LevelChunk c) {
        if (off) return;
        try {
            xaero.map.core.XaeroWorldMapCore.chunkCleanField.set(c, false);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            off = true;
            Nxile.LOG.warn("[nxile-map] can't refresh the map when the player looks around: {}", ex.toString());
        }
    }
}
