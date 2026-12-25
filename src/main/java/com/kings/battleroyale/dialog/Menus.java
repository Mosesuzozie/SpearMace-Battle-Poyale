package com.kings.battleroyale.dialog;

import com.kings.battleroyale.KingsBattleRoyale;
import com.kings.battleroyale.arena.Arena;
import com.kings.battleroyale.arena.Match;
import com.kings.battleroyale.inventory.LootModel.EnchantRoll;
import com.kings.battleroyale.loot.LootConfig;
import com.kings.battleroyale.matchmaking.MatchmakingService;
import com.kings.battleroyale.matchmaking.MatchmakingService.Status;
import com.kings.battleroyale.matchmaking.QueueType;
import com.kings.battleroyale.party.Party;
import com.kings.battleroyale.statistics.PlayerStats;
import com.kings.battleroyale.statistics.StatsService;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** All dialog screens. Information is read live when a screen opens; actions re-open the screen with fresh state. */
public final class Menus {
    private static final String T = "<dark_red><bold>KING'S SPEARMACE BATTLE ROYALE";
    private final KingsBattleRoyale plugin;
    private final Dlg dlg;
    private final NamespacedKey hudKey;

    public Menus(KingsBattleRoyale plugin) { this.plugin = plugin; this.dlg = new Dlg(plugin); this.hudKey = new NamespacedKey(plugin, "pref_hud"); }

    public boolean hudEnabled(Player p) { Byte b = p.getPersistentDataContainer().get(hudKey, PersistentDataType.BYTE); return b == null || b == 1; }

    private void later(Runnable r) { Bukkit.getScheduler().runTask(plugin, r); }
    private void then(Player p, Consumer<Player> next) { later(() -> { if (p.isOnline()) next.accept(p); }); }

    private static String esc(String s) { return s == null ? "?" : s.replace("<", "").replace(">", ""); }

    private String stateLine(Player p) {
        UUID id = p.getUniqueId();
        if (plugin.matches().matchOf(id) != null) return "<red>In a match";
        if (plugin.practice().isPracticing(id)) return "<yellow>Practicing";
        var r = plugin.matchmaking().reservation(id);
        if (r.isPresent() && r.get().status() == Status.QUEUED) return "<green>Queued: " + r.get().type().name();
        return "<gray>Idle in lobby";
    }

    // ------------------------------------------------------------------ main
    public void main(Player p) {
        var mm = plugin.matchmaking();
        Dlg.Menu m = dlg.menu(T);
        m.text("<gray>Status: " + stateLine(p));
        m.text("<gray>Solo waiting: <white>" + mm.waitingPlayers(QueueType.SOLO) + "<gray>  Party waiting: <white>" + mm.waitingPlayers(QueueType.PARTY)
                + "<gray>  Practicing: <white>" + mm.practiceCount() + "<gray>  In matches: <white>" + plugin.matches().playersInMatches());
        if (plugin.matches().matchOf(p.getUniqueId()) != null) {
            m.button("<red>Match Info", x -> then(x, this::matchInfo)).show(p);
            return;
        }
        m.button("<dark_red>Solo Battle Royale", "Queue alone", x -> then(x, this::solo));
        m.button("<dark_red>Party Battle Royale", "Queue with your party (max " + plugin.settings().partyMax + ")", x -> then(x, this::party));
        m.button("<gold>Practice", "Fight a practice bot", x -> then(x, this::practice));
        m.button("<white>Queue Status", x -> then(x, this::queueStatus));
        m.button("<white>My Stats", x -> then(x, this::stats));
        m.button("<white>Leaderboards", x -> then(x, y -> leaderboard(y, "kills")));
        m.button("<white>Kit Information", x -> then(x, this::kitInfo));
        m.button("<white>Rewards", x -> then(x, this::rewards));
        m.button("<white>Match Information", x -> then(x, this::matchInfo));
        m.button("<gray>Settings", x -> then(x, this::settings));
        m.button("<gray>Information", x -> then(x, this::info));
        m.show(p);
    }

