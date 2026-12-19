package com.paradisfabric.endurance;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.block.Block;
import net.minecraft.command.CommandSource;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.AbstractHorseEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.tag.TagKey;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.Box;
import net.minecraft.world.World;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;

public class IcysEnduranceMod implements ModInitializer {
    public static final String MOD_ID = "icys-endurance";

    /** Fabric event phase that runs before the default phase, so feeding is handled before Icy's interaction. */
    private static final Identifier HIGH_PRIORITY = new Identifier(MOD_ID, "high_priority");

    // ------------------------------------------------------------------
    // Hooks into Icy's Better Horses 1.20.1 (verified against its source, branch 1.20.1-fab, v2.5.0)
    // ------------------------------------------------------------------

    /**
     * Icy's road check lives in icy.betterhorses.net.feature.breed.ArchetypePerks: a horse is on a road when
     * horse.getBlockStateOn() (Yarn: getSteppingBlockState) is in Icy's block tag "icys-better-horses:horse_road".
     * We use Icy's own TagKey object from that class; if it can't be read, the same tag id is used.
     */
    private static TagKey<Block> icysRoad = null;

    @SuppressWarnings("unchecked")
    private static TagKey<Block> loadIcysRoadTag() {
        try {
            Field f = Class.forName("icy.betterhorses.net.feature.breed.ArchetypePerks").getDeclaredField("ROAD");
            f.setAccessible(true);
            Object tag = f.get(null);
            if (tag instanceof TagKey<?> key) return (TagKey<Block>) key;
        } catch (Throwable ignored) {}
        return TagKey.of(RegistryKeys.BLOCK, new Identifier("icys-better-horses", "horse_road"));
    }

    /** Western breeds in Icy's Better Horses (HorseBreed enum entries with the WESTERN archetype). */
    private static final Set<String> WESTERN_BREEDS = Set.of("morgan", "american_paint", "appaloosa");
    private static final Set<String> RACE_BREEDS = Set.of("thoroughbred", "arabian", "quarter");
    private static final Set<String> WAR_BREEDS = Set.of("friesian", "andalusian", "mustang");
    private static final Set<String> DRAFT_BREEDS = Set.of("percheron", "clydesdale", "shire", "belgian");

    /** Icy's hard speed cap for walk / trot / canter: 0.225 x {0.20, 0.45, 0.70} (BhGears.riddenSpeed). */
    private static final float[] ICYS_GEAR_CAPS = {0.0F, 0.225F * 0.20F, 0.225F * 0.45F, 0.225F * 0.70F};

    private static final Map<String, Map<Class<?>, Optional<Method>>> EXACT_METHODS = new ConcurrentHashMap<>();

    /** Calls one of Icy's public no-argument IHorseData methods by its exact name, or returns null. */
    private static Object callIcy(Object horse, String name) {
        Optional<Method> m = EXACT_METHODS.computeIfAbsent(name, n -> new ConcurrentHashMap<>())
                .computeIfAbsent(horse.getClass(), c -> {
                    try {
                        return Optional.of(c.getMethod(name));
                    } catch (Throwable e) {
                        return Optional.empty();
                    }
                });
        if (m.isEmpty()) return null;
        try {
            return m.get().invoke(horse);
        } catch (Throwable e) {
            return null;
        }
    }

    /** Icy's road check: true when the horse stands on a block in Icy's horse_road tag. */
    public static boolean isOnIcysRoad(AbstractHorseEntity horse) {
        if (icysRoad == null) icysRoad = loadIcysRoadTag();
        return horse.getSteppingBlockState().isIn(icysRoad);
    }

    /** Icy's current gear from IHorseData.bh_getGear() (0 stopped, 1 Walk .. 4 Gallop), or -1 for horses Icy doesn't manage. */
    public static int readIcysGait(AbstractHorseEntity horse) {
        Object gear = callIcy(horse, "bh_getGear");
        if (gear instanceof Number n) return Math.max(0, Math.min(4, n.intValue()));
        return -1;
    }

    /** Icy's speed cap for gears 1-3, or -1 for gallop and for horses Icy doesn't manage. */
    public static float icysGearCap(int gear) {
        return gear >= 1 && gear <= 3 ? ICYS_GEAR_CAPS[gear] : -1f;
    }

