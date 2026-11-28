package com.paradisfabric.endurance;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * All tuning values for Icy's Endurance. Every field in {@link Data} is read live by the
 * game logic, so changing a value with /adnhorse set (or editing the file and running
 * /adnhorse reload) takes effect on the next tick.
 */
public class EnduranceConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve("icys-endurance.json");

    public static final Data DEFAULTS = new Data();
    public static Data INSTANCE = new Data();

    public static class Data {
        // --- Speed ---
        public double baseSpeedMultiplier = 1.60;
        public double roadSpeedMultiplier = 1.30;
        public double westernRoadSpeedMultiplier = 1.50;
        public float roadEnduranceDrainMultiplier = 0.60f;
        public double adrenalineSpeedBonus = 0.20;
        public double exhaustedSpeedPenalty = -0.35;
        public double loadSpeedPenaltyPerLoad = 0.25;
        public double maxLoadSpeedPenalty = 0.50;

        // --- Wind (short-term, 0 - 320) ---
        public float baseWind = 320.0f;
        public float windRaceBonus = 80.0f;
        public float windDraftPenalty = 40.0f;
        public float bondWindPerPoint = 1.6f;
        public float windCeilingEnduranceRatio = 0.65f;
        public float windCeilingMinRatio = 0.25f;
        public float windGallopDrain = 0.20f;
        public float windCanterDrain = 0.08f;
        public float canterStrainThreshold = 1.25f;
        public float windRegenTrot = 0.25f;
        public float windRegenWalk = 0.50f;
        public float windRegenIdle = 0.65f;
        public float blownRecoverRatio = 0.15f;
        public int blownSlownessTicks = 40;

        // --- Endurance (long-term, 0 - 2400) ---
        public float baseEndurance = 2400.0f;
        public float enduranceDraftMultiplier = 1.25f;
        public float enduranceWarMultiplier = 1.146f;
        public float enduranceRaceMultiplier = 0.917f;
        public float bondEndurancePerPoint = 12.0f;
        public float enduranceFloor = 80.0f;
        public float enduranceGallopDrain = 0.045f;
        public float enduranceCanterDrain = 0.02f;
        public float redZoneEnduranceMultiplier = 3.5f;
        public float adrenalineEnduranceMultiplier = 4.0f;
        public float adrenalineWindDrainMultiplier = 0.15f;
        public float enduranceRegenWalk = 0.015f;
        public float enduranceRegenIdle = 0.057f;

        // --- Weight (WU) ---
        public float riderWU = 80.0f;
        public float passengerWU = 75.0f;
        public float largeWagonBaseWU = 85.0f;
        public float smallCartBaseWU = 42.5f;
        public float wagonSearchRadius = 5.5f;
        public float itemWeightStackable = 0.04f;
        public float itemWeightMediumStack = 1.5f;
        public float itemWeightUnstackable = 2.5f;
        public float overfedBellyWU = 5.0f;
        public float freeWeightWU = 100.0f;
        public float freeWeightDraftBonus = 160.0f;
        public float freeWeightWarBonus = 60.0f;
        public float freeWeightRacePenalty = 25.0f;
        public float bondFreeWeightPerPoint = 0.6f;
        public float loadDivisorWU = 200.0f;

        // --- Climb strain ---
        public float climbFreeRise = 2.5f;
        public float climbStrainPerBlock = 0.20f;
        public float climbMaxMultiplier = 2.2f;

        // --- Fullness (hidden, 0 - 100) ---
        public float fullnessDrainPerTick = 0.0008f;
        public float fullnessFastGaitMultiplier = 3.0f;
        public float fullnessHeavyLoadMultiplier = 2.0f;
        public float heavyLoadRatio = 1.5f;
        public float wellFedMin = 35.0f;
        public float wellFedMax = 75.0f;
        public double wellFedSpeedBonus = 0.07;
        public float wellFedWindRegenMultiplier = 1.07f;
        public float wellFedEnduranceRegenMultiplier = 1.25f;
        public float overfedThreshold = 90.0f;

        // --- Feeding table: wind / endurance / fullness / heal ---
        public float wheatWind = 4.0f;
        public float wheatEndurance = 12.5f;
        public float wheatFullness = 7.5f;
        public float wheatHeal = 2.0f;
        public float appleWind = 7.5f;
        public float appleEndurance = 22.5f;
        public float appleFullness = 11.0f;
        public float appleHeal = 3.0f;
        public float carrotWind = 9.0f;
        public float carrotEndurance = 27.5f;
        public float carrotFullness = 12.5f;
        public float carrotHeal = 3.0f;
        public float goldenCarrotWind = 17.5f;
        public float goldenCarrotEndurance = 55.0f;
        public float goldenCarrotFullness = 17.5f;
        public float goldenCarrotHeal = 4.0f;
        public float hayBaleWind = 15.0f;
        public float hayBaleEndurance = 47.5f;
        public float hayBaleFullness = 22.5f;
        public float hayBaleHeal = 20.0f;

        // --- Camp recovery ---
        public int hayBaleRadius = 4;
        public int hayBaleStockedCount = 3;
        public float hayBaleFewMultiplier = 1.75f;
        public float hayBaleStockedMultiplier = 2.50f;
        public float hitchedMultiplier = 1.50f;

        // --- Nerves / adrenaline ---
        public float adrenalineThreshold = 65.0f;
        public float nervesSpookThreshold = 60.0f;
        public float nervesRisePerUpdate = 0.45f;
        public float nervesFallPerUpdate = 0.15f;
        public float titanScanRadius = 64.0f;
        public float titanMinHeight = 4.0f;
        public float titanThreat = 115.0f;
        public float hostileScanRadius = 24.0f;
        public float hostileThreat = 45.0f;
        public float darknessThreat = 28.0f;
        public float buckOffThreshold = 95.0f;
        public int buckOffMinBond = 15;
    }

    public static void load() {
        try {
            if (Files.exists(CONFIG_PATH)) {
                try (Reader reader = Files.newBufferedReader(CONFIG_PATH)) {
                    Data loaded = GSON.fromJson(reader, Data.class);
                    if (loaded != null) {
                        INSTANCE = loaded;
                    }
                }
            }
            // Always write back so new options appear in older config files.
            save();
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    public static void save() {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            try (Writer writer = Files.newBufferedWriter(CONFIG_PATH)) {
                GSON.toJson(INSTANCE, writer);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /** Names of every tunable option, in file order. */
    public static List<String> optionNames() {
        List<String> names = new ArrayList<>();
        for (Field f : Data.class.getFields()) {
            if (!Modifier.isStatic(f.getModifiers())) names.add(f.getName());
        }
        return names;
    }

    private static Field findField(String name) {
        try {
            Field f = Data.class.getField(name);
            return Modifier.isStatic(f.getModifiers()) ? null : f;
        } catch (NoSuchFieldException e) {
            return null;
        }
    }

    /** Sets an option by name. Returns an error message, or null on success. */
    public static String setOption(String name, double value) {
        Field f = findField(name);
        if (f == null) return "Unknown option: " + name;
        if (Double.isNaN(value) || Double.isInfinite(value)) return "Value must be a number.";
        try {
            Class<?> t = f.getType();
            if (t == double.class) f.setDouble(INSTANCE, value);
            else if (t == float.class) f.setFloat(INSTANCE, (float) value);
            else if (t == int.class) f.setInt(INSTANCE, (int) Math.round(value));
            else return "Option " + name + " cannot be set from a command.";
        } catch (IllegalAccessException e) {
            return "Could not set " + name + ": " + e.getMessage();
        }
        save();
        return null;
    }

    public static boolean resetOption(String name) {
        if (name.equals("all")) {
            INSTANCE = new Data();
            save();
            return true;
        }
        Field f = findField(name);
        if (f == null) return false;
        try {
            f.set(INSTANCE, f.get(DEFAULTS));
        } catch (IllegalAccessException e) {
            return false;
        }
        save();
        return true;
    }

    public static String describeGlobal(String name) {
        Field f = findField(name);
        if (f == null) return "§cUnknown global variable: " + name;
        try {
            return "§e[Global] " + name + ":§r " + f.get(INSTANCE) + " §7(default " + f.get(DEFAULTS) + ")";
        } catch (IllegalAccessException e) {
            return "§cCould not read " + name;
        }
    }
}
