package com.paradisfabric.endurance.mixin;

import com.paradisfabric.endurance.EnduranceConfig;
import com.paradisfabric.endurance.HorseEnduranceData;
import com.paradisfabric.endurance.IcysEnduranceMod;
import net.minecraft.block.Blocks;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.decoration.LeashKnotEntity;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.passive.AbstractHorseEntity;
import net.minecraft.entity.passive.AnimalEntity;
import net.minecraft.inventory.Inventory;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleEffect;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.Registries;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

@Mixin(value = AbstractHorseEntity.class, priority = 1500)
public abstract class AbstractHorseEntityMixin extends AnimalEntity implements HorseEnduranceData {

    @Unique private static final Identifier BASE_SPEED_MOD_ID = Identifier.of("icys-endurance", "base_speed_boost");
    @Unique private static final Identifier ROAD_SPEED_MOD_ID = Identifier.of("icys-endurance", "road_speed_boost");
    @Unique private static final Identifier WELL_FED_MOD_ID = Identifier.of("icys-endurance", "well_fed_boost");
    @Unique private static final Identifier LOAD_MOD_ID = Identifier.of("icys-endurance", "load_penalty");
    @Unique private static final Identifier ADRENALINE_MOD_ID = Identifier.of("icys-endurance", "adrenaline_boost");
    @Unique private static final Identifier EXHAUSTED_MOD_ID = Identifier.of("icys-endurance", "wind_exhaustion");

    // Persistent state
    @Unique private float wind = 320f;
    @Unique private float endurance = 2400f;
    @Unique private float fullness = 0f;
    @Unique private float nerves = 0f;
    @Unique private boolean crossed50 = false;
    @Unique private boolean crossed90 = false;
    @Unique private boolean milestonesInitialized = false;

    // Cached / per-tick state
    @Unique private IcysEnduranceMod.HorseProfile profile = null;
    @Unique private float cachedWeightWU = 0f;
    @Unique private float cachedLoadMult = 1.0f;
    @Unique private boolean heavyLoad = false;
    @Unique private boolean adrenalineActive = false;
    @Unique private boolean wasAdrenalineActive = false;
    @Unique private boolean onRoad = false;
    @Unique private int roadGraceTicks = 0;
    @Unique private float recoveryMultiplier = 1.0f;
    @Unique private int detectedGait = 0;
    @Unique private int previousGait = 0;
    @Unique private boolean blown = false;
    @Unique private int blownPulseTicks = 0;
    @Unique private int coatMistTicks = 0;
    @Unique private boolean hadPassengers = false;

    @Unique private double lastX, lastZ;
    @Unique private int stillTicks = 0;
    @Unique private int lastIcyGear = -1;
    @Unique private final int[] gaitHistory = new int[200];
    @Unique private int gaitHistoryIndex = 0;
    @Unique private boolean hasLastPos = false;
    @Unique private final Deque<Double> yHistory = new ArrayDeque<>(64);
    @Unique private int tickCounter = 0;

    protected AbstractHorseEntityMixin(EntityType<? extends AnimalEntity> entityType, World world) {
        super(entityType, world);
    }

    // ------------------------------------------------------------------
    // Breed / bond scaling (all values from EnduranceConfig)
    // ------------------------------------------------------------------

    @Unique
    private IcysEnduranceMod.HorseProfile profile() {
        if (this.profile == null) {
            this.profile = IcysEnduranceMod.readHorseProfile((AbstractHorseEntity) (Object) this);
        }
        return this.profile;
    }

    @Override
    public float getMaxEndurance() {
        EnduranceConfig.Data c = EnduranceConfig.INSTANCE;
        IcysEnduranceMod.HorseProfile p = profile();
        String cls = p.horseClass();
        float base = c.baseEndurance;
        if (cls.contains("draft") || cls.contains("work")) base *= c.enduranceDraftMultiplier;
        else if (cls.contains("war") || cls.contains("charger")) base *= c.enduranceWarMultiplier;
        else if (cls.contains("race")) base *= c.enduranceRaceMultiplier;
        return base + p.bond() * c.bondEndurancePerPoint;
    }

