package com.paradisfabric.endurance;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.command.CommandSource;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.AbstractHorseEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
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
import java.lang.reflect.Modifier;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

public class IcysEnduranceMod implements ModInitializer {
    public static final String MOD_ID = "icys-endurance";

    /** Fabric event phase that runs before the default phase, so feeding is handled before Icy's interaction. */
    private static final Identifier HIGH_PRIORITY = Identifier.of(MOD_ID, "high_priority");

    // ------------------------------------------------------------------
    // Reflection helpers for Icy's Better Horses (road check, gait, breed)
    // ------------------------------------------------------------------

    /** Our own interface methods are merged into the horse class, so never mistake them for Icy's. */
    private static final Set<String> OWN_METHOD_NAMES = new HashSet<>();
    static {
        for (Method m : HorseEnduranceData.class.getMethods()) OWN_METHOD_NAMES.add(m.getName());
    }

    /** Reads one value (a method result or a field) from a horse. */
    @FunctionalInterface
    private interface Accessor {
        Object read(Object horse);
    }

    private static final Map<Class<?>, Optional<Accessor>> ROAD_ACCESSORS = new ConcurrentHashMap<>();
    private static final Map<Class<?>, Optional<Accessor>> GAIT_ACCESSORS = new ConcurrentHashMap<>();
    private static final Map<Class<?>, Optional<Accessor>> BREED_ACCESSORS = new ConcurrentHashMap<>();

    /**
     * Finds a no-argument method (or, failing that, a field) on the horse whose name contains
     * {@code keyword} and whose type passes {@code typeOk}. The result is cached per class.
     */
    private static Optional<Accessor> findAccessor(Class<?> cls, String keyword, Predicate<Class<?>> typeOk) {
        for (Method m : cls.getMethods()) {
            if (m.getParameterCount() != 0 || Modifier.isStatic(m.getModifiers())) continue;
            if (OWN_METHOD_NAMES.contains(m.getName())) continue;
            if (!m.getName().toLowerCase().contains(keyword)) continue;
            if (!typeOk.test(m.getReturnType())) continue;
            try {
                m.setAccessible(true);
            } catch (Exception e) {
                continue;
            }
            return Optional.of(obj -> {
                try { return m.invoke(obj); } catch (Exception e) { return null; }
            });
        }
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                String n = f.getName().toLowerCase();
                // Skip our own mixin fields.
                if (n.contains("detectedgait") || n.contains("previousgait") || n.contains("onroad") || n.contains("icysendurance")) continue;
                if (!n.contains(keyword) || !typeOk.test(f.getType())) continue;
                try {
                    f.setAccessible(true);
                } catch (Exception e) {
                    continue;
                }
                return Optional.of(obj -> {
                    try { return f.get(obj); } catch (Exception e) { return null; }
                });
            }
        }
        return Optional.empty();
    }

    /** Asks Icy's Better Horses whether this horse is on a road. False if Icy's check can't be found. */
    public static boolean isOnIcysRoad(AbstractHorseEntity horse) {
        Optional<Accessor> acc = ROAD_ACCESSORS.computeIfAbsent(horse.getClass(),
                c -> findAccessor(c, "road", t -> t == boolean.class || t == Boolean.class));
        if (acc.isEmpty()) return false;
        Object res = acc.get().read(horse);
        return res instanceof Boolean b && b;
    }

    /** Reads Icy's gait (0 Idle .. 4 Gallop), or -1 if it can't be found. */
    public static int readIcysGait(AbstractHorseEntity horse) {
        Optional<Accessor> acc = GAIT_ACCESSORS.computeIfAbsent(horse.getClass(),
                c -> findAccessor(c, "gait", t -> t.isEnum() || t == int.class || t == Integer.class));
        if (acc.isEmpty()) return -1;
        Object res = acc.get().read(horse);
        if (res instanceof Enum<?> e) return e.ordinal();
        if (res instanceof Number n) return n.intValue();
        return -1;
    }

    /** Snapshot of the Icy's data we care about. Reading it writes NBT, so callers should cache it. */
    public record HorseProfile(int bond, String horseClass, boolean western) {}

    public static HorseProfile readHorseProfile(AbstractHorseEntity horse) {
        int bond = 0;
        String horseClass = "standard";
        StringBuilder breedText = new StringBuilder();
        try {
            NbtCompound nbt = new NbtCompound();
            horse.writeNbt(nbt);
            if (nbt.contains("Bond")) bond = nbt.getInt("Bond");
            else if (nbt.contains("bond")) bond = nbt.getInt("bond");
            if (nbt.contains("HorseClass")) horseClass = nbt.getString("HorseClass").toLowerCase();
            else if (nbt.contains("Class")) horseClass = nbt.getString("Class").toLowerCase();
            for (String key : nbt.getKeys()) {
                String k = key.toLowerCase();
                if ((k.contains("breed") || k.contains("class")) && nbt.getType(key) == NbtElement.STRING_TYPE) {
                    breedText.append(nbt.getString(key).toLowerCase()).append(' ');
                }
            }
        } catch (Exception ignored) {}

        Optional<Accessor> acc = BREED_ACCESSORS.computeIfAbsent(horse.getClass(),
                c -> findAccessor(c, "breed", t -> t.isEnum() || t == String.class));
        if (acc.isPresent()) {
            Object res = acc.get().read(horse);
            if (res != null) breedText.append(res.toString().toLowerCase());
        }
        boolean western = breedText.toString().contains("western") || horseClass.contains("western");
        return new HorseProfile(bond, horseClass, western);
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
        stack.decrementUnlessCreative(1, player);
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
