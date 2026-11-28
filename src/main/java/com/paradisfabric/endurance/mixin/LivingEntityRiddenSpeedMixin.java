package com.paradisfabric.endurance.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.paradisfabric.endurance.IcysEnduranceMod;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.passive.AbstractHorseEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Icy's Better Horses replaces the ridden speed for walk, trot and canter (gears 1-3) with fixed numbers,
 * so speed modifiers only showed at a gallop. Icy's hook ends getSaddledSpeed early, so we can't add to it there.
 * Instead we adjust the value right where vanilla uses it to move the ridden horse, after Icy is done,
 * and multiply it by our own speed factor (base, road, well-fed, load, adrenaline, exhaustion).
 * Gallop (gear 4) and gear 0 already use the full speed attribute, which includes ours, so they are left alone.
 * This runs on whichever side moves the horse, which for a ridden horse is the rider's client.
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityRiddenSpeedMixin {

    @ModifyExpressionValue(method = "travelControlled", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/entity/LivingEntity;getSaddledSpeed(Lnet/minecraft/entity/player/PlayerEntity;)F"))
    private float icysEndurance$scaleIcysSlowGaits(float speed) {
        if (!((Object) this instanceof AbstractHorseEntity horse)) return speed;
        int gear = IcysEnduranceMod.readIcysGait(horse);
        if (gear < 1 || gear > 3) return speed;
        EntityAttributeInstance attr = horse.getAttributeInstance(EntityAttributes.GENERIC_MOVEMENT_SPEED);
        if (attr == null) return speed;
        float full = (float) attr.getValue();
        // Icy returned the full attribute (the horse is slower than the gear's fixed number): ours is already in it.
        if (speed >= full - 1.0e-4f) return speed;
        return (float) Math.min(full, speed * IcysEnduranceMod.ourSpeedFactor(attr));
    }
}
