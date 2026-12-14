package com.ubtechinc.alpha.hardware.ubx;

/**
 * Common lifecycle contract for continuous walk controllers managed by {@link UbxPlayer}
 * ({@link GaitWalker} using pre-baked .ubx/JSON frames and {@link ImprovedGaitWalker}
 * using real-time 3D IK direct-servo control).
 */
public interface WalkSession extends Runnable {
    void setSpeed(float s);
    void setLeaseMs(long ms);
    void beat();
    void release();
    boolean isFinishing();
    int phase();
    float speed();
    float targetSpeed();
    int cycles();
    String endReason();
}
