package dev.insanmiy.practiceplugin.bot;

import dev.insanmiy.practiceplugin.config.*;
import dev.insanmiy.practiceplugin.model.BotOptions;
import dev.insanmiy.practiceplugin.model.PracticeMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;


public interface BotPlatform extends AutoCloseable {
  Player player();

  void tick(Player opponent, Difficulty difficulty, Arena arena, boolean fighting);
  
  void reset(Location location);

  default void relocate(Location location) {
    reset(location);
  }

  boolean isTeleporting();

  default void onOpponentHit() {}

  default void onIncomingDamage(double amount) {}

  default void onIncomingMeleeHit() {}

  default void onRepairImpact(boolean repaired) {}

  default void onOpponentPearled(Player opponent) {}

  default void onTotemPopped() {}

  default void configure(BotOptions options, boolean naturalRegeneration, PracticeMode mode) {}

  @Override
  void close();
}
