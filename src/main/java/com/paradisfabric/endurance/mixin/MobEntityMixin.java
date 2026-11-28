package com.paradisfabric.endurance.mixin;

import net.minecraft.entity.mob.MobEntity;
import net.minecraft.entity.passive.AbstractHorseEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Silences random, unprompted ambient horse sounds (idle neighs/snorts), so every horse
 * sound the player hears comes from Icy's Endurance and means something.
 */
@Mixin(MobEntity.class)
public abstract class MobEntityMixin {
    @Inject(method = "playAmbientSound", at = @At("HEAD"), cancellable = true)
    private void icysEndurance$silenceRandomHorseSounds(CallbackInfo ci) {
        if ((Object) this instanceof AbstractHorseEntity) {
            ci.cancel();
        }
    }
}
