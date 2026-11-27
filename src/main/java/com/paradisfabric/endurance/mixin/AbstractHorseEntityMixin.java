package com.paradisfabric.endurance.mixin;

import com.paradisfabric.endurance.HorseEnduranceData;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributeModifier;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.passive.AbstractHorseEntity;
import net.minecraft.entity.passive.AnimalEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.inventory.Inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.registry.Registries;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

@Mixin(AbstractHorseEntity.class)
public abstract class AbstractHorseEntityMixin extends AnimalEntity implements HorseEnduranceData {

    @Unique private static final Identifier BASE_SPEED_MOD_ID = Identifier.of("icys-endurance", "base_speed_boost");
    @Unique private static final Identifier ADRENALINE_MOD_ID = Identifier.of("icys-endurance", "adrenaline_boost");
    @Unique private static final Identifier EXHAUSTED_MOD_ID = Identifier.of("icys-endurance", "wind_exhaustion");

    @Unique private float wind = 320f;
    @Unique private float endurance = 2400f;
    @Unique private float nerves = 0f;

    @Unique private float cachedWeightWU = 0f;
    @Unique private float cachedLoadMult = 1.0f;
    @Unique private boolean adrenalineActive = false;
    @Unique private boolean wasAdrenalineActive = false;
    @Unique private int detectedGait = 0;

    @Unique private final Deque<Double> yHistory = new ArrayDeque<>(64);
    @Unique private int tickCounter = 0;

    protected AbstractHorseEntityMixin(EntityType<? extends AnimalEntity> entityType, World world) {
        super(entityType, world);
    }

    @Unique
    private int readIcysBond() {
        try {
            NbtCompound nbt = new NbtCompound();
            this.writeNbt(nbt);
            if (nbt.contains("Bond")) return nbt.getInt("Bond");
            if (nbt.contains("bond")) return nbt.getInt("bond");
        } catch (Exception ignored) {}
        return 0;
    }

    @Unique
    private String readIcysClass() {
        try {
            NbtCompound nbt = new NbtCompound();
            this.writeNbt(nbt);
            if (nbt.contains("HorseClass")) return nbt.getString("HorseClass").toLowerCase();
            if (nbt.contains("Class")) return nbt.getString("Class").toLowerCase();
        } catch (Exception ignored) {}
        return "standard";
    }

    @Unique
    private int readIcysGait(double horizontalSpeed) {
        try {
            for (Method m : this.getClass().getMethods()) {
                if (m.getName().toLowerCase().contains("gait") && m.getParameterCount() == 0) {
                    Object res = m.invoke(this);
                    if (res instanceof Enum<?> e) return e.ordinal();
                    if (res instanceof Number n) return n.intValue();
                }
            }
            for (Field f : this.getClass().getDeclaredFields()) {
                if (f.getName().toLowerCase().contains("gait")) {
                    f.setAccessible(true);
                    Object res = f.get(this);
                    if (res instanceof Enum<?> e) return e.ordinal();
                    if (res instanceof Number n) return n.intValue();
                }
            }
        } catch (Exception ignored) {}

        // Adjusted thresholds for +40% faster horses
        if (horizontalSpeed < 0.03) return 0; // Idle
        if (horizontalSpeed < 0.19) return 1; // Walk
        if (horizontalSpeed < 0.33) return 2; // Trot
        if (horizontalSpeed < 0.46) return 3; // Canter
        return 4;                             // Gallop
    }

    @Override
    public float getMaxEndurance() {
        int bond = readIcysBond();
        String horseClass = readIcysClass();
        float base = 2400f;
        if (horseClass.contains("draft") || horseClass.contains("work")) base = 3000f;
        else if (horseClass.contains("war") || horseClass.contains("charger")) base = 2750f;
        else if (horseClass.contains("race")) base = 2200f;
        return base + (bond * 12f);
    }

    @Override
    public float getMaxWind() {
        int bond = readIcysBond();
        String horseClass = readIcysClass();
        // 320 wind / 4.0 drain per sec = 80 seconds (1 min 20 sec) full gallop for a starter horse
        float baseMax = 320f + (bond * 1.6f);
        if (horseClass.contains("race")) baseMax += 80f;
        else if (horseClass.contains("draft")) baseMax -= 40f;

        float maxEnd = getMaxEndurance();
        float threshold = maxEnd * 0.65f;
        float ceilingRatio = Math.min(1.0f, Math.max(0.25f, this.endurance / threshold));
        return baseMax * ceilingRatio;
    }

