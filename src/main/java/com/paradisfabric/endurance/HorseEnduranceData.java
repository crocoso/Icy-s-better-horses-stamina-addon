package com.paradisfabric.endurance;

public interface HorseEnduranceData {
    float getWind();
    void setWind(float wind);
    float getMaxWind();

    float getEndurance();
    void setEndurance(float endurance);
    float getMaxEndurance();

    float getNerves();
    void setNerves(float nerves);

    float getTotalWeightWU();
    float getLoadMultiplier();
    boolean isAdrenalineActive();
    int getDetectedGait(); // 0=Idle, 1=Walk, 2=Trot, 3=Canter, 4=Gallop
}
