package net.brutal.tokens;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.*;
import java.util.stream.Collectors;

public final class BrutalTokens extends JavaPlugin implements Listener, TabCompleter {

    private final Map<UUID, Long> balances = new HashMap<>();
    private final Map<UUID, String> names = new HashMap<>();
    private final Map<UUID, Integer> minutes = new HashMap<>();
    private final Map<String, Long> killCooldowns = new HashMap<>();
    private final Map<Integer, ShopItem> shop = new HashMap<>();
    private File dataFile;
    private boolean dirty;

    private record ShopItem(String id, Material icon, String name, long price, List<String> lore, List<String> commands) {}

    private static final class ShopHolder implements InventoryHolder {
        Inventory inv;
        @Override public Inventory getInventory() { return inv; }
    }

    // ------------------------------------------------------------ lifecycle
    @Override
    public void onEnable() {
        saveDefaultConfig();
        dataFile = new File(getDataFolder(), "data.yml");
        loadData();
        loadShop();
        getServer().getPluginManager().registerEvents(this, this);
        var cmd = getCommand("brutaltokens");
        cmd.setExecutor(this);
        cmd.setTabCompleter(this);
        // playtime tick every minute
        Bukkit.getScheduler().runTaskTimer(this, this::playtimeTick, 1200L, 1200L);
        // autosave every 5 minutes
        Bukkit.getScheduler().runTaskTimer(this, () -> { if (dirty) saveData(); }, 6000L, 6000L);
        getLogger().info("Brutal Tokens enabled: " + shop.size() + " shop items, " + balances.size() + " players.");
    }

    @Override
    public void onDisable() {
        saveData();
    }

