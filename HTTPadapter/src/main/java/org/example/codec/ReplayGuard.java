package org.example.codec;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Защита от повторной отправки: помнит пары deviceId + messageId в течение TTL.
 * Хранит в памяти: после перезапуска забывает, на нескольких экземплярах адаптера не работает.
 */
public class ReplayGuard {

    private final ConcurrentHashMap<String, Long> seen = new ConcurrentHashMap<>();
    private final long ttlMillis;
    private volatile long lastPurge = System.currentTimeMillis();

    /**
     * @param ttl как долго помнить messageId
     */
    public ReplayGuard(Duration ttl) {
        this.ttlMillis = ttl.toMillis();
    }

    /**
     * Запоминает пару на TTL. Запись с истёкшим сроком считается новой.
     *
     * @return {@code true}, если сообщение новое; {@code false}, если такой messageId
     * от этого устройства уже был в пределах TTL
     */
    public boolean register(String deviceId, long messageId) {
        long now = System.currentTimeMillis();
        purgeIfDue(now);

        String key = deviceId + ":" + messageId;
        long expiresAt = now + ttlMillis;

        Long previous = seen.putIfAbsent(key, expiresAt);
        if (previous == null) {
            return true;
        }
        if (previous < now) {          // запись уже просрочена - считаем сообщение новым
            seen.put(key, expiresAt);
            return true;
        }
        return false;
    }

    /** Удаляет просроченные записи, не чаще раза в минуту. */
    private void purgeIfDue(long now) {
        if (now - lastPurge < 60_000) {
            return;
        }
        lastPurge = now;
        seen.values().removeIf(expiresAt -> expiresAt < now);
    }
}
