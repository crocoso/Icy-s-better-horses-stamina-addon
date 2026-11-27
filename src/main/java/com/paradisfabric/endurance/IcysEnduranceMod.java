package com.paradisfabric.endurance;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.AbstractHorseEntity;
import net.minecraft.network.RegistryByteBuf;
import net.minecraft.network.codec.PacketCodec;
import net.minecraft.network.packet.CustomPayload;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Box;

import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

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
        public static final PacketCodec<RegistryByteBuf, SyncHorseStatsPayload> CODEC = new PacketCodec<>() {
            @Override
            public SyncHorseStatsPayload decode(RegistryByteBuf buf) {
                return new SyncHorseStatsPayload(
                        buf.readVarInt(),
                        buf.readFloat(),
                        buf.readFloat(),
                        buf.readFloat(),
                        buf.readFloat(),
                        buf.readFloat(),
                        buf.readFloat(),
                        buf.readBoolean()
                );
            }

            @Override
            public void encode(RegistryByteBuf buf, SyncHorseStatsPayload payload) {
                buf.writeVarInt(payload.entityId());
                buf.writeFloat(payload.wind());
                buf.writeFloat(payload.maxWind());
                buf.writeFloat(payload.endurance());
                buf.writeFloat(payload.maxEndurance());
                buf.writeFloat(payload.nerves());
                buf.writeFloat(payload.weightWU());
                buf.writeBoolean(payload.adrenaline());
            }
        };

        @Override
        public Id<? extends CustomPayload> getId() {
            return ID;
        }
    }

    private static AbstractHorseEntity findTargetHorse(ServerCommandSource source) {
        Entity srcEntity = source.getEntity();
        if (srcEntity instanceof ServerPlayerEntity player) {
            if (player.getVehicle() instanceof AbstractHorseEntity ridingHorse) {
                return ridingHorse;
            }
            Box box = player.getBoundingBox().expand(8.0);
            List<AbstractHorseEntity> horses = player.getWorld().getEntitiesByClass(
                    AbstractHorseEntity.class, box, Entity::isAlive);
            horses.sort(Comparator.comparingDouble(player::squaredDistanceTo));
            return horses.isEmpty() ? null : horses.get(0);
        }
        return null;
    }

    private static String gaitName(int gait) {
        return switch (gait) {
            case 0 -> "Idle";
            case 1 -> "Walk";
            case 2 -> "Trot";
            case 3 -> "Canter";
            case 4 -> "Gallop";
            default -> "Unknown (" + gait + ")";
        };
    }

    @Override
    public void onInitialize() {
        EnduranceConfig.load();
        PayloadTypeRegistry.playS2C().register(SyncHorseStatsPayload.ID, SyncHorseStatsPayload.CODEC);

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            LiteralArgumentBuilder<ServerCommandSource> root = CommandManager.literal("adnhorse")
                    .requires(source -> source.hasPermissionLevel(2))
                    .then(CommandManager.literal("get")
                            .then(CommandManager.literal("global")
                                    .then(CommandManager.literal("speedBonus").executes(ctx -> sendGlobal(ctx.getSource(), "speedBonus")))
                                    .then(CommandManager.literal("baseWind").executes(ctx -> sendGlobal(ctx.getSource(), "baseWind")))
                                    .then(CommandManager.literal("windGallopDrain").executes(ctx -> sendGlobal(ctx.getSource(), "windGallopDrain")))
                                    .then(CommandManager.literal("baseEndurance").executes(ctx -> sendGlobal(ctx.getSource(), "baseEndurance")))
                                    .then(CommandManager.literal("enduranceGallopDrain").executes(ctx -> sendGlobal(ctx.getSource(), "enduranceGallopDrain")))
                                    .then(CommandManager.literal("freeWeightWU").executes(ctx -> sendGlobal(ctx.getSource(), "freeWeightWU")))
                                    .then(CommandManager.literal("adrenalineThreshold").executes(ctx -> sendGlobal(ctx.getSource(), "adrenalineThreshold")))
                                    .then(CommandManager.literal("adrenalineSpeedBonus").executes(ctx -> sendGlobal(ctx.getSource(), "adrenalineSpeedBonus")))
                                    .then(CommandManager.literal("exhaustedSpeedPenalty").executes(ctx -> sendGlobal(ctx.getSource(), "exhaustedSpeedPenalty")))
                            )
                            .then(CommandManager.literal("now")
                                    .then(CommandManager.literal("wind").executes(ctx -> sendNow(ctx.getSource(), "wind")))
                                    .then(CommandManager.literal("endurance").executes(ctx -> sendNow(ctx.getSource(), "endurance")))
                                    .then(CommandManager.literal("nerves").executes(ctx -> sendNow(ctx.getSource(), "nerves")))
                                    .then(CommandManager.literal("weight").executes(ctx -> sendNow(ctx.getSource(), "weight")))
                                    .then(CommandManager.literal("load").executes(ctx -> sendNow(ctx.getSource(), "load")))
                                    .then(CommandManager.literal("gait").executes(ctx -> sendNow(ctx.getSource(), "gait")))
                                    .then(CommandManager.literal("adrenaline").executes(ctx -> sendNow(ctx.getSource(), "adrenaline")))
                                    .then(CommandManager.literal("all").executes(ctx -> sendNow(ctx.getSource(), "all")))
                            )
                    )
                    .then(CommandManager.literal("set")
                            .then(doubleSetting("speedBonus", -0.9, 5.0, val -> EnduranceConfig.INSTANCE.speedBonus = val))
                            .then(floatSetting("baseWind", 20f, 10000f, val -> EnduranceConfig.INSTANCE.baseWind = val))
                            .then(floatSetting("windGallopDrain", 0.0f, 10.0f, val -> EnduranceConfig.INSTANCE.windGallopDrain = val))
                            .then(floatSetting("baseEndurance", 100f, 50000f, val -> EnduranceConfig.INSTANCE.baseEndurance = val))
                            .then(floatSetting("enduranceGallopDrain", 0.0f, 10.0f, val -> EnduranceConfig.INSTANCE.enduranceGallopDrain = val))
                            .then(floatSetting("freeWeightWU", 0f, 5000f, val -> EnduranceConfig.INSTANCE.freeWeightWU = val))
                            .then(floatSetting("adrenalineThreshold", 1f, 100f, val -> EnduranceConfig.INSTANCE.adrenalineThreshold = val))
                            .then(doubleSetting("adrenalineSpeedBonus", 0.0, 5.0, val -> EnduranceConfig.INSTANCE.adrenalineSpeedBonus = val))
                            .then(doubleSetting("exhaustedSpeedPenalty", -0.95, 0.0, val -> EnduranceConfig.INSTANCE.exhaustedSpeedPenalty = val))
                    )
                    .then(CommandManager.literal("default")
                            .then(CommandManager.literal("speedBonus").executes(ctx -> resetOption(ctx.getSource(), "speedBonus")))
                            .then(CommandManager.literal("baseWind").executes(ctx -> resetOption(ctx.getSource(), "baseWind")))
                            .then(CommandManager.literal("windGallopDrain").executes(ctx -> resetOption(ctx.getSource(), "windGallopDrain")))
                            .then(CommandManager.literal("baseEndurance").executes(ctx -> resetOption(ctx.getSource(), "baseEndurance")))
                            .then(CommandManager.literal("enduranceGallopDrain").executes(ctx -> resetOption(ctx.getSource(), "enduranceGallopDrain")))
                            .then(CommandManager.literal("freeWeightWU").executes(ctx -> resetOption(ctx.getSource(), "freeWeightWU")))
                            .then(CommandManager.literal("adrenalineThreshold").executes(ctx -> resetOption(ctx.getSource(), "adrenalineThreshold")))
                            .then(CommandManager.literal("adrenalineSpeedBonus").executes(ctx -> resetOption(ctx.getSource(), "adrenalineSpeedBonus")))
                            .then(CommandManager.literal("exhaustedSpeedPenalty").executes(ctx -> resetOption(ctx.getSource(), "exhaustedSpeedPenalty")))
                            .then(CommandManager.literal("all").executes(ctx -> resetOption(ctx.getSource(), "all")))
                    );

            dispatcher.register(root);
        });
    }

    private static int sendGlobal(ServerCommandSource source, String key) {
        source.sendFeedback(() -> Text.literal(EnduranceConfig.describeGlobal(key)), false);
        return 1;
    }

    private static int sendNow(ServerCommandSource source, String stat) {
        AbstractHorseEntity horse = findTargetHorse(source);
        if (horse == null) {
            source.sendError(Text.literal("No horse found—ride a horse or stand within 8 blocks of one."));
            return 0;
        }
        HorseEnduranceData data = (HorseEnduranceData) horse;
        String msg = switch (stat) {
            case "wind" -> String.format("§b[Now] Wind:§r %.1f / %.1f", data.getWind(), data.getMaxWind());
            case "endurance" -> String.format("§b[Now] Endurance:§r %.1f / %.1f", data.getEndurance(), data.getMaxEndurance());
            case "nerves" -> String.format("§b[Now] Nerves:§r %.1f / 100.0", data.getNerves());
            case "weight" -> String.format("§b[Now] Weight:§r %.1f WU", data.getTotalWeightWU());
            case "load" -> String.format("§b[Now] Load Multiplier:§r %.2fx", data.getLoadMultiplier());
            case "gait" -> "§b[Now] Gait:§r " + gaitName(data.getDetectedGait());
            case "adrenaline" -> "§b[Now] Adrenaline:§r " + (data.isAdrenalineActive() ? "§cACTIVE" : "§7Inactive");
            case "all" -> String.format(
                    "§6[Horse Now]§r\n" +
                    "§b- Wind:§r %.1f / %.1f\n" +
                    "§b- Endurance:§r %.1f / %.1f\n" +
                    "§b- Nerves:§r %.1f / 100.0\n" +
                    "§b- Weight / Load:§r %.1f WU (%.2fx)\n" +
                    "§b- Gait:§r %s | §bAdrenaline:§r %s",
                    data.getWind(), data.getMaxWind(),
                    data.getEndurance(), data.getMaxEndurance(),
                    data.getNerves(),
                    data.getTotalWeightWU(), data.getLoadMultiplier(),
                    gaitName(data.getDetectedGait()),
                    data.isAdrenalineActive() ? "§cACTIVE§r" : "§7Inactive§r"
            );
            default -> "§cUnknown live stat: " + stat;
        };
        source.sendFeedback(() -> Text.literal(msg), false);
        return 1;
    }

    private static int resetOption(ServerCommandSource source, String name) {
        if (EnduranceConfig.resetOption(name)) {
            source.sendFeedback(() -> Text.literal("§a[AdnHorse] Reset §e" + name + "§a to default and saved."), true);
            return 1;
        }
        source.sendError(Text.literal("Unknown option: " + name));
        return 0;
    }

    private static LiteralArgumentBuilder<ServerCommandSource> floatSetting(String name, float min, float max, Consumer<Float> setter) {
        return CommandManager.literal(name)
                .then(CommandManager.argument("value", FloatArgumentType.floatArg(min, max))
                        .executes(ctx -> {
                            float v = FloatArgumentType.getFloat(ctx, "value");
                            setter.accept(v);
                            EnduranceConfig.save();
                            ctx.getSource().sendFeedback(() -> Text.literal("§a[AdnHorse] Set §e" + name + "§a to §f" + v + "§a (saved)."), true);
                            return 1;
                        }));
    }

    private static LiteralArgumentBuilder<ServerCommandSource> doubleSetting(String name, double min, double max, Consumer<Double> setter) {
        return CommandManager.literal(name)
                .then(CommandManager.argument("value", DoubleArgumentType.doubleArg(min, max))
                        .executes(ctx -> {
                            double v = DoubleArgumentType.getDouble(ctx, "value");
                            setter.accept(v);
                            EnduranceConfig.save();
                            ctx.getSource().sendFeedback(() -> Text.literal("§a[AdnHorse] Set §e" + name + "§a to §f" + v + "§a (saved)."), true);
                            return 1;
                        }));
    }
}