    @Unique
    private float getFreeWeightCapacityWU() {
        int bond = readIcysBond();
        String horseClass = readIcysClass();
        float cap = 100f + (bond * 0.6f);
        if (horseClass.contains("draft") || horseClass.contains("work")) cap += 160f;
        else if (horseClass.contains("war")) cap += 60f;
        else if (horseClass.contains("race")) cap -= 25f;
        return cap;
    }

    @Unique
    private void recalculateWeight() {
        float totalWU = 0f;

        List<Entity> riders = this.getPassengerList();
        if (!riders.isEmpty()) {
            totalWU += 80f;
            if (riders.size() > 1) {
                totalWU += (riders.size() - 1) * 75f;
            }
        }

        Box searchBox = this.getBoundingBox().expand(5.5);
        List<Entity> nearby = this.getWorld().getOtherEntities(this, searchBox);
        for (Entity entity : nearby) {
            Identifier id = Registries.ENTITY_TYPE.getId(entity.getType());
            String path = id.getPath().toLowerCase();
            if (id.getNamespace().contains("icys") && (path.contains("cart") || path.contains("wagon") || path.contains("carriage"))) {
                totalWU += 120f;
                totalWU += entity.getPassengerList().size() * 75f;

                if (entity instanceof Inventory inv) {
                    for (int i = 0; i < inv.size(); i++) {
                        ItemStack stack = inv.getStack(i);
                        if (!stack.isEmpty()) {
                            float stackFactor = (float) stack.getCount() / stack.getMaxCount();
                            totalWU += 1.5f * stackFactor;
                        }
                    }
                }
                break;
            }
        }

        this.cachedWeightWU = totalWU;
        float freeCap = getFreeWeightCapacityWU();
        this.cachedLoadMult = 1.0f + Math.max(0f, (totalWU - freeCap) / 200f);
    }

    @Unique
    private float computeContinuousClimbMultiplier() {
        yHistory.addLast(this.getY());
        if (yHistory.size() > 60) {
            yHistory.removeFirst();
        }
        if (yHistory.size() < 20) return 1.0f;

        double deltaY = this.getY() - yHistory.peekFirst();
        if (deltaY <= 2.5) return 1.0f;
        return (float) Math.min(2.2, 1.0 + ((deltaY - 2.5) * 0.20));
    }

    @Unique
    private void updateNervesAndAdrenaline() {
        float targetThreat = 0f;
        Box scanBox = this.getBoundingBox().expand(64.0);
        List<Entity> entities = this.getWorld().getOtherEntities(this, scanBox);

        for (Entity e : entities) {
            Identifier id = Registries.ENTITY_TYPE.getId(e.getType());
            String ns = id.getNamespace().toLowerCase();
            double dist = Math.sqrt(this.squaredDistanceTo(e));

            if (ns.contains("dannys") || ns.contains("aot") || e.getHeight() >= 4.0f) {
                float sizeScale = Math.max(1.0f, e.getHeight() / 6.0f);
                float proximity = (float) Math.max(0.0, (64.0 - dist) / 64.0);
                targetThreat = Math.max(targetThreat, proximity * 115f * sizeScale);
            } else if (e instanceof HostileEntity && dist < 24.0) {
                float proximity = (float) ((24.0 - dist) / 24.0);
                targetThreat = Math.max(targetThreat, proximity * 45f);
            }
        }

        int light = this.getWorld().getLightLevel(this.getBlockPos());
        if (light <= 3 && !this.getWorld().isDay()) {
            targetThreat = Math.max(targetThreat, 28f);
        }

        int bond = readIcysBond();
        String horseClass = readIcysClass();
        float composure = 1.0f - (bond * 0.004f);
        if (horseClass.contains("war")) composure *= 0.65f;
        else if (horseClass.contains("race")) composure *= 1.25f;

        float adjustedTarget = Math.min(100f, targetThreat * composure);

        if (adjustedTarget > this.nerves) {
            this.nerves = Math.min(100f, this.nerves + 0.45f);
        } else {
            this.nerves = Math.max(0f, this.nerves - 0.15f);
        }

        this.adrenalineActive = this.nerves >= 65f;

        if (this.adrenalineActive && !this.wasAdrenalineActive) {
            this.getWorld().playSound(null, this.getBlockPos(), SoundEvents.ENTITY_HORSE_ANGRY, SoundCategory.NEUTRAL, 1.4f, 1.3f);
            this.getWorld().playSound(null, this.getBlockPos(), SoundEvents.ENTITY_HORSE_BREATHE, SoundCategory.NEUTRAL, 1.3f, 1.45f);
        }
        this.wasAdrenalineActive = this.adrenalineActive;

        if (this.nerves >= 95f && bond < 15 && this.hasPassengers() && this.random.nextInt(40) == 0) {
            this.removeAllPassengers();
            this.getWorld().playSound(null, this.getBlockPos(), SoundEvents.ENTITY_HORSE_ANGRY, SoundCategory.NEUTRAL, 1.4f, 1.1f);
        }
    }

