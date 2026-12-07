package dev.nxile.mixin;

import dev.ithundxr.createnumismatics.content.backend.Coin;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Nx Coins (owner, 2026-12-07): Numismatics writes amounts as "count + name" and lowercased the name, which gave
 * "nx coins" and "1 64 nx coins". The names are built here, not read from a lang file, because a dedicated server
 * has no pack lang (commands answered "0 Spurs"). Item names on the client come from the pack lang and say the same.
 * Singular "Nx Coin" / "64 Nx Coins"; after a count always the plural ("1 Nx Coin", "5 Nx Coins", "1 × 64 Nx Coins").
 */
@Mixin(value = Coin.class, remap = false)
public abstract class NumismaticsCoinNameMixin {
    private static String nxile$singular(Coin c) { return c.value == 1 ? "Nx Coin" : c.value + " Nx Coins"; }
    private static String nxile$plural(Coin c) { return c.value == 1 ? "Nx Coins" : "× " + c.value + " Nx Coins"; }

    @Inject(method = "getTranslatedName", at = @At("HEAD"), cancellable = true)
    private void nxile$name(CallbackInfoReturnable<String> cir) {
        cir.setReturnValue(nxile$singular((Coin) (Object) this));
    }

    @Inject(method = "getTranslatedNamePlural", at = @At("HEAD"), cancellable = true)
    private void nxile$pluralName(CallbackInfoReturnable<String> cir) {
        cir.setReturnValue(nxile$plural((Coin) (Object) this));
    }

    @Inject(method = "getName(I)Ljava/lang/String;", at = @At("HEAD"), cancellable = true)
    private void nxile$countName(int count, CallbackInfoReturnable<String> cir) {
        Coin c = (Coin) (Object) this;
        cir.setReturnValue(count == 1 && c.value == 1 ? "Nx Coin" : nxile$plural(c));
    }
}