    // ------------------------------------------------------------ data
    private void loadData() {
        balances.clear(); names.clear(); minutes.clear();
        if (!dataFile.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(dataFile);
        ConfigurationSection s = y.getConfigurationSection("players");
        if (s == null) return;
        for (String k : s.getKeys(false)) {
            try {
                UUID id = UUID.fromString(k);
                balances.put(id, s.getLong(k + ".tokens"));
                names.put(id, s.getString(k + ".name", "?"));
                minutes.put(id, s.getInt(k + ".minutes"));
            } catch (IllegalArgumentException ignored) {}
        }
    }

    private void saveData() {
        YamlConfiguration y = new YamlConfiguration();
        for (var e : balances.entrySet()) {
            String k = "players." + e.getKey();
            y.set(k + ".name", names.getOrDefault(e.getKey(), "?"));
            y.set(k + ".tokens", e.getValue());
            y.set(k + ".minutes", minutes.getOrDefault(e.getKey(), 0));
        }
        try {
            getDataFolder().mkdirs();
            File tmp = new File(getDataFolder(), "data.yml.tmp");
            y.save(tmp);
            Files.move(tmp.toPath(), dataFile.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            dirty = false;
        } catch (IOException ex) {
            getLogger().severe("Could not save data.yml: " + ex.getMessage());
        }
    }

    private void loadShop() {
        shop.clear();
        File cfg = new File(getDataFolder(), "config.yml");
        try {
            if (cfg.exists() && Files.readString(cfg.toPath()).contains("\t")) {
                getLogger().severe("config.yml contains TAB characters - use spaces! Shop may be empty until fixed.");
            }
        } catch (IOException ignored) {}
        ConfigurationSection items = getConfig().getConfigurationSection("shop.items");
        if (items == null) { getLogger().warning("No shop.items in config.yml"); return; }
        int size = rows() * 9;
        for (String id : items.getKeys(false)) {
            ConfigurationSection s = items.getConfigurationSection(id);
            if (s == null) continue;
            int slot = s.getInt("slot", -1);
            if (slot < 0 || slot >= size - 1) { getLogger().warning("Shop item '" + id + "' has a bad slot (" + slot + "), skipped."); continue; }
            Material m = Material.matchMaterial(s.getString("icon", "paper"));
            if (m == null || !m.isItem()) { getLogger().warning("Shop item '" + id + "' has unknown icon '" + s.getString("icon") + "', using paper."); m = Material.PAPER; }
            shop.put(slot, new ShopItem(id, m, s.getString("name", id), Math.max(0, s.getLong("price")),
                    s.getStringList("lore"), s.getStringList("commands")));
        }
    }

    private int rows() { return Math.max(1, Math.min(6, getConfig().getInt("shop.rows", 4))); }

    long bal(UUID id) { return balances.getOrDefault(id, 0L); }

    void setBal(UUID id, String name, long v) {
        balances.put(id, Math.max(0, v));
        if (name != null) names.put(id, name);
        dirty = true;
    }

    void add(Player p, long amt, String why) {
        if (amt <= 0) return;
        setBal(p.getUniqueId(), p.getName(), bal(p.getUniqueId()) + amt);
        p.sendMessage(msg("&a+" + amt + " token" + (amt == 1 ? "" : "s") + " &7(" + why + ") &8| &7Balance: &6" + bal(p.getUniqueId())));
    }

    // ------------------------------------------------------------ earning
    private void playtimeTick() {
        int every = getConfig().getInt("earn.playtime-minutes", 30);
        long amt = getConfig().getLong("earn.playtime-amount", 1);
        for (Player p : Bukkit.getOnlinePlayers()) {
            UUID id = p.getUniqueId();
            int m = minutes.getOrDefault(id, 0) + 1;
            minutes.put(id, m);
            names.put(id, p.getName());
            balances.putIfAbsent(id, 0L);
            dirty = true;
            if (every > 0 && amt > 0 && m % every == 0) add(p, amt, every + " min played");
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        names.put(id, p.getName());
        if (!balances.containsKey(id)) {
            balances.put(id, 0L);
            dirty = true;
            long gift = getConfig().getLong("earn.first-join-amount", 5);
            if (gift > 0) Bukkit.getScheduler().runTaskLater(this, () -> {
                if (p.isOnline()) { add(p, gift, "welcome gift"); p.sendMessage(msg("&7Type &e/bt &7to open the token shop!")); }
            }, 60L);
        }
    }

    @EventHandler
    public void onKill(PlayerDeathEvent e) {
        Player victim = e.getEntity();
        Player killer = victim.getKiller();
        long amt = getConfig().getLong("earn.kill-amount", 1);
        if (killer == null || killer.equals(victim) || amt <= 0) return;
        if (killer.getAddress() != null && victim.getAddress() != null
                && killer.getAddress().getAddress().equals(victim.getAddress().getAddress())) return; // same IP: no farming alts
        String key = killer.getUniqueId() + ">" + victim.getUniqueId();
        long now = System.currentTimeMillis();
        long cd = getConfig().getLong("earn.kill-cooldown-minutes", 10) * 60_000L;
        Long last = killCooldowns.get(key);
        if (last != null && now - last < cd) return;
        killCooldowns.put(key, now);
        add(killer, amt, "killed " + victim.getName());
    }

    // ------------------------------------------------------------ shop GUI
    private void openShop(Player p) {
        ShopHolder h = new ShopHolder();
        int size = rows() * 9;
        Inventory inv = Bukkit.createInventory(h, size, color(getConfig().getString("shop.title", "&c&lBrutal &6&lToken Shop")));
        h.inv = inv;
        ItemStack filler = icon(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < size; i++) inv.setItem(i, filler);
        long b = bal(p.getUniqueId());
        for (var e : shop.entrySet()) {
            ShopItem it = e.getValue();
            List<String> lore = new ArrayList<>();
            for (String l : it.lore()) lore.add(color(l));
            lore.add("");
            lore.add(color("&7Price: &6" + it.price() + " tokens"));
            lore.add(color(b >= it.price() ? "&aClick to buy!" : "&cYou need " + (it.price() - b) + " more tokens"));
            inv.setItem(e.getKey(), icon(it.icon(), color(it.name()), lore));
        }
        inv.setItem(size - 1, icon(Material.SUNFLOWER, color("&6&lYour Tokens: &e" + b),
                List.of(color("&7Earn tokens by playing,"), color("&7killing players and events."))));
        p.openInventory(inv);
    }

    private static ItemStack icon(Material m, String name, List<String> lore) {
        ItemStack s = new ItemStack(m);
        ItemMeta meta = s.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            meta.setLore(lore);
            meta.addItemFlags(ItemFlag.values());
            s.setItemMeta(meta);
        }
        return s;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof ShopHolder)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (e.getClickedInventory() != e.getView().getTopInventory()) return;
        ShopItem it = shop.get(e.getRawSlot());
        if (it == null) return;
        long b = bal(p.getUniqueId());
        if (b < it.price()) {
            p.sendMessage(msg("&cNot enough tokens! &7You have &6" + b + "&7, need &6" + it.price() + "&7."));
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            return;
        }
        setBal(p.getUniqueId(), p.getName(), b - it.price());
        saveData();
        for (String c : it.commands()) {
            String cmd = c.replace("%player%", p.getName());
            if (cmd.startsWith("/")) cmd = cmd.substring(1);
            try {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
            } catch (Exception ex) {
                getLogger().warning("Shop command failed for " + it.id() + ": " + cmd + " -> " + ex.getMessage());
            }
        }
        getLogger().info(p.getName() + " bought " + it.id() + " for " + it.price() + " tokens.");
        p.sendMessage(msg("&aYou bought " + color(it.name()) + "&a for &6" + it.price() + " tokens&a! &7Balance: &6" + bal(p.getUniqueId())));
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.2f);
        Bukkit.getScheduler().runTask(this, () -> { if (p.isOnline()) openShop(p); });
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof ShopHolder) e.setCancelled(true);
    }

    // ------------------------------------------------------------ commands
    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        boolean admin = s.hasPermission("brutaltokens.admin");
        if (a.length == 0) {
            if (s instanceof Player p) openShop(p);
            else s.sendMessage(msg("&7Console: use /bt balance|give|take|set|top|reload"));
            return true;
        }
        String sub = a[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "shop", "menu" -> { if (s instanceof Player p) openShop(p); }
            case "balance", "bal" -> {
                if (a.length >= 2) {
                    OfflinePlayer t = find(a[1]);
                    if (t == null) { s.sendMessage(msg("&cNever seen player " + a[1])); return true; }
                    s.sendMessage(msg("&e" + nameOf(t) + " &7has &6" + bal(t.getUniqueId()) + " tokens&7."));
                } else if (s instanceof Player p) {
                    s.sendMessage(msg("&7You have &6" + bal(p.getUniqueId()) + " tokens&7."));
                }
            }
            case "pay" -> {
                if (!(s instanceof Player p) || a.length < 3) { s.sendMessage(msg("&7Usage: /bt pay <player> <amount>")); return true; }
                Player t = Bukkit.getPlayerExact(a[1]);
                Long amt = num(a[2]);
                if (t == null || t.equals(p)) { s.sendMessage(msg("&cThat player isn't online.")); return true; }
                if (amt == null || amt <= 0) { s.sendMessage(msg("&cAmount must be a positive number.")); return true; }
                if (bal(p.getUniqueId()) < amt) { s.sendMessage(msg("&cYou don't have that many tokens.")); return true; }
                setBal(p.getUniqueId(), p.getName(), bal(p.getUniqueId()) - amt);
                setBal(t.getUniqueId(), t.getName(), bal(t.getUniqueId()) + amt);
                p.sendMessage(msg("&7You sent &6" + amt + " tokens &7to &e" + t.getName() + "&7."));
                t.sendMessage(msg("&e" + p.getName() + " &7sent you &6" + amt + " tokens&7!"));
            }
            case "top" -> {
                s.sendMessage(color("&6&l--- Top Brutal Tokens ---"));
                var top = balances.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue(), x.getValue())).limit(10).collect(Collectors.toList());
                int i = 1;
                for (var e : top) s.sendMessage(color("&e" + (i++) + ". &f" + names.getOrDefault(e.getKey(), "?") + " &7- &6" + e.getValue()));
            }
            case "give", "take", "set" -> {
                if (!admin) { s.sendMessage(msg("&cNo permission.")); return true; }
                if (a.length < 3) { s.sendMessage(msg("&7Usage: /bt " + sub + " <player|all> <amount>")); return true; }
                Long amt = num(a[2]);
                if (amt == null || amt < 0) { s.sendMessage(msg("&cAmount must be a number.")); return true; }
                List<OfflinePlayer> targets = new ArrayList<>();
                if (a[1].equalsIgnoreCase("all")) targets.addAll(Bukkit.getOnlinePlayers());
                else { OfflinePlayer t = find(a[1]); if (t == null) { s.sendMessage(msg("&cNever seen player " + a[1])); return true; } targets.add(t); }
                for (OfflinePlayer t : targets) {
                    long cur = bal(t.getUniqueId());
                    long nv = sub.equals("give") ? cur + amt : sub.equals("take") ? cur - amt : amt;
                    setBal(t.getUniqueId(), nameOf(t), nv);
                    s.sendMessage(msg("&e" + nameOf(t) + " &7now has &6" + bal(t.getUniqueId()) + " tokens&7."));
                    if (t.getPlayer() != null && sub.equals("give")) t.getPlayer().sendMessage(msg("&aYou received &6" + amt + " tokens&a!"));
                }
                saveData();
            }
            case "reload" -> {
                if (!admin) { s.sendMessage(msg("&cNo permission.")); return true; }
                reloadConfig();
                loadShop();
                s.sendMessage(msg("&aReloaded. " + shop.size() + " shop items."));
            }
            default -> help(s, admin);
        }
        return true;
    }

    private void help(CommandSender s, boolean admin) {
        s.sendMessage(color("&6&l--- Brutal Tokens ---"));
        s.sendMessage(color("&e/bt &7- open the token shop"));
        s.sendMessage(color("&e/bt balance [player] &7- check tokens"));
        s.sendMessage(color("&e/bt pay <player> <amount> &7- send tokens"));
        s.sendMessage(color("&e/bt top &7- richest players"));
        if (admin) {
            s.sendMessage(color("&c/bt give|take|set <player|all> <amount>"));
            s.sendMessage(color("&c/bt reload &7- reload config.yml"));
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String alias, String[] a) {
        List<String> opts = new ArrayList<>();
        if (a.length == 1) {
            opts.addAll(List.of("balance", "pay", "top", "help"));
            if (s.hasPermission("brutaltokens.admin")) opts.addAll(List.of("give", "take", "set", "reload"));
        } else if (a.length == 2 && List.of("balance", "bal", "pay", "give", "take", "set").contains(a[0].toLowerCase(Locale.ROOT))) {
            for (Player p : Bukkit.getOnlinePlayers()) opts.add(p.getName());
            if (!a[0].equalsIgnoreCase("pay") && !a[0].toLowerCase(Locale.ROOT).startsWith("bal")) opts.add("all");
        }
        String last = a[a.length - 1].toLowerCase(Locale.ROOT);
        return opts.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(last)).collect(Collectors.toList());
    }

    // ------------------------------------------------------------ helpers
    private OfflinePlayer find(String name) {
        Player on = Bukkit.getPlayerExact(name);
        if (on != null) return on;
        for (var e : names.entrySet()) if (e.getValue().equalsIgnoreCase(name)) return Bukkit.getOfflinePlayer(e.getKey());
        OfflinePlayer op = Bukkit.getOfflinePlayerIfCached(name);
        return op;
    }

    private String nameOf(OfflinePlayer p) {
        String n = p.getName();
        return n != null ? n : names.getOrDefault(p.getUniqueId(), "?");
    }

    private static Long num(String s) {
        try { return Long.parseLong(s); } catch (NumberFormatException e) { return null; }
    }

    static String color(String s) { return ChatColor.translateAlternateColorCodes('&', s == null ? "" : s); }

    private String msg(String s) { return color(getConfig().getString("messages.prefix", "&8[&c&lBrutal&6&lTokens&8] &r") + s); }
}