    /**
     * 1.20.1 attribute modifiers are keyed by UUID (1.21 uses Identifiers). The client only receives the UUID
     * (the name is not synced), so our modifiers are recognised by these fixed UUIDs, derived from their old ids.
     */
    public static UUID speedModifierId(String name) {
        return UUID.nameUUIDFromBytes((MOD_ID + ":" + name).getBytes(StandardCharsets.UTF_8));
    }

    private static final Set<UUID> OUR_SPEED_MODIFIERS = Set.of(
            speedModifierId("base_speed_boost"),
            speedModifierId("road_speed_boost"),
            speedModifierId("well_fed_boost"),
            speedModifierId("load_penalty"),
            speedModifierId("adrenaline_boost"),
            speedModifierId("wind_exhaustion"));

    /**
     * How much our own speed modifiers (base, road, well-fed, load, adrenaline, exhaustion) multiply the
     * movement speed attribute. Read from the attribute itself, so it is correct on the client too.
     */
    public static double ourSpeedFactor(net.minecraft.entity.attribute.EntityAttributeInstance attr) {
        double sumBase = 0.0, ourBase = 0.0, ourTotal = 1.0;
        for (net.minecraft.entity.attribute.EntityAttributeModifier m : attr.getModifiers()) {
            boolean ours = OUR_SPEED_MODIFIERS.contains(m.getId());
            if (m.getOperation() == net.minecraft.entity.attribute.EntityAttributeModifier.Operation.MULTIPLY_BASE) {
                sumBase += m.getValue();
                if (ours) ourBase += m.getValue();
            } else if (ours && m.getOperation() == net.minecraft.entity.attribute.EntityAttributeModifier.Operation.MULTIPLY_TOTAL) {
                ourTotal *= 1.0 + m.getValue();
            }
        }
        double without = 1.0 + sumBase - ourBase;
        double baseFactor = without > 0.01 ? (1.0 + sumBase) / without : 1.0;
        return baseFactor * ourTotal;
    }

    /** Snapshot of the Icy's data we care about. Callers should cache it. */
    public record HorseProfile(int bond, String horseClass, boolean western) {}

    public static HorseProfile readHorseProfile(AbstractHorseEntity horse) {
        // Icy's IHorseData: bh_getBond() and bh_getBreed() (a HorseBreed enum).
        Object bondObj = callIcy(horse, "bh_getBond");
        Object breedObj = callIcy(horse, "bh_getBreed");
        if (bondObj instanceof Number bondNum && breedObj instanceof Enum<?> breedEnum) {
            String breed = breedEnum.name().toLowerCase();
            String horseClass = WESTERN_BREEDS.contains(breed) ? "western"
                    : RACE_BREEDS.contains(breed) ? "race"
                    : WAR_BREEDS.contains(breed) ? "war"
                    : DRAFT_BREEDS.contains(breed) ? "draft"
                    : "standard";
            return new HorseProfile(bondNum.intValue(), horseClass, WESTERN_BREEDS.contains(breed));
        }
        // Horses Icy doesn't manage (llamas, camels, vanilla horses without Icy's data).
        return new HorseProfile(0, "standard", false);
    }

    /** Weight of everything inside a wagon's inventory, counted per item. */
    public static float computeCargoWeight(Inventory inv) {
        EnduranceConfig.Data c = EnduranceConfig.INSTANCE;
        float total = 0f;
        for (int i = 0; i < inv.size(); i++) {
            ItemStack stack = inv.getStack(i);
            if (stack.isEmpty()) continue;
            int max = stack.getMaxCount();
            float perItem;
            if (max <= 1) perItem = c.itemWeightUnstackable;
            else if (max <= 16) perItem = c.itemWeightMediumStack;
            else perItem = c.itemWeightStackable;
            total += perItem * stack.getCount();
        }
        return total;
    }

    // ------------------------------------------------------------------
    // Feeding
    // ------------------------------------------------------------------

    private record Feed(float wind, float endurance, float fullness, float heal) {}

    private static Feed feedFor(ItemStack stack) {
        EnduranceConfig.Data c = EnduranceConfig.INSTANCE;
        if (stack.isOf(Items.WHEAT)) return new Feed(c.wheatWind, c.wheatEndurance, c.wheatFullness, c.wheatHeal);
        if (stack.isOf(Items.APPLE)) return new Feed(c.appleWind, c.appleEndurance, c.appleFullness, c.appleHeal);
        if (stack.isOf(Items.CARROT)) return new Feed(c.carrotWind, c.carrotEndurance, c.carrotFullness, c.carrotHeal);
        if (stack.isOf(Items.GOLDEN_CARROT)) return new Feed(c.goldenCarrotWind, c.goldenCarrotEndurance, c.goldenCarrotFullness, c.goldenCarrotHeal);
        if (stack.isOf(Items.HAY_BLOCK)) return new Feed(c.hayBaleWind, c.hayBaleEndurance, c.hayBaleFullness, c.hayBaleHeal);
        return null;
    }

