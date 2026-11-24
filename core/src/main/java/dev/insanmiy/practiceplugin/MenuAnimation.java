package dev.insanmiy.practiceplugin;

import org.bukkit.*;
import org.bukkit.inventory.ItemStack;

final class MenuAnimation implements Runnable {
  private final PracticePlugin plugin;
  private int frame;
  private final ItemStack[] panes = new ItemStack[3];

  private ItemStack pane(int variant) {
    if (panes[variant] == null) {
      panes[variant] =
          new ItemStack(
              variant == 0
                  ? Material.LIGHT_BLUE_STAINED_GLASS_PANE
                  : variant == 1 ? Material.CYAN_STAINED_GLASS_PANE : Material.BLUE_STAINED_GLASS_PANE);
      ItemMetadata.edit(panes[variant], meta -> meta.setHideTooltip(true));
    }
    return panes[variant];
  }

  MenuAnimation(PracticePlugin plugin) {
    this.plugin = plugin;
  }

  public void run() {
    if (!plugin.getConfig().getBoolean("menu-animations", true)) return;
    frame++;
    for (var player : Bukkit.getOnlinePlayers()) {
      var inventory = player.getOpenInventory().getTopInventory();
      if (!(inventory.getHolder() instanceof AnimatedMenu menu)) continue;
      if (!plugin.settings().flag(player.getUniqueId(), "animations")) continue;
      int[] slots = menu.decorativeSlots();
      for (int slot : slots) {
        int column = slot % 9;
        int row = slot / 9;
        int rowInset = Math.min(row, inventory.getSize() / 9 - 1 - row);
        int phase = (frame + rowInset + Math.min(column, 8 - column)) % 8;
        inventory.setItem(slot, pane(phase < 2 ? 0 : phase < 4 ? 1 : 2));
      }
      if (menu.pulseSlot() >= 0) {
        ItemStack button = inventory.getItem(menu.pulseSlot());
        if (button != null)
          dev.insanmiy.practiceplugin.ItemMetadata.edit(button, meta -> meta.setEnchantmentGlintOverride(frame % 8 < 4));
      }
    }
  }
}