    @Override
    public float getMaxWind() {
        EnduranceConfig.Data c = EnduranceConfig.INSTANCE;
        IcysEnduranceMod.HorseProfile p = profile();
        String cls = p.horseClass();
        float baseMax = c.baseWind + p.bond() * c.bondWindPerPoint;
        if (cls.contains("race")) baseMax += c.windRaceBonus;
        else if (cls.contains("draft")) baseMax -= c.windDraftPenalty;

        // Dynamic ceiling: low Endurance caps Wind (320 -> 80 at the default 0.25 floor).
        float threshold = Math.max(1f, getMaxEndurance() * c.windCeilingEnduranceRatio);
        float ceilingRatio = Math.min(1.0f, Math.max(c.windCeilingMinRatio, this.endurance / threshold));
        return baseMax * ceilingRatio;
    }

    @Unique
    private float getFreeWeightCapacityWU() {
        EnduranceConfig.Data c = EnduranceConfig.INSTANCE;
        IcysEnduranceMod.HorseProfile p = profile();
        String cls = p.horseClass();
        float cap = c.freeWeightWU + p.bond() * c.bondFreeWeightPerPoint;
        if (cls.contains("draft") || cls.contains("work")) cap += c.freeWeightDraftBonus;
        else if (cls.contains("war")) cap += c.freeWeightWarBonus;
        else if (cls.contains("race")) cap -= c.freeWeightRacePenalty;
        return cap;
    }

    // ------------------------------------------------------------------
    // Gait detection
    // ------------------------------------------------------------------

    /**
     * The gait comes from Icy's gear, never from measured speed, so speed multipliers can't change it.
     * Holding forward is turned into gear 4 on the client (IcysGearControllerMixin), so a gallop is always gear 4.
     * The only movement check is "has the horse moved at all in the last 5 ticks", which doesn't depend on speed.
     */
    @Unique
    private int detectGait() {
        if (this.stillTicks >= 5) return 0; // standing still (stopped, or pushing into a wall)

        // Icy's gears: 1 walk, 2 trot, 3 canter, 4 gallop. Gear 0 is stopped or braking.
        if (this.lastIcyGear >= 0) return this.lastIcyGear;

        // Horses Icy doesn't manage: moving counts as a walk.
        return 1;
    }

    @Unique
    private static String gaitLabel(int gait) {
        return switch (gait) {
            case 1 -> "walk";
            case 2 -> "trot";
            case 3 -> "canter";
            case 4 -> "gallop";
            default -> "idle";
        };
    }

    /** Chat readout for /adnhorse get now debug. Not a HUD: it is only printed when the command runs. */
    @Override
    public String getDebugInfo() {
        int[] counts = new int[5];
        for (int g : gaitHistory) counts[Math.max(0, Math.min(4, g))]++;
        return String.format(
                "§6[Horse Debug]§r\n" +
                "§b- Icy gear (server):§r %d (-1 = not an Icy horse, 0 = stopped or braking)\n" +
                "§b- Ticks without moving:§r %d\n" +
                "§b- Gait now:§r %s\n" +
                "§b- Last 10 s (ticks):§r gallop %d, canter %d, trot %d, walk %d, idle %d",
                this.lastIcyGear,
                this.stillTicks,
                gaitLabel(this.detectedGait),
                counts[4], counts[3], counts[2], counts[1], counts[0]);
    }

    @Unique
    private double currentRoadMultiplier() {
        EnduranceConfig.Data c = EnduranceConfig.INSTANCE;
        return profile().western() ? c.westernRoadSpeedMultiplier : c.roadSpeedMultiplier;
    }

    // ------------------------------------------------------------------
    // Weight
    // ------------------------------------------------------------------