    @Unique
    private void playDiegeticFeedback(float currentMaxWind, float maxEndurance) {
        if (!(this.getWorld() instanceof ServerWorld serverWorld)) return;

        // 1. Heavy panting & sweat particles when Wind is in the Red Zone (< 25% -> after ~60s of gallop)
        if (this.wind < currentMaxWind * 0.25f && this.detectedGait >= 3) {
            if (tickCounter % 25 == 0) {
                serverWorld.playSound(null, this.getBlockPos(), SoundEvents.ENTITY_HORSE_BREATHE, SoundCategory.NEUTRAL, 1.1f, 0.85f);
            }
            if (tickCounter % 5 == 0) {
                serverWorld.spawnParticles(ParticleTypes.SPLASH, this.getX(), this.getY() + 1.1, this.getZ(), 2, 0.35, 0.2, 0.35, 0.02);
            }
        }

        // 2. Deep fatigue puffs when Long-Term Endurance is worn down (< 35%)
        if (this.endurance < maxEndurance * 0.35f && this.detectedGait >= 2 && tickCounter % 45 == 0) {
            serverWorld.playSound(null, this.getBlockPos(), SoundEvents.ENTITY_HORSE_BREATHE, SoundCategory.NEUTRAL, 0.95f, 0.65f);
            serverWorld.spawnParticles(ParticleTypes.CLOUD, this.getX(), this.getY() + 1.3, this.getZ(), 2, 0.25, 0.1, 0.25, 0.01);
        }

        // 3. Ongoing panicked snorts while in Adrenaline surge
        if (this.adrenalineActive && tickCounter % 35 == 0) {
            serverWorld.playSound(null, this.getBlockPos(), SoundEvents.ENTITY_HORSE_BREATHE, SoundCategory.NEUTRAL, 1.15f, 1.35f);
        }
    }

