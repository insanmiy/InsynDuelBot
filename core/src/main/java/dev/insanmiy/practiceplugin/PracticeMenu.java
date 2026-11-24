package dev.insanmiy.practiceplugin;

import dev.insanmiy.practiceplugin.config.Difficulty;
import dev.insanmiy.practiceplugin.config.Kit;
import dev.insanmiy.practiceplugin.model.*;
import java.io.*;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.*;
import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.jetbrains.annotations.NotNull;

final class PracticeMenu implements Listener {
  private static final int MODE_SLOT = 11;
  private static final int KIT_SLOT = 13;
  private static final int DIFFICULTY_SLOT = 15;
  private static final int PREVIEW_SLOT = 19;
  private static final int SETTINGS_SLOT = 21;
  private static final int EDITOR_SLOT = 23;
  private static final int STATS_SLOT = 25;
  private static final int PREVIOUS_PAGE_SLOT = 38;
  private static final int NEXT_PAGE_SLOT = 42;
  private static final int FOOTER_LEFT = 2;
  private static final int FOOTER_CENTER = 4;
  private static final int FOOTER_RIGHT = 6;
  private static final int[] MODE_CARD_SLOTS = {11, 13, 15, 20, 22, 24};

  private enum Screen {
    HOME,
    KITS,
    PREVIEW,
    DIFFICULTIES,
    MODES,
    STATS;

    int size() {
      return switch (this) {
        case HOME -> 45;
        case MODES, STATS -> 36;
        case KITS, PREVIEW, DIFFICULTIES -> 54;
      };
    }

    boolean paginated() {
      return this == KITS || this == DIFFICULTIES;
    }
  }

  private final PracticePlugin plugin;
  private final File favoritesFile;
  private final YamlConfiguration favorites;
  private final Map<UUID, Selection> drafts = new HashMap<>();

  PracticeMenu(PracticePlugin plugin) {
    this.plugin = plugin;
    favoritesFile = new File(plugin.getDataFolder(), "menu-favorites.yml");
    favorites = YamlFiles.load(favoritesFile);
  }

  private static final class View implements AnimatedMenu {
    final UUID owner;
    Selection choice;
    final Screen screen;
    final String previewKit;
    int page;
    List<String> entries;
    final Inventory inventory;
    boolean clickPending;

    View(
        Player player,
        Selection choice,
        Screen screen,
        int page,
        List<String> entries,
        String previewKit) {
      this.owner = player.getUniqueId();
      this.choice = choice;
      this.screen = screen;
      this.page = page;
      this.entries = entries;
      this.previewKit = previewKit;
      String title = titleFor(screen, previewKit == null ? choice.kit() : previewKit);
      this.inventory = TextUI.inventory(this, screen.size(), text(title, NamedTextColor.DARK_GRAY));
    }

    static String titleFor(Screen screen, String kit) {
      return switch (screen) {
        case HOME -> Messages.text("text.practice-menu.practice-setup");
        case KITS -> Messages.text("text.practice-menu.practice-choose-your-kit");
        case PREVIEW -> Messages.text("text.practice-menu.preview") + pretty(kit);
        case DIFFICULTIES -> Messages.text("text.practice-menu.practice-select-difficulty");
        case MODES -> Messages.text("text.practice-menu.practice-select-mode");
        case STATS -> Messages.text("text.practice-menu.practice-your-statistics");
      };
    }

    @Override
    public @NotNull Inventory getInventory() {
      return inventory;
    }

    public int[] decorativeSlots() {
      int footer = inventory.getSize() - 9;
      if (screen == Screen.PREVIEW) {
        return new int[] {footer, footer + 8};
      }
      return new int[] {0, 8, footer, footer + 8};
    }

    public int pulseSlot() {
      return -1;
    }

    int actionRow() {
      return inventory.getSize() - (screen == Screen.HOME ? 18 : 9);
    }
  }

