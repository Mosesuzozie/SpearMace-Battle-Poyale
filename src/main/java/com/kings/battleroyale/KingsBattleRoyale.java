package com.kings.battleroyale;

import com.kings.battleroyale.arena.ArenaManager;
import com.kings.battleroyale.arena.BlockRollback;
import com.kings.battleroyale.arena.MatchManager;
import com.kings.battleroyale.combat.CombatTracker;
import com.kings.battleroyale.commands.BrCommand;
import com.kings.battleroyale.commands.QueuePartyCommands;
import com.kings.battleroyale.config.ConfigManager;
import com.kings.battleroyale.config.Msg;
import com.kings.battleroyale.config.Perms;
import com.kings.battleroyale.config.Settings;
import com.kings.battleroyale.database.Database;
import com.kings.battleroyale.debug.LogManager;
import com.kings.battleroyale.dialog.Menus;
import com.kings.battleroyale.events.EventManager;
import com.kings.battleroyale.listeners.GameListener;
import com.kings.battleroyale.loot.LootChestService;
import com.kings.battleroyale.matchmaking.MatchmakingService;
import com.kings.battleroyale.npc.NpcService;
import com.kings.battleroyale.party.PartyManager;
import com.kings.battleroyale.player.LobbyService;
import com.kings.battleroyale.player.PlayerActions;
import com.kings.battleroyale.player.TeleportGuard;
import com.kings.battleroyale.practice.PracticeService;
import com.kings.battleroyale.rewards.RewardCalculator.RewardConfig;
import com.kings.battleroyale.rewards.RewardLedger;
import com.kings.battleroyale.security.SecurityService;
import com.kings.battleroyale.statistics.StatsService;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;

public final class KingsBattleRoyale extends JavaPlugin {

    private LogManager logs;
    private ConfigManager configs;
    private Msg msg;
    private Perms perms;
    private Database db;
    private volatile boolean dbOk;

    private PartyManager parties;
    private MatchmakingService matchmaking;
    private LobbyService lobby;
    private TeleportGuard teleports;
    private SecurityService security;
    private CombatTracker combat;
    private BlockRollback rollback;
    private LootChestService loot;
    private ArenaManager arenas;
    private EventManager events;
    private MatchManager matches;
    private StatsService stats;
    private PlayerActions actions;
    private Menus menus;
    private PracticeService practice;
    private NpcService npcs;
    private RewardLedger ledger;
    private RewardConfig rewardConfig;

    @Override
    public void onEnable() {
        long t0 = System.currentTimeMillis();

        logs = new LogManager(this);

        try {
            configs = new ConfigManager(this);
            msg = new Msg(this);
            perms = new Perms(this);

            configs.loadAll();
            logs.setDebug(settings().debug);

            initDatabase();

            parties = new PartyManager(
                new ReentrantLock(),
                settings().partyMax,
                settings().inviteSeconds * 1000L,
                System::currentTimeMillis
            );

            matchmaking = new MatchmakingService(
                parties,
                settings().fillDelaySeconds * 1000L,
                settings().partyMinQueue
            );

            lobby = new LobbyService(this);
            teleports = new TeleportGuard();
            security = new SecurityService(this);
            combat = new CombatTracker();
            rollback = new BlockRollback(this);
            loot = new LootChestService(this);

            loot.reload();

            arenas = new ArenaManager(this);
            arenas.load();

            ledger = new RewardLedger();
            loadRewards();

            events = new EventManager(this);
            matches = new MatchManager(this);
            stats = new StatsService(this);
            actions = new PlayerActions(this);
            menus = new Menus(this);

            practice = new PracticeService(this);
            practice.init();

            npcs = new NpcService(this);
            npcs.init();

            int restored = rollback.recoverFromJournals();

            if (restored > 0) {
                logs.match("Crash recovery restored " + restored + " blocks");
            }

            Bukkit.getPluginManager().registerEvents(
                new GameListener(this), this
            );

            BrCommand br = new BrCommand(this);
            bind("br", br, br);

            QueuePartyCommands qp = new QueuePartyCommands(this);

            for (String c : new String[]{"party", "queue", "pc"}) {
                bind(c, qp, qp);
            }

            Bukkit.getScheduler().runTaskTimer(
                this,
                () -> {
                    try {
                        matches.tickQueue();
                    } catch (Throwable t) {
                        logs.error("matchmaking tick failed", t);
                    }
                },
                40L,
                settings().matchmakingTickTicks
            );

            Bukkit.getScheduler().runTaskTimer(
                this,
                this::queueHud,
                40L,
                20L
            );

            for (Player p : Bukkit.getOnlinePlayers()) {
                matches.onJoin(p);
            }

            logs.match(
                "KingsSpearMaceBR enabled in "
                + (System.currentTimeMillis() - t0) + "ms"
            );

        } catch (Throwable t) {
            logs.error("Plugin failed to enable", t);
            getServer().getPluginManager().disablePlugin(this);
        }
    }