    @Inject(method = "tick", at = @At("TAIL"))
    private void onHorseTick(CallbackInfo ci) {
        if (this.getWorld().isClient) return;

        tickCounter++;
        Vec3d vel = this.getVelocity();
        double horizSpeed = Math.hypot(vel.x, vel.z);
        this.detectedGait = readIcysGait(horizSpeed);

        if (tickCounter % 10 == 0) {
            recalculateWeight();
            updateNervesAndAdrenaline();
        }

        float climbMult = computeContinuousClimbMultiplier();
        float totalEffort = this.cachedLoadMult * climbMult;
        float currentMaxWind = getMaxWind();
        float maxEndurance = getMaxEndurance();

        if (this.detectedGait == 4) { // GALLOP (0.20/tick = 4.0/sec -> 80 seconds on 320 Wind)
            float windDrain = (0.20f * totalEffort) * (this.adrenalineActive ? 0.15f : 1.0f);
            this.wind = Math.max(0f, this.wind - windDrain);

            float endDrain = 0.045f * totalEffort;
            if (this.wind < currentMaxWind * 0.25f) endDrain *= 3.5f;
            if (this.adrenalineActive) endDrain *= 4.0f;

            this.endurance = Math.max(80f, this.endurance - endDrain);

        } else if (this.detectedGait == 3) { // CANTER
            if (totalEffort > 1.25f) {
                this.wind = Math.max(0f, this.wind - 0.08f * (totalEffort - 1.1f));
                this.endurance = Math.max(80f, this.endurance - 0.02f * totalEffort);
            }
        } else if (this.detectedGait == 2) { // TROT
            this.wind = Math.min(currentMaxWind, this.wind + 0.25f);
        } else if (this.detectedGait == 1) { // WALK
            this.wind = Math.min(currentMaxWind, this.wind + 0.50f);
            if (tickCounter % 100 == 0) {
                this.endurance = Math.min(maxEndurance, this.endurance + 1.5f);
            }
        } else { // IDLE
            this.wind = Math.min(currentMaxWind, this.wind + 0.65f);
            if (tickCounter % 35 == 0) {
                this.endurance = Math.min(maxEndurance, this.endurance + 2.0f);
            }
        }

        if (this.wind > currentMaxWind) {
            this.wind = currentMaxWind;
        }

        playDiegeticFeedback(currentMaxWind, maxEndurance);

        EntityAttributeInstance speedAttr = this.getAttributeInstance(EntityAttributes.GENERIC_MOVEMENT_SPEED);
        if (speedAttr != null) {
            // Permanent +40% base speed boost for all horses
            if (!speedAttr.hasModifier(BASE_SPEED_MOD_ID)) {
                speedAttr.addPersistentModifier(new EntityAttributeModifier(
                        BASE_SPEED_MOD_ID, 0.40, EntityAttributeModifier.Operation.ADD_MULTIPLIED_BASE));
            }

            speedAttr.removeModifier(ADRENALINE_MOD_ID);
            speedAttr.removeModifier(EXHAUSTED_MOD_ID);

            if (this.adrenalineActive) {
                speedAttr.addTemporaryModifier(new EntityAttributeModifier(
                        ADRENALINE_MOD_ID, 0.20, EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            } else if (this.wind <= 1.0f && this.detectedGait >= 4) {
                speedAttr.addTemporaryModifier(new EntityAttributeModifier(
                        EXHAUSTED_MOD_ID, -0.35, EntityAttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            }
        }
    }

    @Inject(method = "interactMob", at = @At("HEAD"))
    private void onFeedHorse(PlayerEntity player, Hand hand, CallbackInfoReturnable<ActionResult> cir) {
        if (this.getWorld().isClient) return;
        ItemStack stack = player.getStackInHand(hand);
        float maxEnd = getMaxEndurance();

        if (stack.isOf(Items.APPLE) || stack.isOf(Items.CARROT) || stack.isOf(Items.WHEAT)) {
            this.endurance = Math.min(maxEnd, this.endurance + 30f);
            this.nerves = Math.max(0f, this.nerves - 8f);
        } else if (stack.isOf(Items.GOLDEN_CARROT) || stack.isOf(Items.GOLDEN_APPLE)) {
            this.endurance = Math.min(maxEnd, this.endurance + 120f);
            this.nerves = Math.max(0f, this.nerves - 20f);
        } else if (stack.isOf(Items.HAY_BLOCK)) {
            this.endurance = Math.min(maxEnd, this.endurance + 180f);
        }
    }

    @Inject(method = "writeCustomDataToNbt", at = @At("TAIL"))
    private void writeEnduranceNbt(NbtCompound nbt, CallbackInfo ci) {
        nbt.putFloat("IcysEndurance_Wind", this.wind);
        nbt.putFloat("IcysEndurance_Endurance", this.endurance);
        nbt.putFloat("IcysEndurance_Nerves", this.nerves);
    }

    @Inject(method = "readCustomDataFromNbt", at = @At("TAIL"))
    private void readEnduranceNbt(NbtCompound nbt, CallbackInfo ci) {
        if (nbt.contains("IcysEndurance_Wind")) this.wind = nbt.getFloat("IcysEndurance_Wind");
        if (nbt.contains("IcysEndurance_Endurance")) this.endurance = nbt.getFloat("IcysEndurance_Endurance");
        if (nbt.contains("IcysEndurance_Nerves")) this.nerves = nbt.getFloat("IcysEndurance_Nerves");
    }

    @Override public float getWind() { return wind; }
    @Override public void setWind(float wind) { this.wind = wind; }
    @Override public float getEndurance() { return endurance; }
    @Override public void setEndurance(float endurance) { this.endurance = endurance; }
    @Override public float getNerves() { return nerves; }
    @Override public void setNerves(float nerves) { this.nerves = nerves; }
    @Override public float getTotalWeightWU() { return cachedWeightWU; }
    @Override public float getLoadMultiplier() { return cachedLoadMult; }
    @Override public boolean isAdrenalineActive() { return adrenalineActive; }
    @Override public int getDetectedGait() { return detectedGait; }
}
