package com.paradisfabric.endurance;

public interface HorseEnduranceData {
    float getWind();
    void setWind(float wind);
    float getMaxWind();

    float getEndurance();
    void setEndurance(float endurance);
    float getMaxEndurance();

    float getFullness();
    void setFullness(float fullness);

    float getNerves();
    void setNerves(float nerves);

    /** Recovery milestone flags: true once Endurance is at or above 50% / 90% of max. */
    boolean hasCrossed50();
    boolean hasCrossed90();

    float getTotalWeightWU();
    float getLoadMultiplier();
    boolean isAdrenalineActive();
    boolean isOnRoad();
    float getRecoveryMultiplier();
    int getDetectedGait();

    /** Multi-line chat readout for /adnhorse get now debug (printed only when the command runs). */
    String getDebugInfo();
}