    private void bind(
        String name,
        org.bukkit.command.CommandExecutor ex,
        org.bukkit.command.TabCompleter tc
    ) {
        PluginCommand c = getCommand(name);

        if (c == null) {
            logs.error("Command '" + name + "' missing from plugin.yml", null);
            return;
        }

        c.setExecutor(ex);
        c.setTabCompleter(tc);
    }

    private void initDatabase() {
        Settings s = settings();

        String url;
        String user = null;
        String pass = null;
        String driver;

        if (s.dbType.equals("MYSQL")) {
            url = "jdbc:mysql://" + s.mysqlHost + ":"
                + s.mysqlPort + "/" + s.mysqlDb
                + "?useSSL=false&characterEncoding=utf8";

            user = s.mysqlUser;
            pass = s.mysqlPass;
            driver = "com.mysql.cj.jdbc.Driver";

        } else {
            url = "jdbc:sqlite:"
                + new java.io.File(getDataFolder(), s.dbFile)
                    .getAbsolutePath();

            driver = "org.sqlite.JDBC";
        }

        try {
            Class.forName(driver);
        } catch (ClassNotFoundException e) {
            logs.error("JDBC driver not found", e);
        }

        db = new Database(
            s.dbType.equals("MYSQL")
                ? Database.Type.MYSQL
                : Database.Type.SQLITE,
            url,
            user,
            pass,
            t -> logs.error("Database operation failed", t)
        );

        db.init().whenComplete((v, t) -> {
            dbOk = t == null;

            if (t != null) {
                logs.error("Database unavailable", t);
                return;
            }

            db.abortStaleMatches().thenAccept(n -> {
                if (n > 0) {
                    logs.match("Recovered " + n + " interrupted matches");
                }
            });
        });
    }

    private void loadRewards() {
        var y = configs.get("rewards.yml");

        NavigableMap<Integer, Integer> streaks =
            new TreeMap<>();

        ConfigurationSection sb =
            y.getConfigurationSection("streak-bonuses");

        if (sb != null) {
            for (String k : sb.getKeys(false)) {
                try {
                    streaks.put(
                        Integer.parseInt(k),
                        sb.getInt(k)
                    );
                } catch (NumberFormatException e) {
                    configs.problems().add(
                        "Invalid streak key: " + k
                    );
                }
            }
        }

        rewardConfig = new RewardConfig(
            Math.max(0, y.getInt("win-coins")),
            Math.max(0, y.getInt("party-win-coins-per-member")),
            Math.max(0, y.getInt("kill-coins")),
            Math.max(0, y.getInt("participation-coins")),
            streaks,
            Math.max(0, y.getInt("min-match-seconds"))
        );
    }

    public void reloadEverything() {
        configs.loadAll();
        logs.setDebug(settings().debug);
        security.rebuild();
        loot.reload();
        arenas.load();
        loadRewards();
        practice.reload();
        npcs.sync();
    }

    private void queueHud() {
        var uuids = matchmaking.queuedPlayers();

        if (uuids.isEmpty()) return;

        long now = System.currentTimeMillis();

        for (UUID u : uuids) {
            Player p = Bukkit.getPlayer(u);

            if (p == null || !menus.hudEnabled(p)) continue;

            matchmaking.info(u, now).ifPresent(i ->
                p.sendActionBar(
                    MiniMessage.miniMessage().deserialize(
                        "<dark_red>" + i.type()
                        + " queue <dark_gray>| <white>#"
                        + i.position()
                        + " <dark_gray>| <gray>waiting <white>"
                        + i.waitingPlayers()
                    )
                )
            );
        }
    }

    @Override
    public void onDisable() {
        try {
            if (matches != null) matches.shutdown();

            if (rollback != null) {
                rollback.restoreAllNow();
                rollback.shutdown();
            }

            if (events != null) events.shutdown();
            if (npcs != null) npcs.shutdown();
            if (practice != null) practice.removeAll();
            if (db != null) db.close();

        } catch (Throwable t) {
            logs.error("Error during shutdown", t);
        }

        if (logs != null) logs.close();
    }

    public LogManager logs() { return logs; }
    public ConfigManager configs() { return configs; }
    public Settings settings() { return configs.settings(); }
    public Msg msg() { return msg; }
    public Perms perms() { return perms; }
    public Database db() { return db; }
    public boolean dbOk() { return dbOk; }
    public PartyManager parties() { return parties; }
    public MatchmakingService matchmaking() { return matchmaking; }
    public LobbyService lobby() { return lobby; }
    public TeleportGuard teleports() { return teleports; }
    public SecurityService security() { return security; }
    public CombatTracker combat() { return combat; }
    public BlockRollback rollback() { return rollback; }
    public LootChestService loot() { return loot; }
    public ArenaManager arenas() { return arenas; }
    public EventManager events() { return events; }
    public MatchManager matches() { return matches; }
    public StatsService stats() { return stats; }
    public PlayerActions actions() { return actions; }
    public Menus menus() { return menus; }
    public PracticeService practice() { return practice; }
    public NpcService npcs() { return npcs; }
    public RewardLedger ledger() { return ledger; }
    public RewardConfig rewardConfig() { return rewardConfig; }
}
