package com.kings.battleroyale.loot;

import com.kings.battleroyale.inventory.ItemFactory;
import com.kings.battleroyale.inventory.KitGenerator;
import com.kings.battleroyale.inventory.LootModel.*;
import com.kings.battleroyale.inventory.Rarity;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.*;

/** Parses loot.yml into the Bukkit-free model, validating every material and enchantment against this server. */
public final class LootConfig {
    public record Tier(String name, int weight, LootTable table) {}

    public final List<String> problems = new ArrayList<>();
    public KitRules rules;
    public LootTable kitTable;
    public KitGenerator kitGenerator;
    public final List<Tier> tiers = new ArrayList<>();
    public final Set<String> announceTiers = new HashSet<>();
    public boolean kitsReady;

    public static LootConfig load(YamlConfiguration y) {
        LootConfig c = new LootConfig();
        c.parse(y);
        return c;
    }

    private void parse(YamlConfiguration y) {
        Map<Rarity, Double> mult = new EnumMap<>(Rarity.class);
        for (Rarity r : Rarity.values()) mult.put(r, y.getDouble("rarity-multipliers." + r.name(), 1.0));

        List<String> spears = new ArrayList<>();
        for (String m : y.getStringList("kit-rules.spear.materials")) {
            String why = ItemFactory.checkMaterial(m);
            if (why == null) spears.add(m.toUpperCase(Locale.ROOT)); else problems.add("loot.yml kit-rules.spear.materials: " + why);
        }
        int minL = y.getInt("kit-rules.spear.lunge.min", 3), maxL = y.getInt("kit-rules.spear.lunge.max", 3);
        if (minL < 3) { problems.add("loot.yml: spear lunge.min must be >= 3 (Lunge III is the guaranteed minimum); using 3"); minL = 3; }
        if (maxL < minL) { problems.add("loot.yml: spear lunge.max < min; using min"); maxL = minL; }
        boolean lungeOk = ItemFactory.enchantment(KitGenerator.LUNGE) != null;
        if (!lungeOk) problems.add("loot.yml: enchantment 'lunge' does not exist on this server -> kits cannot be built (needs Minecraft 1.21.11+)");
        String mace = y.getString("kit-rules.mace.material", "MACE").toUpperCase(Locale.ROOT);
        String maceWhy = ItemFactory.checkMaterial(mace);
        if (maceWhy != null) problems.add("loot.yml kit-rules.mace.material: " + maceWhy);
        if (spears.isEmpty()) problems.add("loot.yml: no usable spear material configured -> kits cannot be built");

        List<Set<String>> conflicts = new ArrayList<>();
        for (List<?> g : y.getList("kit-rules.conflicts", List.of()).stream().filter(o -> o instanceof List).map(o -> (List<?>) o).toList()) {
            Set<String> s = new HashSet<>(); for (Object o : g) s.add(String.valueOf(o).toLowerCase(Locale.ROOT)); conflicts.add(s);
        }
        Map<String, Integer> minCat = new HashMap<>();
        ConfigurationSection mc = y.getConfigurationSection("kit-rules.min-category");
        if (mc != null) for (String k : mc.getKeys(false)) minCat.put(k, mc.getInt(k));

        rules = new KitRules(spears.isEmpty() ? List.of("IRON_SPEAR") : spears, minL, maxL,
                enchants(y.getConfigurationSection("kit-rules.spear.extra-enchants"), "kit-rules.spear.extra-enchants"),
                mace, enchants(y.getConfigurationSection("kit-rules.mace.enchants"), "kit-rules.mace.enchants"),
                conflicts, minCat, mult, Math.max(1, y.getInt("kit-rules.max-rerolls", 25)));
        kitTable = table("kit", y.getConfigurationSection("kit-table"), "kit-table");
        kitGenerator = new KitGenerator(rules, kitTable);
        kitsReady = lungeOk && !spears.isEmpty() && maceWhy == null;

        for (Map<?, ?> m : y.getMapList("chest-tiers")) {
            String name = String.valueOf(m.get("name")).toUpperCase(Locale.ROOT);
            int weight = m.get("weight") instanceof Number n ? n.intValue() : 1;
            String tn = String.valueOf(m.get("table"));
            LootTable t = table(tn, y.getConfigurationSection("chest-tables." + tn), "chest-tables." + tn);
            tiers.add(new Tier(name, weight, t));
        }
        if (tiers.isEmpty()) problems.add("loot.yml: no chest-tiers defined; loot chests will be empty");
        for (String s : y.getStringList("announce-tiers")) announceTiers.add(s.toUpperCase(Locale.ROOT));
    }

    private List<EnchantRoll> enchants(ConfigurationSection s, String path) {
        List<EnchantRoll> out = new ArrayList<>();
        if (s == null) return out;
        for (String k : s.getKeys(false)) {
            if (ItemFactory.enchantment(k) == null) { problems.add("loot.yml " + path + "." + k + ": unknown enchantment"); continue; }
            int[] lv = range(s.get(k + ".level"), 1, 1);
            out.add(new EnchantRoll(k.toLowerCase(Locale.ROOT), lv[0], lv[1], s.getDouble(k + ".chance", 1.0)));
        }
        return out;
    }

    private LootTable table(String id, ConfigurationSection s, String path) {
        List<LootPool> pools = new ArrayList<>();
        if (s == null) { problems.add("loot.yml: missing section " + path); return new LootTable(id, pools); }
        for (String cat : s.getKeys(false)) {
            ConfigurationSection ps = s.getConfigurationSection(cat);
            if (ps == null) continue;
            int[] picks = range(ps.get("picks"), 1, 1);
            List<LootEntry> entries = new ArrayList<>();
            ConfigurationSection es = ps.getConfigurationSection("entries");
            if (es != null) for (String eid : es.getKeys(false)) {
                ConfigurationSection e = es.getConfigurationSection(eid);
                if (e == null) continue;
                String mat = e.getString("material", "");
                String why = ItemFactory.checkMaterial(mat);
                if (why != null) { problems.add("loot.yml " + path + "." + cat + ".entries." + eid + ": " + why + " (entry skipped)"); continue; }
                Rarity r;
                try { r = Rarity.valueOf(e.getString("rarity", "COMMON").toUpperCase(Locale.ROOT)); }
                catch (IllegalArgumentException ex) { problems.add("loot.yml " + path + "." + cat + ".entries." + eid + ": bad rarity"); r = Rarity.COMMON; }
                int[] amt = range(e.get("amount"), 1, 1);
                if (e.getInt("weight", 1) < 0) problems.add("loot.yml " + path + "." + cat + ".entries." + eid + ": negative weight");
                entries.add(new LootEntry(eid, mat.toUpperCase(Locale.ROOT), amt[0], amt[1], Math.max(0, e.getInt("weight", 1)), r,
                        e.getString("group"), enchants(e.getConfigurationSection("enchants"), path + "." + cat + ".entries." + eid + ".enchants")));
            }
            if (entries.isEmpty()) problems.add("loot.yml " + path + "." + cat + ": pool has no valid entries");
            pools.add(new LootPool(cat, picks[0], picks[1], entries));
        }
        return new LootTable(id, pools);
    }

    private static int[] range(Object o, int dmin, int dmax) {
        if (o instanceof Number n) return new int[]{n.intValue(), n.intValue()};
        if (o instanceof List<?> l && l.size() >= 2 && l.get(0) instanceof Number a && l.get(1) instanceof Number b)
            return new int[]{a.intValue(), Math.max(a.intValue(), b.intValue())};
        return new int[]{dmin, dmax};
    }
}