    @Unique
    private void recalculateWeight() {
        EnduranceConfig.Data c = EnduranceConfig.INSTANCE;
        float totalWU = 0f;

        List<Entity> riders = this.getPassengerList();
        if (!riders.isEmpty()) {
            totalWU += c.riderWU;
            totalWU += (riders.size() - 1) * c.passengerWU;
        }

        Box searchBox = this.getBoundingBox().expand(c.wagonSearchRadius);
        List<Entity> nearby = this.getWorld().getOtherEntities(this, searchBox);
        for (Entity entity : nearby) {
            Identifier id = Registries.ENTITY_TYPE.getId(entity.getType());
            String path = id.getPath().toLowerCase();
            if (id.getNamespace().contains("icys") && (path.contains("cart") || path.contains("wagon") || path.contains("carriage"))) {
                boolean small = path.contains("small") || (path.contains("cart") && !path.contains("wagon"));
                totalWU += small ? c.smallCartBaseWU : c.largeWagonBaseWU;
                totalWU += entity.getPassengerList().size() * c.passengerWU;
                if (entity instanceof Inventory inv) {
                    totalWU += IcysEnduranceMod.computeCargoWeight(inv);
                }
                break;
            }
        }

        if (this.fullness > c.overfedThreshold) {
            totalWU += c.overfedBellyWU;
        }

        this.cachedWeightWU = totalWU;
        float freeCap = getFreeWeightCapacityWU();
        this.cachedLoadMult = 1.0f + Math.max(0f, (totalWU - freeCap) / Math.max(1f, c.loadDivisorWU));
        this.heavyLoad = totalWU > freeCap * c.heavyLoadRatio;
    }

    @Unique
    private float computeContinuousClimbMultiplier() {
        EnduranceConfig.Data c = EnduranceConfig.INSTANCE;
        yHistory.addLast(this.getY());
        if (yHistory.size() > 60) {
            yHistory.removeFirst();
        }
        if (yHistory.size() < 20) return 1.0f;

        double deltaY = this.getY() - yHistory.peekFirst();
        if (deltaY <= c.climbFreeRise) return 1.0f;
        return (float) Math.min(c.climbMaxMultiplier, 1.0 + ((deltaY - c.climbFreeRise) * c.climbStrainPerBlock));
    }

    // ------------------------------------------------------------------
    // Nerves
    // ------------------------------------------------------------------

    @Unique
    private void updateNervesAndAdrenaline() {
        EnduranceConfig.Data c = EnduranceConfig.INSTANCE;
        float targetThreat = 0f;
        Box scanBox = this.getBoundingBox().expand(c.titanScanRadius);
        List<Entity> entities = this.getWorld().getOtherEntities(this, scanBox);

        for (Entity e : entities) {
            Identifier id = Registries.ENTITY_TYPE.getId(e.getType());
            String ns = id.getNamespace().toLowerCase();
            double dist = Math.sqrt(this.squaredDistanceTo(e));

            if (ns.contains("dannys") || ns.contains("aot") || e.getHeight() >= c.titanMinHeight) {
                float sizeScale = Math.max(1.0f, e.getHeight() / 6.0f);
                float proximity = (float) Math.max(0.0, (c.titanScanRadius - dist) / c.titanScanRadius);
                targetThreat = Math.max(targetThreat, proximity * c.titanThreat * sizeScale);
            } else if (e instanceof HostileEntity && dist < c.hostileScanRadius) {
                float proximity = (float) ((c.hostileScanRadius - dist) / c.hostileScanRadius);
                targetThreat = Math.max(targetThreat, proximity * c.hostileThreat);
            }
        }

        int light = this.getWorld().getLightLevel(this.getBlockPos());
        if (light <= 3 && !this.getWorld().isDay()) {
            targetThreat = Math.max(targetThreat, c.darknessThreat);
        }

        IcysEnduranceMod.HorseProfile p = profile();
        float composure = 1.0f - (p.bond() * 0.004f);
        if (p.horseClass().contains("war")) composure *= 0.65f;
        else if (p.horseClass().contains("race")) composure *= 1.25f;

        float adjustedTarget = Math.min(100f, targetThreat * composure);

        if (adjustedTarget > this.nerves) {
            this.nerves = Math.min(100f, this.nerves + c.nervesRisePerUpdate);
        } else {
            this.nerves = Math.max(0f, this.nerves - c.nervesFallPerUpdate);
        }

        this.adrenalineActive = this.nerves >= c.adrenalineThreshold;

        if (this.adrenalineActive && !this.wasAdrenalineActive) {
            this.getWorld().playSound(null, this.getBlockPos(), SoundEvents.ENTITY_HORSE_ANGRY, SoundCategory.NEUTRAL, 1.4f, 1.3f);
            this.getWorld().playSound(null, this.getBlockPos(), SoundEvents.ENTITY_HORSE_BREATHE, SoundCategory.NEUTRAL, 1.3f, 1.45f);
        }
        this.wasAdrenalineActive = this.adrenalineActive;

        if (this.nerves >= c.buckOffThreshold && p.bond() < c.buckOffMinBond && this.hasPassengers() && this.random.nextInt(40) == 0) {
            this.removeAllPassengers();
            this.getWorld().playSound(null, this.getBlockPos(), SoundEvents.ENTITY_HORSE_ANGRY, SoundCategory.NEUTRAL, 1.4f, 1.1f);
        }
    }