    // ------------------------------------------------------------------ solo
    public void solo(Player p) {
        var mm = plugin.matchmaking();
        long ready = plugin.arenas().all().stream().filter(a -> a.ready() && a.modes.contains(QueueType.SOLO)).count();
        Dlg.Menu m = dlg.menu(T);
        m.text("<dark_red><bold>Solo Battle Royale");
        m.text("<gray>Every fighter spawns with a randomized kit that ALWAYS includes a <white>Lunge III+ spear</white> and a <white>mace</white>.");
        m.text("<gray>Waiting: <white>" + mm.waitingPlayers(QueueType.SOLO) + "<gray> | Arenas ready: <white>" + ready + "<gray> | Status: " + stateLine(p));
        if (plugin.parties().partyOf(p.getUniqueId()).isPresent()) m.text("<red>You are in a party - leave it to queue solo.");
        m.button("<green>Join Solo Queue", x -> then(x, y -> dlg.confirm(y, "<dark_red>Join Solo queue?", List.of("<gray>You will be teleported when a match starts."),
                z -> { plugin.actions().joinSolo(z); then(z, this::queueStatus); }, z -> then(z, this::solo))));
        m.button("<red>Leave Queue", x -> { plugin.actions().leaveQueue(x); then(x, this::solo); });
        m.button("<gray>Back", x -> then(x, this::main));
        m.show(p);
    }

    // ------------------------------------------------------------------ party
    public void party(Player p) {
        Party pt = plugin.parties().partyOf(p.getUniqueId()).orElse(null);
        Dlg.Menu m = dlg.menu(T);
        m.text("<dark_red><bold>Party Battle Royale <gray>(max " + plugin.settings().partyMax + ")");
        for (String l : plugin.actions().partyInfo(p)) m.text("<gray>" + esc(l));
        if (pt == null) {
            m.text("<gray>Create a party, then invite friends. Only the leader can queue.");
            m.button("<green>Create Party", x -> { plugin.actions().createParty(x); then(x, this::party); });
            List<com.kings.battleroyale.party.PartyManager.PendingInvite> inv = plugin.parties().invitesFor(p.getUniqueId());
            if (!inv.isEmpty()) m.button("<yellow>Invitations (" + inv.size() + ")", x -> then(x, this::invites));
        } else {
            boolean leader = pt.leader().equals(p.getUniqueId());
            m.text("<gray>Queue: " + stateLine(p));
            if (leader) {
                m.button("<green>Queue Party", x -> then(x, y -> dlg.confirm(y, "<dark_red>Queue your party?", List.of("<gray>" + pt.size() + " player(s) will be locked into the queue."),
                        z -> { plugin.actions().joinParty(z); then(z, this::queueStatus); }, z -> then(z, this::party))));
                m.button("<red>Leave Queue", x -> { plugin.actions().leaveQueue(x); then(x, this::party); });
                m.button("<white>Invite Player", x -> then(x, y -> pick(y, "Invite which player?", t -> !t.equals(y) && plugin.parties().partyOf(t.getUniqueId()).isEmpty() && !plugin.matchmaking().isReserved(t.getUniqueId()),
                        (a, t) -> plugin.actions().invite(a, t), this::party)));
                m.button("<white>Kick Member", x -> then(x, y -> pickMember(y, "Kick which member?", (a, t) -> plugin.actions().kick(a, t.getUniqueId()))));
                m.button("<white>Transfer Leadership", x -> then(x, y -> pickMember(y, "Transfer leadership to?", (a, t) -> plugin.actions().transfer(a, t.getUniqueId()))));
                m.button("<red>Disband", x -> then(x, y -> dlg.confirm(y, "<red>Disband party?", List.of("<gray>This removes everyone from the party."),
                        z -> { plugin.actions().disband(z); then(z, this::party); }, z -> then(z, this::party))));
            }
            m.button("<red>Leave Party", x -> then(x, y -> dlg.confirm(y, "<red>Leave party?", List.of("<gray>If your party is queued, the queue is cancelled."),
                    z -> { plugin.actions().leave(z); then(z, this::party); }, z -> then(z, this::party))));
        }
        m.button("<white>Refresh", x -> then(x, this::party));
        m.button("<gray>Back", x -> then(x, this::main));
        m.show(p);
    }

    private void invites(Player p) {
        Dlg.Menu m = dlg.menu(T);
        m.text("<yellow><bold>Party invitations");
        var inv = plugin.parties().invitesFor(p.getUniqueId());
        if (inv.isEmpty()) m.text("<gray>No pending invitations.");
        for (var i : inv) {
            String name = esc(Bukkit.getOfflinePlayer(i.leader()).getName());
            m.button("<green>Accept " + name, x -> { plugin.actions().accept(x, i.leader()); then(x, this::party); });
            m.button("<red>Decline " + name, x -> { plugin.actions().decline(x, i.leader()); then(x, this::party); });
        }
        m.button("<gray>Back", x -> then(x, this::party));
        m.show(p);
    }