    private static ActionResult onUseEntity(PlayerEntity player, World world, Hand hand, Entity entity, EntityHitResult hit) {
        if (!(entity instanceof AbstractHorseEntity horse)) return ActionResult.PASS;
        if (player.isSpectator() || player.isSneaking()) return ActionResult.PASS;
        // Untamed horses and foals keep vanilla/Icy behavior (taming, growing up).
        if (!horse.isTame() || horse.isBaby()) return ActionResult.PASS;

        ItemStack stack = player.getStackInHand(hand);
        Feed feed = feedFor(stack);
        if (feed == null) return ActionResult.PASS;

        // Claim the interaction on the client too, so Icy's own handler doesn't run first.
        if (world.isClient) return ActionResult.SUCCESS;

        HorseEnduranceData data = (HorseEnduranceData) horse;
        EnduranceConfig.Data c = EnduranceConfig.INSTANCE;

        if (data.getFullness() > c.overfedThreshold) {
            // Refuses food: quiet head-shake snort, nothing eaten.
            world.playSound(null, horse.getBlockPos(), SoundEvents.ENTITY_HORSE_BREATHE, SoundCategory.NEUTRAL, 0.7f, 0.7f);
            return ActionResult.SUCCESS;
        }

        data.setWind(Math.min(data.getMaxWind(), data.getWind() + feed.wind()));
        data.setEndurance(Math.min(data.getMaxEndurance(), data.getEndurance() + feed.endurance()));
        data.setFullness(Math.min(100f, data.getFullness() + feed.fullness()));
        if (feed.heal() > 0f) horse.heal(feed.heal());

        // Keep vanilla breeding with golden carrots working.
        if (stack.isOf(Items.GOLDEN_CARROT) && !horse.isInLove() && horse.getBreedingAge() == 0) {
            horse.lovePlayer(player);
        }

        world.playSound(null, horse.getBlockPos(), SoundEvents.ENTITY_HORSE_EAT, SoundCategory.NEUTRAL, 0.8f, 1.0f);
        if (!player.getAbilities().creativeMode) stack.decrement(1);
        return ActionResult.SUCCESS;
    }

    // ------------------------------------------------------------------
    // Commands
    // ------------------------------------------------------------------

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

    private static final SuggestionProvider<ServerCommandSource> OPTION_SUGGESTIONS =
            (ctx, builder) -> CommandSource.suggestMatching(EnduranceConfig.optionNames(), builder);

    private static final SuggestionProvider<ServerCommandSource> RESET_SUGGESTIONS = (ctx, builder) -> {
        List<String> names = EnduranceConfig.optionNames();
        names.add("all");
        return CommandSource.suggestMatching(names, builder);
    };