    // ------------------------------------------------------------------
    // Camp recovery: Hay Bales nearby + hitched to a fence post
    // ------------------------------------------------------------------

    @Unique
    private void updateCampRecovery() {
        EnduranceConfig.Data c = EnduranceConfig.INSTANCE;
        int r = Math.max(0, c.hayBaleRadius);
        int needed = Math.max(1, c.hayBaleStockedCount);
        int hay = 0;
        BlockPos center = this.getBlockPos();
        for (BlockPos pos : BlockPos.iterate(center.add(-r, -r, -r), center.add(r, r, r))) {
            if (pos.getSquaredDistance(center) > (double) r * r) continue;
            if (this.getWorld().getBlockState(pos).isOf(Blocks.HAY_BLOCK)) {
                hay++;
                if (hay >= needed) break;
            }
        }
        float hayMult = hay >= needed ? c.hayBaleStockedMultiplier : (hay > 0 ? c.hayBaleFewMultiplier : 1.0f);
        float hitchMult = (this.isLeashed() && this.getLeashHolder() instanceof LeashKnotEntity) ? c.hitchedMultiplier : 1.0f;
        this.recoveryMultiplier = hayMult * hitchMult;
    }

    // ------------------------------------------------------------------
    // Diegetic feedback (server-side particles and sounds only, no HUD)
    // ------------------------------------------------------------------

    @Unique
    private void sound(SoundEvent sound, float volume, float pitch) {
        this.getWorld().playSound(null, this.getBlockPos(), sound, SoundCategory.NEUTRAL, volume, pitch);
    }

    @Unique
    private void particlesAtMuzzle(ServerWorld world, ParticleEffect type, int count, double spread, double speed) {
        double yaw = Math.toRadians(this.getBodyYaw());
        double fx = -Math.sin(yaw), fz = Math.cos(yaw);
        world.spawnParticles(type, this.getX() + fx * 1.1, this.getY() + 1.5, this.getZ() + fz * 1.1, count, spread, spread, spread, speed);
    }

    @Unique
    private void particlesAtFlanks(ServerWorld world, ParticleEffect type, int count) {
        double yaw = Math.toRadians(this.getBodyYaw());
        double fx = -Math.sin(yaw), fz = Math.cos(yaw);
        world.spawnParticles(type, this.getX() + fx * 0.4, this.getY() + 1.1, this.getZ() + fz * 0.4, count, 0.35, 0.2, 0.35, 0.02);
    }