  void open(Player player, Selection choice) {
    show(player, drafts.getOrDefault(player.getUniqueId(), choice), Screen.HOME, 0);
  }

  private Set<String> favorites(Player player) {
    return new LinkedHashSet<>(favorites.getStringList(player.getUniqueId().toString()));
  }

  private void show(
      Player player, Selection selection, Screen screen, int requestedPage) {
    show(player, selection, screen, requestedPage, null);
  }

  private void show(
      Player player, Selection selection, Screen screen, int requestedPage, String previewKit) {
    if (plugin.kits().isEmpty() || plugin.difficulties().isEmpty()) {
      throw new IllegalArgumentException(Messages.text("text.practice-menu.no-valid-kits-or-difficulties-check"));
    }
    Selection choice =
        new Selection(
            plugin.kits().containsKey(selection.kit())
                ? selection.kit()
                : plugin.kits().keySet().iterator().next(),
            plugin.difficulties().containsKey(selection.difficulty())
                ? selection.difficulty()
                : plugin.difficulties().keySet().iterator().next(),
            selection.mode(),
            selection.bestOf());
    drafts.put(player.getUniqueId(), choice);
    Set<String> starred = favorites(player);
    List<String> entries = switch (screen) {
      case DIFFICULTIES -> List.copyOf(plugin.difficulties().keySet());
      case MODES, STATS -> Arrays.stream(PracticeMode.values()).map(PracticeMode::id).toList();
      case KITS, PREVIEW -> plugin.kits().keySet().stream()
          .sorted(Comparator.comparing(name -> !starred.contains(name))).toList();
      case HOME -> List.of();
    };
    int page = MenuPaging.clamp(requestedPage, entries.size());

    boolean canReuse = false;
    View view = null;
    if (player.getOpenInventory().getTopInventory().getHolder() instanceof View currentView) {
      if (currentView.owner.equals(player.getUniqueId())
          && currentView.screen == screen
          && Objects.equals(currentView.previewKit, previewKit)
          && (screen != Screen.PREVIEW || currentView.choice.kit().equals(choice.kit()))) {
        canReuse = true;
        currentView.choice = choice;
        currentView.page = page;
        currentView.entries = entries;
        view = currentView;
      }
    }
    if (!canReuse) {
      view = new View(player, choice, screen, page, entries, previewKit);
    }
    Inventory inventory = view.inventory;
    inventory.clear();

    paintFrame(inventory, view.decorativeSlots(), screen != Screen.PREVIEW);

    Kit selected = plugin.kits().get(previewKit == null ? choice.kit() : previewKit);

    boolean canKitEditor = player.hasPermission("practice.kits.editor")
        || player.hasPermission("practice.admin")
        || player.hasPermission("practice.*");
    if (screen == Screen.HOME) {
      inventory.setItem(
          EDITOR_SLOT,
          icon(
              canKitEditor ? Material.KNOWLEDGE_BOOK : Material.BARRIER,
              Messages.text("text.practice-menu.custom-kit-editor"),
              canKitEditor ? NamedTextColor.WHITE : NamedTextColor.RED,
              false,
              canKitEditor ? Messages.text("text.practice-menu.click-to-create-and-edit-custom") : Messages.text("text.practice-menu.locked-missing-practice-kits-editor")));
    }
    if (screen == Screen.HOME) {
      Difficulty difficulty = plugin.difficulties().get(choice.difficulty());
      inventory.setItem(MODE_SLOT, icon(modeIcon(choice.mode()),
          Messages.text("text.practice-menu.mode") + choice.mode().displayName(), false,
          choice.mode().description(), Messages.text("text.practice-menu.click-to-choose-a-mode")));
      inventory.setItem(KIT_SLOT, icon(selected.icon() == null || selected.icon().isAir()
              ? Material.IRON_SWORD : selected.icon(),
          Messages.text("text.practice-menu.kit") + pretty(choice.kit()), false,
          selected.description(), Messages.text("text.practice-menu.click-to-choose-a-kit")));
      inventory.setItem(DIFFICULTY_SLOT, icon(difficulty.effectiveIcon(),
          Messages.text("text.practice-menu.difficulty") + difficulty.prettyDisplayName(), false,
          difficulty.description(), Messages.text("text.practice-menu.click-to-choose-a-difficulty")));
      inventory.setItem(PREVIEW_SLOT, icon(Material.CHEST, Messages.text("text.practice-menu.preview-your-kit"),
          false, Messages.text("text.practice-menu.click-to-preview")));
      boolean canSettings = player.hasPermission("practice.settings")
          || player.hasPermission("practice.admin") || player.hasPermission("practice.*");
      inventory.setItem(SETTINGS_SLOT, icon(canSettings ? Material.REPEATER : Material.BARRIER,
          Messages.text("text.practice-menu.optional-settings"), canSettings ? NamedTextColor.WHITE : NamedTextColor.RED, false,
          Messages.text("text.practice-menu.match-options-and-bot-abilities"),
          canSettings ? Messages.text("text.practice-menu.click-to-open") : Messages.text("text.practice-menu.locked-missing-practice-settings")));
      boolean canStats = player.hasPermission("practice.stats")
          || player.hasPermission("practice.admin") || player.hasPermission("practice.*");
      inventory.setItem(STATS_SLOT, icon(canStats ? Material.BOOK : Material.BARRIER,
          Messages.text("text.practice-menu.your-progress"), canStats ? NamedTextColor.WHITE : NamedTextColor.RED, false,
          canStats ? Messages.text("text.practice-menu.click-to-view-your-results") : Messages.text("text.practice-menu.locked-missing-practice-stats")));
    }
    else if (screen == Screen.PREVIEW) {
      selected
          .previewItems()
          .forEach(
              (slot, item) -> {
                if (!item.getType().isAir()) {
                  dev.insanmiy.practiceplugin.ItemMetadata.edit(item,
                      meta -> {
                        List<Component> lore =
                            TextUI.lore(meta) == null ? new ArrayList<>() : new ArrayList<>(TextUI.lore(meta));
                        lore.add(
                            text(
                                Messages.text("text.practice-menu.preview-only-identical-for-both-fighters"),
                                NamedTextColor.GRAY));
                        TextUI.lore(meta, lore);
                      });
                  inventory.setItem(slot, item);
                }
              });
      inventory.setItem(
          41,
          icon(
              Material.ARMOR_STAND,
              Messages.text("text.practice-menu.exact-inventory-layout"),
              false,
              Messages.text("text.practice-menu.slots-0-to-35-kit-inventory"),
              Messages.text("text.practice-menu.bottom-armor-and-offhand")));
      inventory.setItem(
          42,
          icon(
              Material.COOKED_BEEF,
              Messages.text("text.practice-menu.food-regeneration"),
              false,
              selected.regeneration() ? Messages.text("text.practice-menu.enabled-vanilla-saturation-healing") : Messages.text("text.practice-menu.disabled-for-this-kit")));
      inventory.setItem(
          43, icon(Material.RED_DYE, selected.health() + Messages.text("text.practice-menu.hp-each"), false));
    } else {
      int from = page * MenuPaging.PAGE_SIZE;
      for (int index = 0; index < MenuPaging.PAGE_SIZE && from + index < entries.size(); index++) {
        String name = entries.get(from + index);
        ItemStack card;
        if (screen == Screen.KITS) {
          Kit kit = plugin.kits().get(name);
          Material mat = kit != null && kit.icon() != null && kit.icon() != Material.AIR ? kit.icon() : Material.IRON_SWORD;
          card =
              icon(
                  mat,
                  (starred.contains(name) ? "* " : "") + pretty(name),
                  choice.kit().equals(name),
                  kit != null ? kit.description() : "",
                  "",
                  kit != null ? (kit.health() + Messages.text("text.practice-menu.hp-regen") + (kit.regeneration() ? Messages.text("text.practice-menu.enabled") : Messages.text("text.practice-menu.disabled"))) : "",
                  choice.kit().equals(name) ? Messages.text("text.practice-menu.selected-click-to-keep-this-kit") : Messages.text("text.practice-menu.click-to-use-this-kit"),
                  Messages.text("text.practice-menu.right-click-preview-shift-click-favorite"));
        } else if (screen == Screen.DIFFICULTIES) {
          var d = plugin.difficulties().get(name);
          Material mat = d != null ? d.effectiveIcon() : Material.IRON_SWORD;
          String dispName = d != null ? d.prettyDisplayName() : pretty(name);
          List<String> lore = new ArrayList<>();
          if (d != null && d.description() != null && !d.description().isBlank()) {
            lore.add(d.description());
            lore.add("");
          }
          if (d != null) {
            lore.add(!d.attacksEnabled() ? Messages.text("text.practice-menu.target-practice-this-bot-does-not")
                : d.decisionTicks() >= 6 ? Messages.text("text.practice-menu.slower-reactions-for-learning-the-basics")
                : d.decisionTicks() >= 3 ? Messages.text("text.practice-menu.steady-reactions-for-regular-practice")
                : Messages.text("text.practice-menu.fast-reactions-for-a-tougher-challenge"));
          }
          if (plugin.settings().hasBotOverrides(player.getUniqueId())) {
            lore.add(Messages.text("text.practice-menu.your-custom-bot-settings-also-apply"));
          }
          lore.add("");
          lore.add(choice.difficulty().equals(name) ? Messages.text("text.practice-menu.selected") : Messages.text("text.practice-menu.click-to-select"));
          card =
              icon(
                  mat,
                  dispName,
                  choice.difficulty().equals(name),
                  lore.toArray(String[]::new));
        } else if (screen == Screen.MODES) {
          PracticeMode mode = PracticeMode.parse(name);
          boolean selectedMode = choice.mode() == mode;
          card =
              icon(
                  modeIcon(mode),
                  mode.displayName(),
                  selectedMode,
                  mode.description(),
                  modeDetails(mode, choice.bestOf()),
                  selectedMode ? Messages.text("text.practice-menu.selected") : Messages.text("text.practice-menu.click-to-select"));
        } else {
          PracticeMode mode = PracticeMode.parse(name);
          card =
              icon(
                  modeIcon(mode),
                  mode.displayName(),
                  false,
                  plugin
                      .progress()
                      .summary(player.getUniqueId(), mode)
                      .split(" \\| "));
        }
        inventory.setItem(entrySlot(screen, index), card);
      }
    }

    if (screen.paginated()) {
      if (page > 0) {
        inventory.setItem(PREVIOUS_PAGE_SLOT, icon(Material.ARROW, Messages.text("text.practice-menu.previous-page"), false));
      }
      int totalPages = Math.max(1, MenuPaging.pages(entries.size()));
      inventory.setItem(
          40,
          icon(
              Material.PAPER,
              Messages.text("text.practice-menu.page") + (page + 1) + Messages.text("text.practice-menu.of") + totalPages,
              false,
              entries.size() + Messages.text("text.practice-menu.total-entries")));
      if (page + 1 < totalPages) {
        inventory.setItem(NEXT_PAGE_SLOT, icon(Material.ARROW, Messages.text("text.practice-menu.next-page"), false));
      }
    }

    int footer = view.actionRow();

    if (screen != Screen.HOME) {
      String backLabel = previewKit == null
          ? "text.practice-menu.back-to-practice-setup" : "text.practice-menu.back-to-kit-list";
      inventory.setItem(footer + FOOTER_LEFT, icon(Material.ARROW, Messages.text(backLabel), false));
    }

    if ((screen == Screen.HOME || screen == Screen.MODES)
        && hasSeriesLength(choice)) {
      inventory.setItem(
          footer + (screen == Screen.HOME ? FOOTER_LEFT : FOOTER_CENTER),
          icon(
              Material.COMPARATOR,
              Messages.text("text.practice-menu.match-length-best-of") + choice.bestOf(),
              false,
              Messages.text("text.practice-menu.first-to-2") + (choice.bestOf() / 2 + 1) + Messages.text("text.practice-menu.round-wins"),
              "",
              Messages.text("text.practice-menu.left-click-2-rounds"),
              Messages.text("text.practice-menu.right-click-reduce-by-2-rounds")));
    }

    if (screen == Screen.HOME) {
      inventory.setItem(footer + FOOTER_CENTER, startButton(player, choice));
    } else if (previewKit != null) {
      inventory.setItem(footer + FOOTER_CENTER, icon(Material.LIME_CONCRETE,
          Messages.text("text.practice-menu.use-preview-kit"), true));
    }
    inventory.setItem(footer + FOOTER_RIGHT, icon(Material.BARRIER, Messages.text("text.practice-menu.close"), false));

    if (!canReuse) {
      player.openInventory(inventory);
    }
  }

