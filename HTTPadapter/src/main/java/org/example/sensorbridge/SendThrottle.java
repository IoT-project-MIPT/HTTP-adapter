package org.example.sensorbridge;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Пропускает не больше одного показания за интервал на каждое устройство. Первое показание после
 * запуска проходит сразу. После неудачной отправки следующая попытка делается через
 * {@code retryDelay}, но не позже обычного интервала. Не потокобезопасен: рассчитан на один поток чтения.
 */
public final class SendThrottle {

    private final long intervalNanos;
    private final long retryNanos;
    private final LongSupplier nanoClock;
    private final Map<String, Long> nextAt = new HashMap<>();

    public SendThrottle(Duration interval, Duration retryDelay) {
        this(interval, retryDelay, System::nanoTime);
    }

    SendThrottle(Duration interval, Duration retryDelay, LongSupplier nanoClock) {
        this.intervalNanos = interval.toNanos();
        this.retryNanos = Math.min(retryDelay.toNanos(), intervalNanos);
        this.nanoClock = nanoClock;
    }

    /** @return {@code true}, если по этому устройству пора фиксировать показание */
    public boolean due(String deviceId) {
        Long next = nextAt.get(deviceId);
        return next == null || nanoClock.getAsLong() - next >= 0;
    }

    /** Показание ушло на сервер: следующее через весь интервал. */
    public void sent(String deviceId) {
        nextAt.put(deviceId, nanoClock.getAsLong() + intervalNanos);
    }

    /** Отправка не удалась: повторить раньше, чтобы не терять целый интервал. */
    public void failed(String deviceId) {
        nextAt.put(deviceId, nanoClock.getAsLong() + retryNanos);
    }
}