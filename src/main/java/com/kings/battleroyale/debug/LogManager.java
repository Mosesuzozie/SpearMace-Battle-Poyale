package com.kings.battleroyale.debug;

import com.kings.battleroyale.KingsBattleRoyale;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Level;

/** Asynchronous multi-file logger (logs/queue.log, matches.log, security.log, npcs.log, practice.log, errors.log). */
public final class LogManager {
    public enum Cat { QUEUE, MATCHES, SECURITY, NPCS, PRACTICE, ERRORS }

    private final KingsBattleRoyale plugin;
    private final BlockingQueue<Object[]> queue = new LinkedBlockingQueue<>();
    private final Map<Cat, Deque<String>> recent = new EnumMap<>(Cat.class);
    private final Map<Cat, Path> paths = new EnumMap<>(Cat.class);
    private final Thread writer;
    private volatile boolean running = true;
    private volatile boolean debug;

    public LogManager(KingsBattleRoyale plugin) {
        this.plugin = plugin;
        Path dir = plugin.getDataFolder().toPath().resolve("logs");
        try { Files.createDirectories(dir); } catch (IOException e) { plugin.getLogger().log(Level.SEVERE, "Cannot create logs dir", e); }
        for (Cat c : Cat.values()) { paths.put(c, dir.resolve(c.name().toLowerCase() + ".log")); recent.put(c, new ArrayDeque<>()); }
        writer = new Thread(this::loop, "KingsBR-Log");
        writer.setDaemon(true);
        writer.start();
    }

    public void setDebug(boolean d) { debug = d; }
    public boolean debug() { return debug; }

    private void loop() {
        while (running || !queue.isEmpty()) {
            try {
                Object[] e = queue.poll(500, TimeUnit.MILLISECONDS);
                if (e == null) continue;
                Files.writeString(paths.get((Cat) e[0]), (String) e[1] + System.lineSeparator(), StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; }
            catch (IOException io) { plugin.getLogger().log(Level.SEVERE, "log write failed", io); }
        }
    }

    public void log(Cat cat, String msg) {
        String line = "[" + Instant.now() + "] " + msg;
        Deque<String> d = recent.get(cat);
        synchronized (d) { d.addLast(line); while (d.size() > 200) d.pollFirst(); }
        queue.offer(new Object[]{cat, line});
        if (debug) plugin.getLogger().info("[" + cat + "] " + msg);
    }

    public void queue(String m) { log(Cat.QUEUE, m); }
    public void match(String m) { log(Cat.MATCHES, m); }
    public void security(String m) { log(Cat.SECURITY, m); }
    public void npc(String m) { log(Cat.NPCS, m); }
    public void practice(String m) { log(Cat.PRACTICE, m); }

    /** Errors are never swallowed: file + console + stack trace. */
    public void error(String msg, Throwable t) {
        StringWriter sw = new StringWriter();
        if (t != null) t.printStackTrace(new PrintWriter(sw));
        log(Cat.ERRORS, msg + (t != null ? " :: " + sw : ""));
        plugin.getLogger().log(Level.SEVERE, msg, t);
    }

    public List<String> recent(Cat cat, int n) {
        Deque<String> d = recent.get(cat);
        synchronized (d) { List<String> all = new ArrayList<>(d); return all.subList(Math.max(0, all.size() - n), all.size()); }
    }

    public void close() {
        running = false;
        try { writer.join(3000); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
    }
}