  private ItemStack startButton(Player player, Selection choice) {
    boolean canStart = player.hasPermission("practice.start")
        || player.hasPermission("practice.admin")
        || player.hasPermission("practice.*");
    boolean arenaAvailable = plugin.hasConfiguredArena();
    List<String> startLore = new ArrayList<>();
    if (!canStart) {
      startLore.add(Messages.text("text.practice-menu.locked-missing-practice-start"));
    } else if (!arenaAvailable) {
      startLore.add(Messages.text("text.practice-menu.no-arena-configured-on-this-server"));
      startLore.add(Messages.text("text.practice-menu.ask-an-admin-to-configure-spawns"));
      startLore.add(Messages.text("text.practice-menu.practice-arena-setplayer-setbot"));
    } else {
      startLore.add(Messages.text("text.practice-menu.kit") + pretty(choice.kit()));
      startLore.add(Messages.text("text.practice-menu.difficulty") + plugin.difficulties().get(choice.difficulty()).prettyDisplayName());
      startLore.add(Messages.text("text.practice-menu.mode") + choice.mode().displayName());
      if (hasSeriesLength(choice)) {
        startLore.add(Messages.text("text.practice-menu.first-to-2") + (choice.bestOf() / 2 + 1) + Messages.text("text.practice-menu.round-wins"));
      }
      if (plugin.settings().hasBotOverrides(player.getUniqueId())) {
        startLore.add("");
        startLore.add(Messages.text("text.practice-menu.custom-bot-tuning-active"));
      }
      startLore.add("");
      startLore.add(Messages.text("text.practice-menu.click-to-launch-practice"));
    }

    boolean enabled = canStart && arenaAvailable;
    String label = enabled ? "text.practice-menu.start-practice"
        : canStart ? "text.practice-menu.no-arena-configured" : "text.practice-menu.start-practice-locked";
    return icon(enabled ? Material.LIME_CONCRETE : Material.RED_CONCRETE, Messages.text(label),
        enabled ? NamedTextColor.WHITE : NamedTextColor.RED, enabled, startLore.toArray(String[]::new));
  }

