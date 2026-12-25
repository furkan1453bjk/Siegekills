package de.siegekills;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.minecart.ExplosiveMinecart;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.ExplosionPrimeEvent;
import org.bukkit.event.inventory.BrewEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionType;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class ChestManager implements Listener {

    public enum Kind {
        HEAL("Heal 2", Material.SPLASH_POTION, PotionType.STRONG_HEALING),
        SPEED("Speed 2", Material.POTION, PotionType.STRONG_SWIFTNESS),
        STRENGTH("Strength 2", Material.POTION, PotionType.STRONG_STRENGTH),
        TNTMINECART("TNT-Minecarts", Material.TNT_MINECART, null),
        XP("XP-Flaschen", Material.EXPERIENCE_BOTTLE, null),
        RAILS("Rails", Material.RAIL, null),
        COBBLESTONE("Cobblestone", Material.COBBLESTONE, null);

        final String title;
        final Material material;
        final PotionType potion;

        Kind(String title, Material material, PotionType potion) {
            this.title = title;
            this.material = material;
            this.potion = potion;
        }

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }

        static Kind parse(String text) {
            for (Kind kind : values()) {
                if (kind.name().equalsIgnoreCase(text)) return kind;
            }
            return null;
        }

        ItemStack createItem() {
            ItemStack item = new ItemStack(material);
            if (potion != null) {
                PotionMeta meta = (PotionMeta) item.getItemMeta();
                meta.setBasePotionType(potion);
                item.setItemMeta(meta);
            }
            return item;
        }
    }

    private record Pos(String world, int x, int y, int z) {
        static Pos of(Block b) {
            return new Pos(b.getWorld().getName(), b.getX(), b.getY(), b.getZ());
        }
    }

    private static final BlockFace[] SIDES = {
            BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST};

    private final SiegeKills plugin;
    private final NamespacedKey key;
    private final File file;
    private final Map<Pos, Kind> chests = new LinkedHashMap<>();
    private long nextRestock;

    public ChestManager(SiegeKills plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "restock_kind");
        this.file = new File(plugin.getDataFolder(), "chests.yml");
        load();
        scheduleNext();
    }

    private void scheduleNext() {
        long minutes = Math.max(1, plugin.getConfig().getLong("chests.restock-minutes", 10));
        nextRestock = System.currentTimeMillis() + minutes * 60_000L;
    }

    public void tick() {
        if (System.currentTimeMillis() < nextRestock) return;
        scheduleNext();
        boolean changed = false;
        for (Map.Entry<Pos, Kind> entry : new ArrayList<>(chests.entrySet())) {
            Pos pos = entry.getKey();
            World world = Bukkit.getWorld(pos.world());
            if (world == null) continue;
            if (!restock(world.getBlockAt(pos.x(), pos.y(), pos.z()), entry.getValue())) {
                chests.remove(pos);
                changed = true;
            }
        }
        if (changed) save();
        if (!chests.isEmpty()) {
            Bukkit.broadcastMessage(SiegeKills.PREFIX + "§aAlle Ressourcen-Chests wurden aufgefüllt!");
        }
    }

    private boolean restock(Block block, Kind kind) {
        if (!(block.getState() instanceof Chest chest)) return false;
        Inventory inventory = chest.getBlockInventory();
        inventory.clear();
        int amount = plugin.getConfig().getInt("chests.amounts." + kind.id(), 9);
        for (int i = 0; i < amount; i++) {
            if (!inventory.addItem(kind.createItem()).isEmpty()) break;
        }
        return true;
    }

    public void showResources(CommandSender sender) {
        long seconds = Math.max(0, (nextRestock - System.currentTimeMillis()) / 1000);
        sender.sendMessage(SiegeKills.PREFIX + "Nächster Restock in §a"
                + seconds / 60 + "m " + seconds % 60 + "s");
        if (chests.isEmpty()) {
            sender.sendMessage("§7Es wurden noch keine Chests platziert.");
        }
        chests.forEach((pos, kind) -> sender.sendMessage("§8- §e" + kind.title + " §7bei §f"
                + pos.x() + " " + pos.y() + " " + pos.z() + " §7(" + pos.world() + ")"));
    }

    public ItemStack createChestItem(Kind kind) {
        ItemStack item = new ItemStack(Material.CHEST);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName("§6Restock-Chest: §e" + kind.title);
        meta.setLore(List.of("§7Füllt sich automatisch alle "
                + plugin.getConfig().getLong("chests.restock-minutes", 10) + " Minuten."));
        meta.getPersistentDataContainer().set(key, PersistentDataType.STRING, kind.name());
        item.setItemMeta(meta);
        return item;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        Block block = event.getBlockPlaced();
        if (block.getType() != Material.CHEST) return;

        ItemMeta meta = event.getItemInHand().getItemMeta();
        String id = meta == null ? null
                : meta.getPersistentDataContainer().get(key, PersistentDataType.STRING);
        Kind kind = id == null ? null : Kind.parse(id);

        // Doppelchests mit Restock-Chests verhindern
        for (BlockFace side : SIDES) {
            Block neighbour = block.getRelative(side);
            if (neighbour.getType() == Material.CHEST
                    && (kind != null || chests.containsKey(Pos.of(neighbour)))) {
                event.setCancelled(true);
                event.getPlayer().sendMessage(SiegeKills.PREFIX
                        + "§cRestock-Chests dürfen nicht direkt neben anderen Chests stehen.");
                return;
            }
        }
        if (kind == null) return;
        if (!event.getPlayer().hasPermission(SiegeKills.ADMIN)) {
            event.setCancelled(true);
            return;
        }
        chests.put(Pos.of(block), kind);
        save();
        Bukkit.getScheduler().runTask(plugin, () -> {
            restock(block, kind);
        });
        event.getPlayer().sendMessage(SiegeKills.PREFIX + "§a" + kind.title + "-Chest platziert.");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Pos pos = Pos.of(event.getBlock());
        if (!chests.containsKey(pos)) return;
        if (!event.getPlayer().hasPermission(SiegeKills.ADMIN)) {
            event.setCancelled(true);
            return;
        }
        if (event.getBlock().getState() instanceof Chest chest) chest.getBlockInventory().clear();
        event.setDropItems(false);
        chests.remove(pos);
        save();
        event.getPlayer().sendMessage(SiegeKills.PREFIX + "Restock-Chest entfernt.");
    }

    @EventHandler(ignoreCancelled = true)
    public void onHopper(InventoryMoveItemEvent event) {
        if (isRestockChest(event.getSource()) || isRestockChest(event.getDestination())) {
            event.setCancelled(true);
        }
    }

    private boolean isRestockChest(Inventory inventory) {
        Location location = inventory.getLocation();
        return location != null && location.getWorld() != null
                && chests.containsKey(Pos.of(location.getBlock()));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        event.blockList().removeIf(b -> chests.containsKey(Pos.of(b)));
    }

    private boolean tooLow(int y) {
        return y <= plugin.getConfig().getInt("tnt-minecart.min-y", 150);
    }

    /** Nur beim Platzieren auf einer Schiene unterhalb der Mindesthöhe blockieren. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onCartPlace(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || block == null) return;
        if (event.getItem() == null || event.getItem().getType() != Material.TNT_MINECART) return;
        if (!Tag.RAILS.isTagged(block.getType()) || !tooLow(block.getY())) return;
        event.setUseItemInHand(Event.Result.DENY);
        event.setCancelled(true);
        event.getPlayer().sendMessage(SiegeKills.PREFIX + "§cTNT-Minecarts können nur über Y "
                + plugin.getConfig().getInt("tnt-minecart.min-y", 150) + " platziert werden.");
    }

    @EventHandler(ignoreCancelled = true)
    public void onDispense(BlockDispenseEvent event) {
        if (event.getItem().getType() == Material.TNT_MINECART && tooLow(event.getBlock().getY())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        event.blockList().removeIf(b -> chests.containsKey(Pos.of(b)));
    }

    @EventHandler(ignoreCancelled = true)
    public void onCartDamage(EntityDamageByEntityEvent event) {
        if (event.getEntity() instanceof ExplosiveMinecart cart) {
            cart.setFuseTicks(Math.max(cart.getFuseTicks(), 80));
        }
    }

    private boolean onlyFromChests() {
        return plugin.getConfig().getBoolean("chests.only-from-chests");
    }

    @EventHandler
    public void onCraft(PrepareItemCraftEvent event) {
        ItemStack result = event.getInventory().getResult();
        if (onlyFromChests() && result != null && result.getType() == Material.TNT_MINECART) {
            event.getInventory().setResult(null);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCrafter(CrafterCraftEvent event) {
        if (onlyFromChests() && event.getResult().getType() == Material.TNT_MINECART) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBrew(BrewEvent event) {
        if (!onlyFromChests()) return;
        for (ItemStack item : event.getResults()) {
            if (item == null || !(item.getItemMeta() instanceof PotionMeta meta)) continue;
            for (Kind kind : Kind.values()) {
                if (kind.potion != null && kind.potion == meta.getBasePotionType()) {
                    event.setCancelled(true);
                    return;
                }
            }
        }
    }

    public void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        int i = 0;
        for (Map.Entry<Pos, Kind> entry : chests.entrySet()) {
            String path = "chests." + i++ + ".";
            yaml.set(path + "world", entry.getKey().world());
            yaml.set(path + "x", entry.getKey().x());
            yaml.set(path + "y", entry.getKey().y());
            yaml.set(path + "z", entry.getKey().z());
            yaml.set(path + "kind", entry.getValue().name());
        }
        try {
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().severe("chests.yml konnte nicht gespeichert werden: " + e.getMessage());
        }
    }

    private void load() {
        ConfigurationSection root = YamlConfiguration.loadConfiguration(file)
                .getConfigurationSection("chests");
        if (root == null) return;
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            if (s == null) continue;
            Kind kind = Kind.parse(s.getString("kind", ""));
            if (kind == null) continue;
            chests.put(new Pos(s.getString("world"), s.getInt("x"), s.getInt("y"), s.getInt("z")), kind);
        }
    }
}
