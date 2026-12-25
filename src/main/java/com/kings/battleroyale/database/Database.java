package com.kings.battleroyale.database;

import com.kings.battleroyale.statistics.PlayerStats;

import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/**
 * JDBC persistence. All work runs on ONE dedicated thread (serialises writes, never touches the server thread).
 * SQLite is the default; MySQL only changes the JDBC URL/driver because every statement here is dialect-neutral
 * (no upserts: UPDATE-then-INSERT inside a transaction, duplicate claims rejected by the PRIMARY KEY).
 */
public final class Database implements AutoCloseable {
    public enum Type { SQLITE, MYSQL }

    private final Type type;
    private final String url, user, pass;
    private final ExecutorService exec;
    private final Consumer<Throwable> errorSink;
    private Connection conn;

    public Database(Type type, String url, String user, String pass, Consumer<Throwable> errorSink) {
        this.type = type; this.url = url; this.user = user; this.pass = pass; this.errorSink = errorSink;
        this.exec = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "KingsBR-DB"); t.setDaemon(true); return t; });
    }

    public Type type() { return type; }

    private <T> CompletableFuture<T> run(Callable<T> job) {
        CompletableFuture<T> f = new CompletableFuture<>();
        exec.execute(() -> {
            try { f.complete(job.call()); }
            catch (Throwable t) { errorSink.accept(t); f.completeExceptionally(t); }
        });
        return f;
    }

    private Connection c() throws SQLException {
        if (conn == null || conn.isClosed()) {
            conn = user == null || user.isEmpty() ? DriverManager.getConnection(url) : DriverManager.getConnection(url, user, pass);
            conn.setAutoCommit(true);
        }
        return conn;
    }

    public CompletableFuture<Void> init() {
        return run(() -> {
            try (Statement s = c().createStatement()) {
                s.execute("CREATE TABLE IF NOT EXISTS br_players (uuid VARCHAR(36) PRIMARY KEY, name VARCHAR(32) NOT NULL," +
                        " wins INT NOT NULL DEFAULT 0, losses INT NOT NULL DEFAULT 0, kills INT NOT NULL DEFAULT 0, deaths INT NOT NULL DEFAULT 0," +
                        " games INT NOT NULL DEFAULT 0, best_streak INT NOT NULL DEFAULT 0, party_wins INT NOT NULL DEFAULT 0, coins BIGINT NOT NULL DEFAULT 0)");
                s.execute("CREATE TABLE IF NOT EXISTS br_matches (id VARCHAR(36) PRIMARY KEY, arena VARCHAR(64) NOT NULL, queue VARCHAR(16) NOT NULL," +
                        " started BIGINT NOT NULL, ended BIGINT NOT NULL DEFAULT 0, status VARCHAR(16) NOT NULL, winners VARCHAR(255) NOT NULL DEFAULT '')");
                s.execute("CREATE TABLE IF NOT EXISTS br_claims (claim_key VARCHAR(160) PRIMARY KEY, uuid VARCHAR(36) NOT NULL, coins INT NOT NULL, at BIGINT NOT NULL)");
                s.execute("CREATE TABLE IF NOT EXISTS br_meta (k VARCHAR(64) PRIMARY KEY, v VARCHAR(255) NOT NULL)");
            }
            return null;
        });
    }

    /** Crash recovery: matches still ACTIVE at startup were interrupted. */
    public CompletableFuture<Integer> abortStaleMatches() {
        return run(() -> {
            try (PreparedStatement ps = c().prepareStatement("UPDATE br_matches SET status='ABORTED', ended=? WHERE status='ACTIVE'")) {
                ps.setLong(1, System.currentTimeMillis());
                return ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> matchStarted(UUID id, String arena, String queue) {
        return run(() -> {
            try (PreparedStatement ps = c().prepareStatement("INSERT INTO br_matches (id,arena,queue,started,status) VALUES (?,?,?,?,'ACTIVE')")) {
                ps.setString(1, id.toString()); ps.setString(2, arena); ps.setString(3, queue); ps.setLong(4, System.currentTimeMillis());
                ps.executeUpdate();
            }
            return null;
        });
    }

    public CompletableFuture<Void> matchEnded(UUID id, String status, String winnersCsv) {
        return run(() -> {
            try (PreparedStatement ps = c().prepareStatement("UPDATE br_matches SET status=?, ended=?, winners=? WHERE id=?")) {
                ps.setString(1, status); ps.setLong(2, System.currentTimeMillis());
                ps.setString(3, winnersCsv.length() > 250 ? winnersCsv.substring(0, 250) : winnersCsv); ps.setString(4, id.toString());
                ps.executeUpdate();
            }
            return null;
        });
    }

    /** Record one player's match outcome (UPDATE, then INSERT if the row did not exist) in a single transaction. */
    public CompletableFuture<Void> recordResult(UUID u, String name, boolean won, boolean partyWin, int kills, boolean died, int bestStreak) {
        return run(() -> {
            Connection cn = c();
            cn.setAutoCommit(false);
            try {
                int w = won ? 1 : 0, l = won ? 0 : 1, pw = partyWin ? 1 : 0, d = died ? 1 : 0;
                int n;
                try (PreparedStatement ps = cn.prepareStatement("UPDATE br_players SET name=?, wins=wins+?, losses=losses+?, kills=kills+?, deaths=deaths+?," +
                        " games=games+1, party_wins=party_wins+?, best_streak=CASE WHEN best_streak<? THEN ? ELSE best_streak END WHERE uuid=?")) {
                    ps.setString(1, name); ps.setInt(2, w); ps.setInt(3, l); ps.setInt(4, kills); ps.setInt(5, d); ps.setInt(6, pw);
                    ps.setInt(7, bestStreak); ps.setInt(8, bestStreak); ps.setString(9, u.toString());
                    n = ps.executeUpdate();
                }
                if (n == 0) {
                    try (PreparedStatement ps = cn.prepareStatement("INSERT INTO br_players (uuid,name,wins,losses,kills,deaths,games,best_streak,party_wins,coins) VALUES (?,?,?,?,?,?,1,?,?,0)")) {
                        ps.setString(1, u.toString()); ps.setString(2, name); ps.setInt(3, w); ps.setInt(4, l); ps.setInt(5, kills);
                        ps.setInt(6, d); ps.setInt(7, bestStreak); ps.setInt(8, pw);
                        ps.executeUpdate();
                    }
                }
                cn.commit();
            } catch (Throwable t) { cn.rollback(); throw t; }
            finally { cn.setAutoCommit(true); }
            return null;
        });
    }

    /**
     * Atomically record a reward claim and credit coins. @return false if this claim key already exists (duplicate).
     */
    public CompletableFuture<Boolean> claimReward(String key, UUID u, String name, int coins) {
        return run(() -> {
            Connection cn = c();
            cn.setAutoCommit(false);
            try {
                try (PreparedStatement ps = cn.prepareStatement("INSERT INTO br_claims (claim_key,uuid,coins,at) VALUES (?,?,?,?)")) {
                    ps.setString(1, key); ps.setString(2, u.toString()); ps.setInt(3, coins); ps.setLong(4, System.currentTimeMillis());
                    ps.executeUpdate();
                } catch (SQLException dup) {
                    cn.rollback();
                    if (isConstraint(dup)) return false;
                    throw dup;
                }
                int n;
                try (PreparedStatement ps = cn.prepareStatement("UPDATE br_players SET coins=coins+? WHERE uuid=?")) {
                    ps.setInt(1, coins); ps.setString(2, u.toString()); n = ps.executeUpdate();
                }
                if (n == 0) {
                    try (PreparedStatement ps = cn.prepareStatement("INSERT INTO br_players (uuid,name,coins) VALUES (?,?,?)")) {
                        ps.setString(1, u.toString()); ps.setString(2, name); ps.setLong(3, coins); ps.executeUpdate();
                    }
                }
                cn.commit();
                return true;
            } catch (Throwable t) { cn.rollback(); throw t; }
            finally { cn.setAutoCommit(true); }
        });
    }

    private static boolean isConstraint(SQLException e) {
        String st = e.getSQLState();
        String m = String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT);
        return (st != null && st.startsWith("23")) || m.contains("constraint") || m.contains("duplicate");
    }

    public CompletableFuture<PlayerStats> getStats(UUID u, String fallbackName) {
        return run(() -> {
            try (PreparedStatement ps = c().prepareStatement("SELECT * FROM br_players WHERE uuid=?")) {
                ps.setString(1, u.toString());
                try (ResultSet rs = ps.executeQuery()) { return rs.next() ? map(rs) : PlayerStats.empty(u, fallbackName); }
            }
        });
    }

    public CompletableFuture<List<PlayerStats>> top(String stat, int limit) {
        String col = switch (stat) {
            case "wins" -> "wins"; case "kills" -> "kills"; case "games" -> "games";
            case "streak" -> "best_streak"; case "coins" -> "coins"; default -> throw new IllegalArgumentException("bad stat: " + stat);
        };
        return run(() -> {
            List<PlayerStats> out = new ArrayList<>();
            try (PreparedStatement ps = c().prepareStatement("SELECT * FROM br_players ORDER BY " + col + " DESC LIMIT ?")) {
                ps.setInt(1, limit);
                try (ResultSet rs = ps.executeQuery()) { while (rs.next()) out.add(map(rs)); }
            }
            return out;
        });
    }

    public CompletableFuture<List<String>> recentMatches(int limit) {
        return run(() -> {
            List<String> out = new ArrayList<>();
            try (PreparedStatement ps = c().prepareStatement("SELECT id,arena,queue,status,started,ended,winners FROM br_matches ORDER BY started DESC LIMIT ?")) {
                ps.setInt(1, limit);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) out.add(rs.getString("arena") + " " + rs.getString("queue") + " " + rs.getString("status")
                            + " winners=" + rs.getString("winners") + " id=" + rs.getString("id").substring(0, 8));
                }
            }
            return out;
        });
    }

    /** Persistent data validation: returns human-readable problems (negative counters, wins>games...). */
    public CompletableFuture<List<String>> validateData() {
        return run(() -> {
            List<String> bad = new ArrayList<>();
            try (Statement s = c().createStatement();
                 ResultSet rs = s.executeQuery("SELECT uuid FROM br_players WHERE wins<0 OR kills<0 OR deaths<0 OR games<0 OR coins<0 OR wins>games")) {
                while (rs.next()) bad.add("invalid stats row for " + rs.getString(1));
            }
            return bad;
        });
    }

    private static PlayerStats map(ResultSet rs) throws SQLException {
        return new PlayerStats(UUID.fromString(rs.getString("uuid")), rs.getString("name"), rs.getInt("wins"), rs.getInt("losses"),
                rs.getInt("kills"), rs.getInt("deaths"), rs.getInt("games"), rs.getInt("best_streak"), rs.getInt("party_wins"), rs.getLong("coins"));
    }

    @Override public void close() {
        exec.shutdown();
        try { exec.awaitTermination(5, TimeUnit.SECONDS); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        try { if (conn != null) conn.close(); } catch (SQLException ignored) { }
    }
}