    private void pickMember(Player p, String title, java.util.function.BiConsumer<Player, Player> action) {
        Party pt = plugin.parties().partyOf(p.getUniqueId()).orElse(null);
        pick(p, title, t -> pt != null && !t.equals(p) && pt.has(t.getUniqueId()), action::accept, this::party);
    }

    private void pick(Player p, String title, Predicate<Player> filter, java.util.function.BiConsumer<Player, Player> action, Consumer<Player> back) {
        Dlg.Menu m = dlg.menu(T).columns(3);
        m.text("<white>" + title);
        int n = 0;
        for (Player t : Bukkit.getOnlinePlayers()) {
            if (!filter.test(t) || n >= 24) continue;
            n++;
            UUID target = t.getUniqueId();
            m.button("<white>" + esc(t.getName()), x -> {
                Player tp = Bukkit.getPlayer(target);
                if (tp == null) plugin.msg().send(x, "player-not-found"); else action.accept(x, tp);   // re-validated inside PlayerActions
                then(x, back);
            });
        }
        if (n == 0) m.text("<gray>Nobody available.");
        m.button("<gray>Back", x -> then(x, back));
        m.show(p);
    }

    // ------------------------------------------------------------------ practice
    public void practice(Player p) {
        var ps = plugin.practice();
        Dlg.Menu m = dlg.menu(T);
        m.text("<gold><bold>Practice");
        if (!ps.available()) { m.text("<red>Practice bots are unavailable: " + esc(ps.unavailableReason())); m.button("<gray>Back", x -> then(x, this::main)).show(p); return; }
        m.text("<gray>Practice bots never enter Battle Royale matches. Active bots: <white>" + ps.botCount());
        var s = ps.session(p.getUniqueId());
        if (s != null) {
            m.text("<gray>Config: <white>" + esc(s.configId) + "<gray> | Hits: <white>" + s.hits + "<gray> | Crits: <white>" + s.crits + "<gray> | Damage: <white>" + String.format("%.1f", s.damage) + "<gray> | Hits taken: <white>" + s.hitsTaken);
            m.button("<white>Reset Bot Health", x -> { if (!ps.resetHealth(x)) plugin.msg().send(x, "practice-failed"); then(x, this::practice); });
            m.button("<white>Reset Bot Position", x -> { if (!ps.resetPosition(x)) plugin.msg().send(x, "practice-failed"); then(x, this::practice); });
            m.button("<white>Respawn Bot", x -> { if (!ps.respawn(x)) plugin.msg().send(x, "practice-failed"); then(x, this::practice); });
        }
        for (var c : ps.configs().values()) {
            m.button("<gold>" + esc(c.display()), c.difficulty() + " | HP " + c.health() + " | reach " + c.reach(), x -> {
                String err = plugin.practice().start(x, c.id());
                if (err != null) plugin.msg().send(x, err); else plugin.msg().send(x, "practice-started", "config", c.display());
                then(x, this::practice);
            });
        }
        if (s != null) m.button("<red>Stop Practice", x -> { plugin.actions().leaveQueue(x); });
        m.button("<white>Refresh", x -> then(x, this::practice));
        m.button("<gray>Back", x -> then(x, this::main));
        m.show(p);
    }

    // ------------------------------------------------------------------ queue / match
    public void queueStatus(Player p) {
        Dlg.Menu m = dlg.menu(T);
        m.text("<dark_red><bold>Queue Status");
        var info = plugin.matchmaking().info(p.getUniqueId(), System.currentTimeMillis());
        if (info.isPresent()) {
            var i = info.get();
            m.text("<gray>Queue: <white>" + i.type() + "<gray> | Position: <white>" + i.position() + "/" + i.waitingTickets());
            m.text("<gray>Players waiting: <white>" + i.waitingPlayers() + "<gray> | Teams required: <white>" + i.requiredTeams() + "<gray> | Your party size: <white>" + i.partySize());
            m.text(i.secondsUntilStart() >= 0 ? "<green>Match confirmed - starting in " + i.secondsUntilStart() + "s" : "<yellow>Waiting for more players...");
            m.button("<red>Leave Queue", x -> { plugin.actions().leaveQueue(x); then(x, this::queueStatus); });
        } else if (plugin.practice().isPracticing(p.getUniqueId())) m.text("<yellow>You are in practice (not in a BR queue).");
        else if (plugin.matches().matchOf(p.getUniqueId()) != null) m.text("<red>You are in a match.");
        else m.text("<gray>You are not queued.");
        m.button("<white>Refresh", x -> then(x, this::queueStatus));
        m.button("<gray>Back", x -> then(x, this::main));
        m.show(p);
    }