  private static boolean hasSeriesLength(Selection choice) {
    return choice.mode() == PracticeMode.MATCH || choice.mode().isOutnumbered();
  }

  private static Material modeIcon(PracticeMode mode) {
    return switch (mode) {
      case MATCH -> Material.GOLDEN_SWORD;
      case DUEL -> Material.IRON_SWORD;
      case SPARRING -> Material.CROSSBOW;
      case ENDLESS -> Material.CLOCK;
      case V2_1 -> Material.DIAMOND_SWORD;
      case V3_1 -> Material.NETHERITE_SWORD;
    };
  }

  private static String modeDetails(PracticeMode mode, int bestOf) {
    String series = Messages.text("text.practice-menu.best-of") + bestOf;
    return switch (mode) {
      case MATCH -> series + Messages.text("text.practice-menu.first-to")
          + (bestOf / 2 + 1) + Messages.text("text.practice-menu.wins");
      case DUEL -> Messages.text("text.practice-menu.single-1v1-duel-to-knockout");
      case SPARRING -> Messages.text("text.practice-menu.sparring-reset-setting");
      case ENDLESS -> Messages.text("text.practice-menu.continuous-rounds-with-score-tracking");
      case V2_1 -> series + Messages.text("text.practice-menu.2-bots-vs-1-player");
      case V3_1 -> series + Messages.text("text.practice-menu.3-bots-vs-1-player");
    };
  }

