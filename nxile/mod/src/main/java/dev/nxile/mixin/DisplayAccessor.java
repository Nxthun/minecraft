package dev.nxile.mixin;

import com.mojang.math.Transformation;
import net.minecraft.world.entity.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Display entity setters (private in vanilla), so the Haven gates can animate their parts without an NBT round trip. */
@Mixin(Display.class)
public interface DisplayAccessor {
    @Invoker("setTransformation")
    void nxile$setTransformation(Transformation t);

    @Invoker("setTransformationInterpolationDuration")
    void nxile$setTransformationInterpolationDuration(int ticks);

    @Invoker("setTransformationInterpolationDelay")
    void nxile$setTransformationInterpolationDelay(int ticks);

    @Invoker("setPosRotInterpolationDuration")
    void nxile$setPosRotInterpolationDuration(int ticks);
}
