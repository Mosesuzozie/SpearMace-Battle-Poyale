package com.kings.battleroyale.combat;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Remembers who last hurt whom, for kill credit on falls/disconnects (mace + knockback deaths). */
public final class CombatTracker {
    public record Hit(UUID attacker, String weapon, long at) {}
    private final Map<UUID, Hit> last = new ConcurrentHashMap<>();

    public void record(UUID victim, UUID attacker, String weapon) { last.put(victim, new Hit(attacker, weapon, System.currentTimeMillis())); }

    public Hit last(UUID victim, long maxAgeMs) {
        Hit h = last.get(victim);
        return h != null && System.currentTimeMillis() - h.at() <= maxAgeMs ? h : null;
    }

    public void clear(UUID id) { last.remove(id); }
}