  private static int entrySlot(Screen screen, int index) {
    return screen == Screen.MODES || screen == Screen.STATS ? MODE_CARD_SLOTS[index] : MenuPaging.slot(index);
  }

  private static int entryIndex(Screen screen, int slot) {
    if (screen == Screen.MODES || screen == Screen.STATS) {
      for (int index = 0; index < MODE_CARD_SLOTS.length; index++) {
        if (MODE_CARD_SLOTS[index] == slot) return index;
      }
      return -1;
    }
    return MenuPaging.index(slot);
  }

  static void paintFrame(Inventory inventory, int[] accentSlots, boolean frameContent) {
    ItemStack frame = pane(Material.GRAY_STAINED_GLASS_PANE);
    int footer = inventory.getSize() - 9;
    for (int slot = footer; slot < inventory.getSize(); slot++) inventory.setItem(slot, frame);
    if (frameContent) {
      for (int column = 0; column < 9; column++) inventory.setItem(column, frame);
      for (int row = 9; row < footer; row += 9) {
        inventory.setItem(row, frame);
        inventory.setItem(row + 8, frame);
      }
    }
    ItemStack accent = pane(Material.CYAN_STAINED_GLASS_PANE);
    for (int slot : accentSlots) inventory.setItem(slot, accent);
  }

