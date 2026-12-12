package dev.nxile.mixin;

import dev.nxile.client.map.Sight;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import xaero.map.region.MapBlock;

/**
 * Eyes-on map (design/minimap-eyes-on-v1.md): Xaero's World Map writes one column at a time here, and the minimap draws
 * from the same data. A column the player never looked at is written as empty; a far glimpse keeps its height but is
 * drawn as plain brown sketch.
 */
@Pseudo
@Mixin(targets = "xaero.map.MapWriter", remap = false)
public abstract class MapWriterMixin {
    private static final String LOAD = "loadPixel(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/Registry;Lxaero/map/region/MapBlock;Lxaero/map/region/MapBlock;Lnet/minecraft/world/level/chunk/LevelChunk;IIIIZZIZZLnet/minecraft/core/Registry;ZILnet/minecraft/core/BlockPos$MutableBlockPos;)V";

    @Inject(require = 0, method = LOAD, at = @At("HEAD"), cancellable = true)
    private void nxile$unseen(Level level, Registry<?> blocks, MapBlock pixel, MapBlock current, LevelChunk chunk, int inX, int inZ, int highY, int lowY,
                              boolean cave, boolean fullCave, int light, boolean once, boolean flowers, Registry<?> biomes, boolean b, int bottomY,
                              BlockPos.MutableBlockPos pos, CallbackInfo ci) {
        int wx = chunk.getPos().getBlockX(inX), wz = chunk.getPos().getBlockZ(inZ), st = Sight.state(wx, wz, cave);
        if (st != Sight.UNSEEN && !(st == Sight.SKETCH && (wx + wz & 1) == 1)) return;   // a glimpse is drawn dotted: every other block
        int h = Math.max(bottomY, level.getSeaLevel());   // the height a glimpse has too, so its edges cast no shade
        pixel.prepareForWriting(bottomY);
        pixel.write(Blocks.AIR.defaultBlockState(), h, h, current == null ? null : current.getBiome(), (byte) 0, false, cave);
        ci.cancel();
    }

    @Inject(require = 0, method = LOAD, at = @At("TAIL"))
    private void nxile$glimpse(Level level, Registry<?> blocks, MapBlock pixel, MapBlock current, LevelChunk chunk, int inX, int inZ, int highY, int lowY,
                               boolean cave, boolean fullCave, int light, boolean once, boolean flowers, Registry<?> biomes, boolean b, int bottomY,
                               BlockPos.MutableBlockPos pos, CallbackInfo ci) {
        if (pixel.getState() == null || pixel.getState().isAir()) return;
        int s = Sight.state(chunk.getPos().getBlockX(inX), chunk.getPos().getBlockZ(inZ), cave);
        if (s != Sight.SKETCH && s != Sight.SMUDGE) return;
        int h;
        var biome = pixel.getBiome();
        pixel.prepareForWriting(bottomY);   // drops water and glass overlays
        if (s == Sight.SMUDGE) pixel.write(Blocks.SOUL_SOIL.defaultBlockState(), h = Math.max(bottomY, level.getSeaLevel()), h, biome, (byte) 0, false, cave);   // flat: no hint of its shape
        else pixel.write(Blocks.PACKED_MUD.defaultBlockState(), h = Math.max(bottomY, level.getSeaLevel()), h, biome, (byte) 0, false, cave);
    }
}
