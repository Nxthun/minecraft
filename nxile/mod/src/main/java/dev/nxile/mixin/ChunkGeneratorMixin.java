package dev.nxile.mixin;

import dev.nxile.haven.FarmRealm;
import net.minecraft.core.RegistryAccess;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** No structures (villages, ruins, modded dungeons) in the farm realm: it uses vanilla biomes, so they would appear. */
@Mixin(value = ChunkGenerator.class, remap = false)
public abstract class ChunkGeneratorMixin {
    @Inject(method = "createStructures", at = @At("HEAD"), cancellable = true)
    private void nxile$noFarmStructures(RegistryAccess access, ChunkGeneratorStructureState state, StructureManager structures,
                                        ChunkAccess chunk, StructureTemplateManager templates, CallbackInfo ci) {
        if ((Object) this == FarmRealm.generator) ci.cancel();
    }
}