  private static ItemStack pane(Material material) {
    ItemStack pane = new ItemStack(material);
    ItemMetadata.edit(pane, meta -> meta.setHideTooltip(true));
    return pane;
  }

  private static String pretty(String value) {
    return Messages.displayName(value);
  }

  private static Component text(String value, NamedTextColor color) {
    return Messages.component(value, color).decoration(TextDecoration.ITALIC, false);
  }

  private static ItemStack icon(
      Material type, String name, boolean selected, String... lore) {
    return icon(type, name, NamedTextColor.WHITE, selected, lore);
  }

  private static ItemStack icon(
      Material type, String name, NamedTextColor color, boolean selected, String... lore) {
    ItemStack item = new ItemStack(type);
    dev.insanmiy.practiceplugin.ItemMetadata.edit(item,
        meta -> {
          TextUI.name(meta, text(name, color));
          List<Component> lines = new ArrayList<>();
          for (String raw : lore) {
            if (raw == null || raw.isBlank()) {
              lines.add(Component.empty());
              continue;
            }
            StringBuilder line = new StringBuilder();
            for (String word : raw.split(" ")) {
              if (!line.isEmpty() && line.length() + word.length() + 1 > 38) {
                lines.add(text(line.toString(), NamedTextColor.GRAY));
                line.setLength(0);
              }
              if (!line.isEmpty()) {
                line.append(' ');
              }
              line.append(word);
            }
            lines.add(text(line.toString(), NamedTextColor.GRAY));
          }
          TextUI.lore(meta, lines);
          meta.setEnchantmentGlintOverride(selected);
          meta.addItemFlags(
              ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS, ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
        });
    return item;
  }

  @EventHandler
  public void click(InventoryClickEvent event) {
    if (!(event.getView().getTopInventory().getHolder() instanceof View view)) {
      return;
    }
    event.setCancelled(true);
    if (!(event.getWhoClicked() instanceof Player player)
        || !view.owner.equals(player.getUniqueId())) {
      return;
    }
    int slot = event.getRawSlot();
    if (slot < 0 || slot >= view.inventory.getSize()) {
      return;
    }
    boolean right = event.isRightClick(), shift = event.isShiftClick();
    ItemStack clicked = event.getCurrentItem();
    if ((!event.isLeftClick() && !right) || view.clickPending || clicked == null
        || (clicked.hasItemMeta() && clicked.getItemMeta().isHideTooltip())) return;
    view.clickPending = true;
    Bukkit.getScheduler()
        .runTask(
            plugin,
            () -> {
              try {
                if (!player.isOnline()
                    || player.getOpenInventory().getTopInventory().getHolder() != view) {
                  return;
                }
                if (plugin.sessionFor(player) != null
                    || (!(player.hasPermission("practice.use") && player.hasPermission("practice.menu"))
                        && !player.hasPermission("practice.admin")
                        && !player.hasPermission("practice.*"))) {
                  player.closeInventory();
                  return;
                }
                Selection choice = view.choice;
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, .35f, 1.1f);

                // Setup Actions
                if (view.screen == Screen.HOME && slot == EDITOR_SLOT) {
                  if (!player.hasPermission("practice.kits.editor")
                      && !player.hasPermission("practice.admin")
                      && !player.hasPermission("practice.*")) {
                    throw new IllegalArgumentException(Messages.text("text.practice-menu.missing-permission-practice-kits-editor"));
                  }
                  Bukkit.dispatchCommand(player, "practice kit editor");
                  return;
                }
                if (view.screen == Screen.HOME) {
                  switch (slot) {
                    case KIT_SLOT -> show(player, choice, Screen.KITS, 0);
                    case DIFFICULTY_SLOT -> show(player, choice, Screen.DIFFICULTIES, 0);
                    case MODE_SLOT -> show(player, choice, Screen.MODES, 0);
                    case PREVIEW_SLOT -> show(player, choice, Screen.PREVIEW, 0);
                    case SETTINGS_SLOT -> plugin.openSettings(player);
                    case STATS_SLOT -> {
                      if (!player.hasPermission("practice.stats")
                          && !player.hasPermission("practice.admin")
                          && !player.hasPermission("practice.*")) {
                        throw new IllegalArgumentException(Messages.text("text.practice-menu.missing-permission-practice-stats"));
                      }
                      show(player, choice, Screen.STATS, 0);
                    }
                    default -> {}
                  }
                }

                // Middle area selections (kits, difficulties, modes)
                int index = entryIndex(view.screen, slot);
                if (view.screen != Screen.PREVIEW && view.screen != Screen.HOME
                    && index >= 0
                    && view.page * MenuPaging.PAGE_SIZE + index < view.entries.size()) {
                  String name = view.entries.get(view.page * MenuPaging.PAGE_SIZE + index);
                  if (view.screen == Screen.KITS) {
                    if (!plugin.kits().containsKey(name)) {
                      show(player, choice, Screen.KITS, view.page);
                      return;
                    }
                    if (shift) {
                      Set<String> starred = favorites(player);
                      if (!starred.remove(name)) {
                        starred.add(name);
                      }
                      String key = player.getUniqueId().toString();
                      Object previous = favorites.get(key);
                      favorites.set(key, new ArrayList<>(starred));
                      try {
                        YamlFiles.write(favoritesFile.toPath(), favorites);
                      } catch (IOException failure) {
                        favorites.set(key, previous);
                        throw failure;
                      }
                      show(player, choice, Screen.KITS, view.page);
                    } else if (right) {
                      show(player, choice, Screen.PREVIEW, view.page, name);
                    } else {
                      show(
                          player,
                          new Selection(name, choice.difficulty(), choice.mode(), choice.bestOf()),
                          Screen.HOME,
                          0);
                    }
                  } else if (view.screen == Screen.DIFFICULTIES) {
                    show(
                        player,
                        new Selection(choice.kit(), name, choice.mode(), choice.bestOf()),
                        Screen.HOME,
                        0);
                  } else if (view.screen == Screen.MODES) {
                    PracticeMode chosenMode = PracticeMode.parse(name);
                    int bestOf = (chosenMode == PracticeMode.MATCH || chosenMode.isOutnumbered())
                        ? Math.max(3, choice.bestOf() % 2 == 0 ? choice.bestOf() + 1 : choice.bestOf())
                        : choice.bestOf();
                    show(
                        player,
                        new Selection(
                            choice.kit(),
                            choice.difficulty(),
                            chosenMode,
                            bestOf),
                        Screen.HOME,
                        0);
                  }
                  return;
                }

                if (view.screen.paginated()) {
                  if (slot == PREVIOUS_PAGE_SLOT && view.page > 0) {
                    show(player, choice, view.screen, view.page - 1);
                  } else if (slot == NEXT_PAGE_SLOT && view.page + 1 < MenuPaging.pages(view.entries.size())) {
                    show(player, choice, view.screen, view.page + 1);
                  }
                }
                clickFooter(player, view, slot - view.actionRow(), right);
              } catch (IllegalArgumentException e) {
                Messages.sendChatError(player, e.getMessage());
              } catch (IOException e) {
                plugin.messages().send(player, "general.menu-favorites-save-error");
                plugin.getLogger().warning(e.toString());
              } finally {
                view.clickPending = false;
              }
            });
  }

