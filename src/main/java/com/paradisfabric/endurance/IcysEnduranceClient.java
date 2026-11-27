package com.paradisfabric.endurance;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

public class IcysEnduranceClient implements ClientModInitializer {
    public static IcysEnduranceMod.SyncHorseStatsPayload latestStats = null;

    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(IcysEnduranceMod.SyncHorseStatsPayload.ID, (payload, context) -> {
            context.client().execute(() -> latestStats = payload);
        });
    }
}