    public void matchInfo(Player p) {
        Dlg.Menu m = dlg.menu(T);
        m.text("<dark_red><bold>Match Information");
        Match mine = plugin.matches().matchOf(p.getUniqueId());
        if (mine != null) {
            var d = mine.data.get(p.getUniqueId());
            m.text("<gray>Arena: <white>" + mine.arena.name + "<gray> | State: <white>" + mine.state() + "<gray> | Time: <white>" + mine.elapsed + "s");
            m.text("<gray>Alive: <white>" + mine.teams.alivePlayers() + "<gray> players / <white>" + mine.teams.aliveTeams() + "<gray> teams | Your kills: <white>" + (d == null ? 0 : d.kills));
            m.button("<red>Forfeit Match", x -> then(x, y -> dlg.confirm(y, "<red>Forfeit the match?", List.of("<gray>You are eliminated and sent to the lobby."),
                    z -> plugin.matches().forfeit(z), z -> then(z, this::matchInfo))));
        } else {
            m.text("<gray>Running matches: <white>" + plugin.matches().active().size());
            for (Match x : plugin.matches().active()) m.text("<gray>• " + x.arena.name + " - " + x.state() + ", " + x.teams.alivePlayers() + " alive");
            for (Arena a : plugin.arenas().all()) m.text("<gray>Arena <white>" + a.name + "<gray>: " + a.state + (a.ready() ? "" : " <red>(not ready)"));
        }
        m.button("<white>Refresh", x -> then(x, this::matchInfo));
        m.button("<gray>Back", x -> then(x, this::main));
        m.show(p);
    }

    // ------------------------------------------------------------------ kits / rewards
    public void kitInfo(Player p) {
        LootConfig c = plugin.loot().cfg();
        Dlg.Menu m = dlg.menu(T);
        m.text("<dark_red><bold>Kit Information");
        m.text("<gray>Every player is guaranteed: <white>1 spear with Lunge " + roman(c.rules.minLunge()) + (c.rules.maxLunge() > c.rules.minLunge() ? "-" + roman(c.rules.maxLunge()) : "+") + "<gray> and <white>1 mace</white>.");
        m.text("<gray>Spear types: <white>" + String.join(", ", c.rules.spearMaterials()));
        StringBuilder sb = new StringBuilder();
        for (EnchantRoll e : c.rules.maceEnchants()) sb.append(e.key()).append(' ').append(e.minLevel()).append('-').append(e.maxLevel()).append(" (").append((int) (e.chance() * 100)).append("%)  ");
        m.text("<gray>Random mace enchants: <white>" + sb);
        m.text("<gray>Balanced extras: <white>armor, food, healing, utility, blocks, weapons");
        StringBuilder t = new StringBuilder();
        for (LootConfig.Tier tier : c.tiers) t.append(tier.name()).append(" (").append(tier.weight()).append(")  ");
        m.text("<gray>Chest tiers (weight): <white>" + t);
        if (!c.kitsReady) m.text("<red>Kits are currently disabled by a configuration problem. Tell an admin.");
        m.button("<gray>Back", x -> then(x, this::main));
        m.show(p);
    }

    private static String roman(int n) { return switch (n) { case 1 -> "I"; case 2 -> "II"; case 3 -> "III"; case 4 -> "IV"; case 5 -> "V"; default -> String.valueOf(n); }; }

    public void rewards(Player p) {
        var rc = plugin.rewardConfig();
        plugin.stats().stats(p.getUniqueId(), p.getName()).whenComplete((s, t) -> later(() -> {
            if (!p.isOnline()) return;
            Dlg.Menu m = dlg.menu(T);
            m.text("<dark_red><bold>Rewards");
            m.text("<gray>Win: <white>" + rc.winCoins() + "<gray> | Party win (each): <white>" + rc.partyWinCoinsPerMember() + "<gray> | Kill: <white>" + rc.killCoins() + "<gray> | Participation: <white>" + rc.participationCoins());
            m.text("<gray>Streak bonuses: <white>" + rc.streakBonuses() + "<gray> | Matches shorter than <white>" + rc.minMatchSeconds() + "s<gray> pay nothing");
            m.text(t != null ? "<red>Could not load your balance." : "<gray>Your coins: <gold>" + s.coins());
            m.button("<gray>Back", x -> then(x, this::main));
            m.show(p);
        }));
    }

