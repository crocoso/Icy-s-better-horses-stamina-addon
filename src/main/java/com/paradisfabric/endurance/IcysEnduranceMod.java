package com.paradisfabric.endurance;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.codec.PacketCodecs;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.util.Identifier;

public class IcysEnduranceMod implements ModInitializer {
    public static final String MOD_ID = "icys-endurance";

    public record SyncHorseStatsPayload(
            int entityId,
            float wind,
            float maxWind,
            float endurance,
            float maxEndurance,
            float nerves,
            float weightWU,
            boolean adrenaline
    ) implements CustomPayload {
        public static final Id<SyncHorseStatsPayload> ID = new Id<>(Identifier.of(MOD_ID, "sync_stats"));
        public static final PacketCodec<RegistryByteBuf, SyncHorseStatsPayload> CODEC = PacketCodec.tuple(
                PacketCodecs.VAR_INT, SyncHorseStatsPayload::entityId,
                PacketCodecs.FLOAT, SyncHorseStatsPayload::wind,
                PacketCodecs.FLOAT, SyncHorseStatsPayload::maxWind,
                PacketCodecs.FLOAT, SyncHorseStatsPayload::endurance,
                PacketCodecs.FLOAT, SyncHorseStatsPayload::maxEndurance,
                PacketCodecs.FLOAT, SyncHorseStatsPayload::nerves,
                PacketCodecs.FLOAT, SyncHorseStatsPayload::weightWU,
                PacketCodecs.BOOL, SyncHorseStatsPayload::adrenaline,
                SyncHorseStatsPayload::new
        );

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.playS2C().register(SyncHorseStatsPayload.ID, SyncHorseStatsPayload.CODEC);
    }
}