  private void clickFooter(Player player, View view, int column, boolean right) {
    Selection choice = view.choice;
    if (column == FOOTER_RIGHT) {
      player.closeInventory();
    } else if (column == FOOTER_LEFT && view.screen != Screen.HOME) {
      show(player, choice, view.previewKit == null ? Screen.HOME : Screen.KITS, view.page);
    } else if ((column == FOOTER_LEFT && view.screen == Screen.HOME)
        || (column == FOOTER_CENTER && view.screen == Screen.MODES)) {
      if (!hasSeriesLength(choice)) return;
      int nextBestOf = Math.clamp(choice.bestOf() + (right ? -2 : 2), 3, 99);
      show(player, new Selection(choice.kit(), choice.difficulty(), choice.mode(), nextBestOf),
          view.screen, view.page);
    } else if (column == FOOTER_CENTER && view.previewKit != null) {
      if (plugin.kits().containsKey(view.previewKit)) {
        show(player, new Selection(view.previewKit, choice.difficulty(), choice.mode(), choice.bestOf()),
            Screen.HOME, 0);
      } else {
        show(player, choice, Screen.KITS, view.page);
      }
    } else if (column == FOOTER_CENTER && view.screen == Screen.HOME) {
      if (!player.hasPermission("practice.start")
          && !player.hasPermission("practice.admin")
          && !player.hasPermission("practice.*")) {
        throw new IllegalArgumentException(Messages.text("text.practice-menu.missing-permission-practice-start"));
      }
      if (plugin.hasConfiguredArena()) {
        player.closeInventory();
        plugin.startFromMenu(player, choice);
      }
    }
  }

  @EventHandler
  public void drag(InventoryDragEvent event) {
    if (event.getView().getTopInventory().getHolder() instanceof View) {
      event.setCancelled(true);
    }
  }

  Selection draft(UUID id) {
    return drafts.get(id);
  }

  void cleanup(UUID id) {
    drafts.remove(id);
  }

  void closeAll() {
    for (Player player : Bukkit.getOnlinePlayers()) {
      if (player.getOpenInventory().getTopInventory().getHolder() instanceof View) {
        player.closeInventory();
      }
    }
    drafts.clear();
  }
}