    @Unique
    private void playDiegeticFeedback(float maxWind, float maxEndurance, boolean justMounted, boolean milestone) {
        if (!(this.getWorld() instanceof ServerWorld world)) return;
        EnduranceConfig.Data c = EnduranceConfig.INSTANCE;
        float windRatio = maxWind > 0f ? this.wind / maxWind : 1f;
        float endRatio = maxEndurance > 0f ? this.endurance / maxEndurance : 1f;

        // Wind 50% -> 25%: light breath puffs at the muzzle while running.
        if (!this.blown && windRatio < 0.5f && windRatio >= 0.25f && this.detectedGait >= 3) {
            if (tickCounter % 20 == 0) particlesAtMuzzle(world, ParticleTypes.POOF, 3, 0.08, 0.02);
            if (tickCounter % 40 == 0) sound(SoundEvents.ENTITY_HORSE_BREATHE, 0.5f, 1.2f);
        }

        // Wind < 25% (red zone): sweat off neck and flanks, heavier panting.
        if (!this.blown && windRatio < 0.25f) {
            if (tickCounter % 5 == 0) {
                particlesAtFlanks(world, ParticleTypes.FALLING_WATER, 4);
                particlesAtFlanks(world, ParticleTypes.SPLASH, 2);
            }
            if (tickCounter % 25 == 0) sound(SoundEvents.ENTITY_HORSE_BREATHE, 1.0f, 0.85f);
        }

        // Blown: steady sweat drip until Wind recovers.
        if (this.blown) {
            if (tickCounter % 3 == 0) particlesAtFlanks(world, ParticleTypes.FALLING_WATER, 3);
            if (tickCounter % 30 == 0) sound(SoundEvents.ENTITY_HORSE_BREATHE, 0.9f, 0.7f);
        }

        // Endurance < 50%: warm coat mist when coming to a stop from a trot or faster.
        if (endRatio < 0.5f && this.previousGait >= 2 && this.detectedGait == 0) {
            this.coatMistTicks = 40;
        }
        if (this.coatMistTicks > 0) {
            this.coatMistTicks--;
            if (this.coatMistTicks % 4 == 0) {
                world.spawnParticles(ParticleTypes.CLOUD, this.getX(), this.getY() + 1.4, this.getZ(), 2, 0.3, 0.1, 0.3, 0.01);
            }
        }

        // Endurance < 20%: weary groan on mounting, heavier sweat even at a canter.
        if (endRatio < 0.2f) {
            if (justMounted) {
                sound(SoundEvents.ENTITY_HORSE_BREATHE, 0.9f, 0.5f);
                sound(SoundEvents.ENTITY_HORSE_ANGRY, 0.4f, 0.6f);
            }
            if (this.detectedGait >= 3 && tickCounter % 6 == 0) {
                particlesAtFlanks(world, ParticleTypes.FALLING_WATER, 3);
            }
        }

        // Recovery milestones (50% / 90%): one quiet contented snort and a few subtle particles.
        if (milestone) {
            sound(SoundEvents.ENTITY_HORSE_BREATHE, 0.4f, 1.1f);
            particlesAtMuzzle(world, ParticleTypes.HAPPY_VILLAGER, 3, 0.3, 0.0);
        }

        // Nerves above the spook threshold: hoof stomps and rapid breath puffs.
        if (this.nerves > c.nervesSpookThreshold) {
            if (tickCounter % 30 == 0) sound(SoundEvents.ENTITY_HORSE_STEP, 1.0f, 0.8f);
            if (tickCounter % 10 == 0) particlesAtMuzzle(world, ParticleTypes.POOF, 2, 0.06, 0.03);
        }

        // Ongoing panicked snorts while in an adrenaline surge.
        if (this.adrenalineActive && tickCounter % 35 == 0) {
            sound(SoundEvents.ENTITY_HORSE_BREATHE, 1.15f, 1.35f);
        }
    }

    // ------------------------------------------------------------------
    // Speed modifiers
    // ------------------------------------------------------------------

    @Unique
    private static void setModifier(EntityAttributeInstance attr, Identifier id, double value, EntityAttributeModifier.Operation op) {
        EntityAttributeModifier current = attr.getModifier(id);
        if (value == 0.0) {
            if (current != null) attr.removeModifier(id);
            return;
        }
        if (current != null && current.value() == value) return;
        if (current != null) attr.removeModifier(id);
        attr.addTemporaryModifier(new EntityAttributeModifier(id, value, op));
    }

