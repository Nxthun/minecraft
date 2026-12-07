package dev.nxile.mixin;

import dev.ithundxr.createnumismatics.content.backend.sub_authorization.Limit;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * Sub-account spending limits: Numismatics splits the amounts into cogs and spurs ("Spent 3 cogs, 5¤ of ..."); with
 * Nx Coins as one number the line shows the two totals instead (lang key gui.numismatics.limit.monetary uses %1$s, %4$s).
 */
@Mixin(value = Limit.class, remap = false)
public abstract class NumismaticsLimitMixin {
    @ModifyArg(method = "describe(Z)Lnet/minecraft/network/chat/MutableComponent;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/network/chat/Component;translatable(Ljava/lang/String;[Ljava/lang/Object;)Lnet/minecraft/network/chat/MutableComponent;"),
            index = 1, require = 0)
    private Object[] nxile$totals(Object[] args) {
        if (args.length != 6) return args;   // only the monetary line has six arguments
        Limit l = (Limit) (Object) this;
        Integer lim = l.getLimit();
        String spent = String.format(java.util.Locale.ROOT, "%,d", l.getSpent());
        String limit = String.format(java.util.Locale.ROOT, "%,d", lim == null ? 0 : lim);
        return new Object[]{spent, "", "", limit, "", ""};
    }
}
