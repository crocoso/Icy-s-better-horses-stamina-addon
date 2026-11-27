package com.paradisfabric.endurance;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;

public class EnduranceConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FabricLoader.getInstance().getConfigDir().resolve("icys-endurance.json");

    public static final Data DEFAULTS = new Data();
    public static Data INSTANCE = new Data();

    public static class Data {
        public double speedBonus = 0.40;
        public float baseWind = 320.0f;
        public float windGallopDrain = 0.20f;
        public float baseEndurance = 2400.0f;
        public float enduranceGallopDrain = 0.045f;
        public float freeWeightWU = 100.0f;
        public float adrenalineThreshold = 65.0f;
        public double adrenalineSpeedBonus = 0.20;
        public double exhaustedSpeedPenalty = -0.35;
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
            } else {
                save();
            }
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

    public static boolean resetOption(String name) {
        Data c = INSTANCE;
        Data d = DEFAULTS;
        switch (name) {
            case "speedBonus" -> c.speedBonus = d.speedBonus;
            case "baseWind" -> c.baseWind = d.baseWind;
            case "windGallopDrain" -> c.windGallopDrain = d.windGallopDrain;
            case "baseEndurance" -> c.baseEndurance = d.baseEndurance;
            case "enduranceGallopDrain" -> c.enduranceGallopDrain = d.enduranceGallopDrain;
            case "freeWeightWU" -> c.freeWeightWU = d.freeWeightWU;
            case "adrenalineThreshold" -> c.adrenalineThreshold = d.adrenalineThreshold;
            case "adrenalineSpeedBonus" -> c.adrenalineSpeedBonus = d.adrenalineSpeedBonus;
            case "exhaustedSpeedPenalty" -> c.exhaustedSpeedPenalty = d.exhaustedSpeedPenalty;
            case "all" -> INSTANCE = new Data();
            default -> {
                return false;
            }
        }
        save();
        return true;
    }

    public static String describeGlobal(String name) {
        Data c = INSTANCE;
        return switch (name) {
            case "speedBonus" -> "§e[Global] speedBonus:§r " + c.speedBonus + " §7(base speed multiplier; stacks with adrenaline/exhaustion)";
            case "baseWind" -> "§e[Global] baseWind:§r " + c.baseWind + " §7(breed range: ~" + (c.baseWind - 40f) + " draft to ~" + (c.baseWind + 80f) + " race, plus bond scaling)";
            case "windGallopDrain" -> "§e[Global] windGallopDrain:§r " + c.windGallopDrain + "/tick §7(scaled by load & hill climb; reduced during adrenaline)";
            case "baseEndurance" -> "§e[Global] baseEndurance:§r " + c.baseEndurance + " §7(breed range: ~" + Math.round(c.baseEndurance * 0.92f) + " race to ~" + Math.round(c.baseEndurance * 1.25f) + " draft, plus bond scaling)";
            case "enduranceGallopDrain" -> "§e[Global] enduranceGallopDrain:§r " + c.enduranceGallopDrain + "/tick §7(3.5x in red-zone wind, 4x during adrenaline)";
            case "freeWeightWU" -> "§e[Global] freeWeightWU:§r " + c.freeWeightWU + " WU §7(breed range: ~" + (c.freeWeightWU - 25f) + " race to ~" + (c.freeWeightWU + 160f) + " draft, plus bond scaling)";
            case "adrenalineThreshold" -> "§e[Global] adrenalineThreshold:§r " + c.adrenalineThreshold + " §7(nerves value 0-100 required to trigger surge)";
            case "adrenalineSpeedBonus" -> "§e[Global] adrenalineSpeedBonus:§r " + c.adrenalineSpeedBonus + " §7(extra speed multiplier while panicked/surging)";
            case "exhaustedSpeedPenalty" -> "§e[Global] exhaustedSpeedPenalty:§r " + c.exhaustedSpeedPenalty + " §7(speed penalty at 0 wind while forcing gallop)";
            default -> "§cUnknown global variable: " + name;
        };
    }
}