    @Unique
    private void updateSpeedModifiers(boolean wellFed) {
        EnduranceConfig.Data c = EnduranceConfig.INSTANCE;
        EntityAttributeInstance attr = this.getAttributeInstance(EntityAttributes.GENERIC_MOVEMENT_SPEED);
        if (attr == null) return;

        setModifier(attr, BASE_SPEED_MOD_ID, c.baseSpeedMultiplier - 1.0, EntityAttributeModifier.Operation.ADD_MULTIPLIED_BASE);
        setModifier(attr, ROAD_SPEED_MOD_ID, this.onRoad ? currentRoadMultiplier() - 1.0 : 0.0, EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        setModifier(attr, WELL_FED_MOD_ID, wellFed ? c.wellFedSpeedBonus : 0.0, EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);

        double loadPenalty = Math.min(c.maxLoadSpeedPenalty, (this.cachedLoadMult - 1.0) * c.loadSpeedPenaltyPerLoad);
        setModifier(attr, LOAD_MOD_ID, -Math.max(0.0, loadPenalty), EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);

        boolean exhausted = !this.adrenalineActive && (this.blownPulseTicks > 0 || (this.wind <= 1.0f && this.detectedGait >= 4));
        setModifier(attr, ADRENALINE_MOD_ID, this.adrenalineActive ? c.adrenalineSpeedBonus : 0.0, EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
        setModifier(attr, EXHAUSTED_MOD_ID, exhausted ? c.exhaustedSpeedPenalty : 0.0, EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
    }

    /**
     * How much our own speed modifiers (base, road, well-fed, load, adrenaline, exhaustion) multiply the
     * movement speed attribute. Read from the attribute itself, so it is correct on the client too.
     */
    @Unique
    private static double ourSpeedFactor(EntityAttributeInstance attr) {
        double sumBase = 0.0, ourBase = 0.0, ourTotal = 1.0;
        for (EntityAttributeModifier m : attr.getModifiers()) {
            boolean ours = m.id().getNamespace().equals("icys-endurance");
            if (m.operation() == EntityAttributeModifier.Operation.ADD_MULTIPLIED_BASE) {
                sumBase += m.value();
                if (ours) ourBase += m.value();
            } else if (ours && m.operation() == EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL) {
                ourTotal *= 1.0 + m.value();
            }
        }
        double without = 1.0 + sumBase - ourBase;
        double baseFactor = without > 0.01 ? (1.0 + sumBase) / without : 1.0;
        return baseFactor * ourTotal;
    }

    // ------------------------------------------------------------------
    // Main tick
    // ------------------------------------------------------------------

    @Inject(method = "tick", at = @At("TAIL"))
    private void onHorseTick(CallbackInfo ci) {
        if (this.getWorld().isClient) return;
        EnduranceConfig.Data c = EnduranceConfig.INSTANCE;

        tickCounter++;
        if (tickCounter % 100 == 0) this.profile = null; // re-read bond / class / breed every 5 seconds

        // Has the horse moved at all? Any change counts, however small or large, so speed settings don't matter.
        boolean moved = !hasLastPos || this.getX() != lastX || this.getZ() != lastZ;
        this.stillTicks = moved ? 0 : Math.min(1000, this.stillTicks + 1);
        lastX = this.getX();
        lastZ = this.getZ();
        hasLastPos = true;

        // Icy's gear (server copy, sent by the rider's client whenever the gear changes).
        this.lastIcyGear = IcysEnduranceMod.readIcysGait((AbstractHorseEntity) (Object) this);

        // Icy's road check, with the same 2-second grace Icy uses so small gaps in a road don't flicker.
        if (IcysEnduranceMod.isOnIcysRoad((AbstractHorseEntity) (Object) this)) {
            this.roadGraceTicks = 40;
        } else if (this.roadGraceTicks > 0) {
            this.roadGraceTicks--;
        }
        this.onRoad = this.roadGraceTicks > 0;

        this.previousGait = this.detectedGait;
        this.detectedGait = detectGait();
        gaitHistory[gaitHistoryIndex] = this.detectedGait;
        gaitHistoryIndex = (gaitHistoryIndex + 1) % gaitHistory.length;

        if (tickCounter % 10 == 0) {
            recalculateWeight();
            updateNervesAndAdrenaline();
        }
        if (this.detectedGait == 0) {
            if (tickCounter % 20 == 0) updateCampRecovery();
        } else {
            this.recoveryMultiplier = 1.0f;
        }

        float climbMult = computeContinuousClimbMultiplier();
        float totalEffort = this.cachedLoadMult * climbMult;
        float maxWind = getMaxWind();
        float maxEndurance = getMaxEndurance();

        boolean wellFed = this.fullness >= c.wellFedMin && this.fullness <= c.wellFedMax;
        float windRegenMult = wellFed ? c.wellFedWindRegenMultiplier : 1.0f;
        float endRegenMult = wellFed ? c.wellFedEnduranceRegenMultiplier : 1.0f;
        float roadDrainMult = this.onRoad ? c.roadEnduranceDrainMultiplier : 1.0f;

        if (this.detectedGait == 4) { // GALLOP
            float windDrain = c.windGallopDrain * totalEffort * (this.adrenalineActive ? c.adrenalineWindDrainMultiplier : 1.0f);
            this.wind = Math.max(0f, this.wind - windDrain);

            float endDrain = c.enduranceGallopDrain * totalEffort * roadDrainMult;
            if (this.wind < maxWind * 0.25f) endDrain *= c.redZoneEnduranceMultiplier;
            if (this.adrenalineActive) endDrain *= c.adrenalineEnduranceMultiplier;
            this.endurance = Math.max(c.enduranceFloor, this.endurance - endDrain);

        } else if (this.detectedGait == 3) { // CANTER
            if (totalEffort > c.canterStrainThreshold) {
                this.wind = Math.max(0f, this.wind - c.windCanterDrain * (totalEffort - 1.1f));
                this.endurance = Math.max(c.enduranceFloor, this.endurance - c.enduranceCanterDrain * totalEffort * roadDrainMult);
            }
        } else if (this.detectedGait == 2) { // TROT
            this.wind = Math.min(maxWind, this.wind + c.windRegenTrot * windRegenMult);
        } else if (this.detectedGait == 1) { // WALK
            this.wind = Math.min(maxWind, this.wind + c.windRegenWalk * windRegenMult);
            this.endurance = Math.min(maxEndurance, this.endurance + c.enduranceRegenWalk * endRegenMult);
        } else { // IDLE
            this.wind = Math.min(maxWind, this.wind + c.windRegenIdle * windRegenMult);
            this.endurance = Math.min(maxEndurance, this.endurance + c.enduranceRegenIdle * this.recoveryMultiplier * endRegenMult);
        }

        if (this.wind > maxWind) {
            this.wind = maxWind;
        }

        // Hidden Fullness: slow baseline drain, faster at canter/gallop and under heavy load. Weather has no effect.
        float fullDrain = c.fullnessDrainPerTick;
        if (this.detectedGait >= 3) fullDrain *= c.fullnessFastGaitMultiplier;
        if (this.heavyLoad) fullDrain *= c.fullnessHeavyLoadMultiplier;
        this.fullness = Math.max(0f, this.fullness - fullDrain);

        // Blown (0 Wind): strained snort and a brief slowness pulse, until Wind is back above 15%.
        if (!this.blown && this.wind <= 0f) {
            this.blown = true;
            this.blownPulseTicks = c.blownSlownessTicks;
            sound(SoundEvents.ENTITY_HORSE_ANGRY, 1.0f, 0.6f);
            sound(SoundEvents.ENTITY_HORSE_BREATHE, 1.0f, 0.6f);
        } else if (this.blown && this.wind > maxWind * c.blownRecoverRatio) {
            this.blown = false;
        }
        if (this.blownPulseTicks > 0) this.blownPulseTicks--;

        // Recovery milestones at 50% and 90% Endurance.
        float endRatio = maxEndurance > 0f ? this.endurance / maxEndurance : 1f;
        boolean milestone = false;
        if (!this.milestonesInitialized) {
            this.crossed50 = endRatio >= 0.5f;
            this.crossed90 = endRatio >= 0.9f;
            this.milestonesInitialized = true;
        } else {
            if (!this.crossed50 && endRatio >= 0.5f) { this.crossed50 = true; milestone = true; }
            else if (this.crossed50 && endRatio < 0.5f) this.crossed50 = false;
            if (!this.crossed90 && endRatio >= 0.9f) { this.crossed90 = true; milestone = true; }
            else if (this.crossed90 && endRatio < 0.9f) this.crossed90 = false;
        }

        boolean hasRiders = this.hasPassengers();
        boolean justMounted = hasRiders && !this.hadPassengers;
        this.hadPassengers = hasRiders;

        playDiegeticFeedback(maxWind, maxEndurance, justMounted, milestone);
        updateSpeedModifiers(wellFed);
    }

    // ------------------------------------------------------------------
    // Save / load
    // ------------------------------------------------------------------

    @Inject(method = "writeCustomDataToNbt", at = @At("TAIL"))
    private void writeEnduranceNbt(NbtCompound nbt, CallbackInfo ci) {
        nbt.putFloat("IcysEndurance_Wind", this.wind);
        nbt.putFloat("IcysEndurance_Endurance", this.endurance);
        nbt.putFloat("IcysEndurance_Fullness", this.fullness);
        nbt.putFloat("IcysEndurance_Nerves", this.nerves);
        nbt.putBoolean("IcysEndurance_Crossed50", this.crossed50);
        nbt.putBoolean("IcysEndurance_Crossed90", this.crossed90);
    }

    @Inject(method = "readCustomDataFromNbt", at = @At("TAIL"))
    private void readEnduranceNbt(NbtCompound nbt, CallbackInfo ci) {
        if (nbt.contains("IcysEndurance_Wind")) this.wind = nbt.getFloat("IcysEndurance_Wind");
        if (nbt.contains("IcysEndurance_Endurance")) this.endurance = nbt.getFloat("IcysEndurance_Endurance");
        if (nbt.contains("IcysEndurance_Fullness")) this.fullness = nbt.getFloat("IcysEndurance_Fullness");
        if (nbt.contains("IcysEndurance_Nerves")) this.nerves = nbt.getFloat("IcysEndurance_Nerves");
        if (nbt.contains("IcysEndurance_Crossed50")) {
            this.crossed50 = nbt.getBoolean("IcysEndurance_Crossed50");
            this.crossed90 = nbt.getBoolean("IcysEndurance_Crossed90");
            this.milestonesInitialized = true;
        }
    }

    @Override public float getWind() { return wind; }
    @Override public void setWind(float wind) { this.wind = wind; }
    @Override public float getEndurance() { return endurance; }
    @Override public void setEndurance(float endurance) { this.endurance = endurance; }
    @Override public float getFullness() { return fullness; }
    @Override public void setFullness(float fullness) { this.fullness = fullness; }
    @Override public float getNerves() { return nerves; }
    @Override public void setNerves(float nerves) { this.nerves = nerves; }
    @Override public boolean hasCrossed50() { return crossed50; }
    @Override public boolean hasCrossed90() { return crossed90; }
    @Override public float getTotalWeightWU() { return cachedWeightWU; }
    @Override public float getLoadMultiplier() { return cachedLoadMult; }
    @Override public boolean isAdrenalineActive() { return adrenalineActive; }
    @Override public boolean isOnRoad() { return onRoad; }
    @Override public float getRecoveryMultiplier() { return recoveryMultiplier; }
    @Override public int getDetectedGait() { return detectedGait; }
}
