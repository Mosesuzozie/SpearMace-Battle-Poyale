package com.kings.battleroyale.loot;

import com.kings.battleroyale.KingsBattleRoyale;
import com.kings.battleroyale.arena.Arena;
import com.kings.battleroyale.inventory.ItemFactory;
import com.kings.battleroyale.inventory.LootModel.ItemSpec;
import com.kings.battleroyale.inventory.LootRoller;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.*;

/** Places, fills, refills and tracks loot chests for running matches. Everything here runs on the main thread. */
public final class LootChestService {
    private static final class ChestState { String tier; boolean opened; ChestState(String t) { tier = t; } }

    private final KingsBattleRoyale plugin;
    private final Map<UUID, Map<String, ChestState>> byMatch = new HashMap<>();
    private final Map<String, UUID> worldMatch = new HashMap<>();
    private LootConfig cfg;
    private final Random rnd = new Random();

    public LootChestService(KingsBattleRoyale plugin) { this.plugin = plugin; }

    public void reload() {
        cfg = LootConfig.load(plugin.configs().get("loot.yml"));
        for (String p : cfg.problems) plugin.logs().error("LOOT CONFIG: " + p, null);
        plugin.logs().log(com.kings.battleroyale.debug.LogManager.Cat.MATCHES, "Loot config loaded: tiers=" + cfg.tiers.size() + " kitsReady=" + cfg.kitsReady + " problems=" + cfg.problems.size());
    }

    public LootConfig cfg() { return cfg; }

    private static String key(Block b) { return b.getWorld().getName() + ":" + b.getX() + "," + b.getY() + "," + b.getZ(); }

    private LootConfig.Tier pickTier() {
        int total = 0; for (LootConfig.Tier t : cfg.tiers) total += Math.max(0, t.weight());
        if (total <= 0) return null;
        int x = rnd.nextInt(total);
        for (LootConfig.Tier t : cfg.tiers) { x -= Math.max(0, t.weight()); if (x < 0) return t; }
        return cfg.tiers.get(0);
    }

    private List<ItemSpec> rollChest(LootConfig.Tier tier, double multiplier) {
        List<ItemSpec> items = new ArrayList<>();
        int rolls = Math.max(1, (int) Math.floor(multiplier));
        for (int i = 0; i < rolls; i++) items.addAll(LootRoller.rollTable(tier.table(), rnd, cfg.rules.rarityMultipliers(), cfg.rules.conflicts()));
        if (multiplier < 1.0) {
            List<ItemSpec> kept = new ArrayList<>();
            for (ItemSpec s : items) if (rnd.nextDouble() < multiplier) kept.add(s);
            if (kept.isEmpty() && !items.isEmpty()) kept.add(items.get(0));
            items = kept;
        }
        return items.size() > 27 ? items.subList(0, 27) : items;
    }

    private void fill(Block block, LootConfig.Tier tier, double multiplier) {
        if (!(block.getState() instanceof Chest chest)) return;
        Inventory inv = chest.getBlockInventory();
        inv.clear();
        List<Integer> slots = new ArrayList<>();
        for (int i = 0; i < inv.getSize(); i++) slots.add(i);
        Collections.shuffle(slots, rnd);
        int i = 0;
        for (ItemSpec spec : rollChest(tier, multiplier)) {
            if (i >= slots.size()) break;
            try { inv.setItem(slots.get(i++), ItemFactory.build(spec)); }
            catch (IllegalArgumentException e) { plugin.logs().error("Loot item build failed: " + spec, e); }
        }
    }

    /** Place chests at a random subset of the arena's candidate locations. */
    public int place(UUID matchId, Arena arena, double multiplier) {
        World w = arena.bukkitWorld();
        if (w == null || cfg.tiers.isEmpty()) return 0;
        List<Arena.Loc> pool = new ArrayList<>(arena.chests);
        Collections.shuffle(pool, rnd);
        int n = (int) Math.ceil(pool.size() * arena.chestFillPercent / 100.0);
        Map<String, ChestState> map = byMatch.computeIfAbsent(matchId, k -> new HashMap<>());
        worldMatch.put(w.getName(), matchId);
        int placed = 0;
        for (Arena.Loc l : pool.subList(0, Math.min(n, pool.size()))) {
            Location loc = l.in(w);
            Block b = w.getBlockAt(loc);
            plugin.rollback().record(b);
            b.setType(Material.CHEST, false);
            LootConfig.Tier tier = pickTier();
            if (tier == null) continue;
            fill(b, tier, multiplier);
            map.put(key(b), new ChestState(tier.name()));
            placed++;
        }
        plugin.logs().match("Loot generation: match=" + matchId + " arena=" + arena.name + " chests=" + placed + "/" + pool.size());
        return placed;
    }

    /** Add `count` extra chests of a specific tier at random free candidate spots (special-chest event). */
    public List<Block> placeSpecial(UUID matchId, Arena arena, String tierName, int count) {
        List<Block> out = new ArrayList<>();
        World w = arena.bukkitWorld();
        if (w == null) return out;
        LootConfig.Tier tier = cfg.tiers.stream().filter(t -> t.name().equalsIgnoreCase(tierName)).findFirst().orElse(pickTier());
        if (tier == null) return out;
        Map<String, ChestState> map = byMatch.computeIfAbsent(matchId, k -> new HashMap<>());
        List<Arena.Loc> pool = new ArrayList<>(arena.chests);
        Collections.shuffle(pool, rnd);
        for (Arena.Loc l : pool) {
            if (out.size() >= count) break;
            Block b = w.getBlockAt(l.in(w));
            if (map.containsKey(key(b))) continue;
            plugin.rollback().record(b);
            b.setType(Material.CHEST, false);
            fill(b, tier, 1.0);
            map.put(key(b), new ChestState(tier.name()));
            out.add(b);
        }
        return out;
    }

    public void refill(UUID matchId, Arena arena, double multiplier) {
        World w = arena.bukkitWorld();
        Map<String, ChestState> map = byMatch.get(matchId);
        if (w == null || map == null) return;
        for (Map.Entry<String, ChestState> e : map.entrySet()) {
            String[] p = e.getKey().substring(e.getKey().indexOf(':') + 1).split(",");
            Block b = w.getBlockAt(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
            if (b.getType() != Material.CHEST) continue;
            LootConfig.Tier t = cfg.tiers.stream().filter(x -> x.name().equals(e.getValue().tier)).findFirst().orElse(pickTier());
            if (t == null) continue;
            fill(b, t, multiplier);
            e.getValue().opened = false;
        }
    }

    public boolean isLootChest(Block b) {
        UUID m = worldMatch.get(b.getWorld().getName());
        if (m == null) return false;
        Map<String, ChestState> map = byMatch.get(m);
        return map != null && map.containsKey(key(b));
    }

    /** @return tier name if this was the first open since fill (for announcements), otherwise null. */
    public String firstOpenTier(Block b) {
        UUID m = worldMatch.get(b.getWorld().getName());
        Map<String, ChestState> map = m == null ? null : byMatch.get(m);
        ChestState s = map == null ? null : map.get(key(b));
        if (s == null || s.opened) return null;
        s.opened = true;
        return s.tier;
    }

    public int chestCount(UUID matchId) { Map<String, ChestState> m = byMatch.get(matchId); return m == null ? 0 : m.size(); }

    public void cleanup(UUID matchId, World w) {
        byMatch.remove(matchId);
        if (w != null) worldMatch.remove(w.getName());
    }

}