    // ------------------------------------------------------------------ stats / leaderboards
    public void stats(Player p) {
        plugin.stats().stats(p.getUniqueId(), p.getName()).thenCombine(plugin.db().recentMatches(5), (s, rec) -> new Object[]{s, rec}).whenComplete((r, t) -> later(() -> {
            if (!p.isOnline()) return;
            Dlg.Menu m = dlg.menu(T);
            m.text("<dark_red><bold>Your Statistics");
            if (t != null) { m.text("<red>Statistics are temporarily unavailable."); plugin.logs().error("stats dialog failed", t); }
            else {
                PlayerStats s = (PlayerStats) r[0];
                @SuppressWarnings("unchecked") List<String> rec = (List<String>) r[1];
                m.text("<gray>Wins <white>" + s.wins() + "<gray> | Losses <white>" + s.losses() + "<gray> | Games <white>" + s.games() + "<gray> | Win rate <white>" + String.format("%.1f%%", s.winRate()));
                m.text("<gray>Kills <white>" + s.kills() + "<gray> | Deaths <white>" + s.deaths() + "<gray> | K/D <white>" + String.format("%.2f", s.kdr()) + "<gray> | Best streak <white>" + s.bestStreak() + "<gray> | Party wins <white>" + s.partyWins());
                m.text("<gray>Coins: <gold>" + s.coins());
                m.text("<dark_gray>Recent server matches:");
                for (String line : rec) m.text("<gray>" + esc(line));
            }
            m.button("<white>Leaderboards", x -> then(x, y -> leaderboard(y, "kills")));
            m.button("<gray>Back", x -> then(x, this::main));
            m.show(p);
        }));
    }

    public void leaderboard(Player p, String stat) {
        plugin.stats().leaderboard(stat, 10).whenComplete((rows, t) -> later(() -> {
            if (!p.isOnline()) return;
            Dlg.Menu m = dlg.menu(T);
            m.text("<dark_red><bold>Leaderboard: " + stat.toUpperCase());
            if (t != null) m.text("<red>Leaderboard unavailable right now.");
            else {
                int i = 1;
                for (PlayerStats s : rows) {
                    long v = switch (stat) { case "wins" -> s.wins(); case "kills" -> s.kills(); case "games" -> s.games(); case "streak" -> s.bestStreak(); default -> s.coins(); };
                    m.text("<gray>#" + i++ + " <white>" + esc(s.name()) + "<gray> - <white>" + v);
                }
                if (rows.isEmpty()) m.text("<gray>No data yet.");
            }
            for (String s : StatsService.BOARDS) if (!s.equals(stat)) m.button("<white>" + s, x -> then(x, y -> leaderboard(y, s)));
            m.button("<gray>Back", x -> then(x, this::main));
            m.show(p);
        }));
    }

    // ------------------------------------------------------------------ settings / info
    public void settings(Player p) {
        Dlg.Menu m = dlg.menu(T);
        m.text("<dark_red><bold>Settings");
        m.text("<gray>Queue action bar: " + (hudEnabled(p) ? "<green>ON" : "<red>OFF"));
        m.button("<white>Toggle Queue Action Bar", x -> {
            x.getPersistentDataContainer().set(hudKey, PersistentDataType.BYTE, (byte) (hudEnabled(x) ? 0 : 1));
            then(x, this::settings);
        });
        m.button("<gray>Back", x -> then(x, this::main));
        m.show(p);
    }

    public void info(Player p) {
        Dlg.Menu m = dlg.menu(T);
        m.text("<dark_red><bold>How it works");
        m.text("<gray>Queue solo or with a party of up to " + plugin.settings().partyMax + ". Last player or party standing wins. The border shrinks, chests refill, and every kit contains a Lunge III+ spear and a mace.");
        m.text("<gray>Commands: <white>/queue solo|party|practice|leave|status<gray>, <white>/party create|invite|accept|decline|kick|promote|leave|disband|chat|info<gray>, <white>/br menu|stats|leave");
        m.text("<gray>A player can only be in ONE queue at a time. Party members cannot queue alone while their party is queued.");
        m.button("<gray>Back", x -> then(x, this::main));
        m.show(p);
    }
}
