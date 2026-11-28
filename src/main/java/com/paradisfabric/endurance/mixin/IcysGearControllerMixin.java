package com.paradisfabric.endurance.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Client only. Icy's gear controller drops to gear 0 (full speed, steered by hand) while forward is held.
 * We turn that into gear 4 (gallop) instead, so the server always sees a gallop as gear 4. When forward is
 * released, Icy goes back to the gear the rider had selected on its own (it keeps that gear separately).
 * Holding back still gives Icy's gear 0, which now only brakes (reversing is removed in RiddenKeyboardInputMixin).
 */
@Pseudo
@Mixin(targets = "icy.betterhorses.net.client.HorseGearController", remap = false)
public abstract class IcysGearControllerMixin {

    // Icy: int effectiveGear = forwardDown || backDown ? 0 : selectedGear;  (the first int stored in tick)
    @ModifyVariable(method = "tick", at = @At("STORE"), ordinal = 0, require = 0)
    private int icysEndurance$forwardMeansGallop(int effectiveGear,
                                                 @Local(argsOnly = true, ordinal = 1) boolean forwardDown,
                                                 @Local(argsOnly = true, ordinal = 2) boolean backDown) {
        return forwardDown && !backDown ? 4 : effectiveGear;
    }
}
