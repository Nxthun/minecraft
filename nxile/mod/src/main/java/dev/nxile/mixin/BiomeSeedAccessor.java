package dev.nxile.mixin;

import net.minecraft.world.level.biome.BiomeManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The hashed world seed the server sends every client: names the folder the eyes-on map keeps its sight in. */
@Mixin(BiomeManager.class)
public interface BiomeSeedAccessor {
    @Accessor("biomeZoomSeed")
    long nxile$seed();
}