    @Override
    public void onInitialize() {
        EnduranceConfig.load();

        UseEntityCallback.EVENT.addPhaseOrdering(HIGH_PRIORITY, Event.DEFAULT_PHASE);
        UseEntityCallback.EVENT.register(HIGH_PRIORITY, IcysEnduranceMod::onUseEntity);

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            LiteralArgumentBuilder<ServerCommandSource> root = CommandManager.literal("adnhorse")
                    .requires(source -> source.hasPermissionLevel(2))
                    .then(CommandManager.literal("get")
                            .then(CommandManager.literal("global")
                                    .then(CommandManager.argument("option", StringArgumentType.word())
                                            .suggests(OPTION_SUGGESTIONS)
                                            .executes(ctx -> sendGlobal(ctx.getSource(), StringArgumentType.getString(ctx, "option")))))
                            .then(CommandManager.literal("now")
                                    .then(CommandManager.literal("wind").executes(ctx -> sendNow(ctx.getSource(), "wind")))
                                    .then(CommandManager.literal("endurance").executes(ctx -> sendNow(ctx.getSource(), "endurance")))
                                    .then(CommandManager.literal("fullness").executes(ctx -> sendNow(ctx.getSource(), "fullness")))
                                    .then(CommandManager.literal("nerves").executes(ctx -> sendNow(ctx.getSource(), "nerves")))
                                    .then(CommandManager.literal("weight").executes(ctx -> sendNow(ctx.getSource(), "weight")))
                                    .then(CommandManager.literal("load").executes(ctx -> sendNow(ctx.getSource(), "load")))
                                    .then(CommandManager.literal("gait").executes(ctx -> sendNow(ctx.getSource(), "gait")))
                                    .then(CommandManager.literal("road").executes(ctx -> sendNow(ctx.getSource(), "road")))
                                    .then(CommandManager.literal("recovery").executes(ctx -> sendNow(ctx.getSource(), "recovery")))
                                    .then(CommandManager.literal("adrenaline").executes(ctx -> sendNow(ctx.getSource(), "adrenaline")))
                                    .then(CommandManager.literal("all").executes(ctx -> sendNow(ctx.getSource(), "all")))
                                    .then(CommandManager.literal("debug").executes(ctx -> sendNow(ctx.getSource(), "debug")))
                            )
                    )
                    .then(CommandManager.literal("set")
                            .then(CommandManager.argument("option", StringArgumentType.word())
                                    .suggests(OPTION_SUGGESTIONS)
                                    .then(CommandManager.argument("value", DoubleArgumentType.doubleArg())
                                            .executes(ctx -> setOption(ctx.getSource(),
                                                    StringArgumentType.getString(ctx, "option"),
                                                    DoubleArgumentType.getDouble(ctx, "value"))))))
                    .then(CommandManager.literal("default")
                            .then(CommandManager.argument("option", StringArgumentType.word())
                                    .suggests(RESET_SUGGESTIONS)
                                    .executes(ctx -> resetOption(ctx.getSource(), StringArgumentType.getString(ctx, "option")))))
                    .then(CommandManager.literal("reload").executes(ctx -> {
                        EnduranceConfig.load();
                        ctx.getSource().sendFeedback(() -> Text.literal("§a[AdnHorse] Config reloaded from file."), true);
                        return 1;
                    }));

            dispatcher.register(root);
        });
    }

    private static int sendGlobal(ServerCommandSource source, String key) {
        source.sendFeedback(() -> Text.literal(EnduranceConfig.describeGlobal(key)), false);
        return 1;
    }

    private static int setOption(ServerCommandSource source, String name, double value) {
        String error = EnduranceConfig.setOption(name, value);
        if (error != null) {
            source.sendError(Text.literal(error));
            return 0;
        }
        source.sendFeedback(() -> Text.literal("§a[AdnHorse] Set §e" + name + "§a to §f" + value + "§a (saved, active now)."), true);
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
            case "fullness" -> String.format("§b[Now] Fullness:§r %.1f / 100.0", data.getFullness());
            case "nerves" -> String.format("§b[Now] Nerves:§r %.1f / 100.0", data.getNerves());
            case "weight" -> String.format("§b[Now] Weight:§r %.1f WU", data.getTotalWeightWU());
            case "load" -> String.format("§b[Now] Load Multiplier:§r %.2fx", data.getLoadMultiplier());
            case "gait" -> "§b[Now] Gait:§r " + gaitName(data.getDetectedGait());
            case "road" -> "§b[Now] On road:§r " + (data.isOnRoad() ? "yes" : "no");
            case "recovery" -> String.format("§b[Now] Idle recovery multiplier:§r %.2fx", data.getRecoveryMultiplier());
            case "adrenaline" -> "§b[Now] Adrenaline:§r " + (data.isAdrenalineActive() ? "§cACTIVE" : "§7Inactive");
            case "debug" -> data.getDebugInfo();
            case "all" -> String.format(
                    "§6[Horse Now]§r\n" +
                    "§b- Wind:§r %.1f / %.1f\n" +
                    "§b- Endurance:§r %.1f / %.1f\n" +
                    "§b- Fullness:§r %.1f / 100.0\n" +
                    "§b- Nerves:§r %.1f / 100.0\n" +
                    "§b- Weight / Load:§r %.1f WU (%.2fx)\n" +
                    "§b- Gait:§r %s | §bRoad:§r %s | §bRecovery:§r %.2fx\n" +
                    "§b- Adrenaline:§r %s",
                    data.getWind(), data.getMaxWind(),
                    data.getEndurance(), data.getMaxEndurance(),
                    data.getFullness(),
                    data.getNerves(),
                    data.getTotalWeightWU(), data.getLoadMultiplier(),
                    gaitName(data.getDetectedGait()),
                    data.isOnRoad() ? "yes" : "no",
                    data.getRecoveryMultiplier(),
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
}
