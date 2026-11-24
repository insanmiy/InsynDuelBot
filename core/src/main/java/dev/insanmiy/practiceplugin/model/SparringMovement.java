package dev.insanmiy.practiceplugin.model;

public final class SparringMovement {
  private static final double READY_DISTANCE = 2.55;
  private static final double RECOVERY_DISTANCE = 2.9;

  private SparringMovement() {}

  public static float forwardInput(double distance, boolean attackReady) {
    double desiredDistance = attackReady ? READY_DISTANCE : RECOVERY_DISTANCE;
    return (float) Math.clamp((distance - desiredDistance) * 2.5, -.85, 1.0);
  }

  public static boolean jumpReset(
      boolean meleeHit, double horizontalKnockbackSquared, double chance, double roll) {
    return meleeHit && horizontalKnockbackSquared > .02 && roll < chance;
  }
}
