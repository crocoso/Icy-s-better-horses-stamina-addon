package com.paradisfabric.endurance.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.input.Input;
import net.minecraft.client.input.KeyboardInput;
import net.minecraft.entity.passive.AbstractHorseEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Client only. Removes walking backwards on horses: after vanilla and Icy have built this tick's input,
 * any backward movement is cleared. Runs after Icy's own hook (higher priority applies later at TAIL),
 * so Icy still sees "back held" and uses it as a brake.
 */
@Mixin(value = KeyboardInput.class, priority = 1100)
public abstract class RiddenKeyboardInputMixin extends Input {

    @Inject(method = "tick", at = @At("TAIL"))
    private void icysEndurance$noReversing(boolean slowDown, float slowDownFactor, CallbackInfo ci) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.player == null) return;
        if (!(client.player.getControllingVehicle() instanceof AbstractHorseEntity)) return;
        this.pressingBack = false;
        if (this.movementForward < 0f) this.movementForward = 0f;
    }
}
