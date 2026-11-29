package org.example.sensorbridge;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Properties;

/**
 * Настройки моста из файла {@code bridge.properties}; другой путь задаётся ключом JVM
 * {@code -Dbridge.config=путь}. Если файла нет или значение неверное, берётся значение по умолчанию.
 */
public final class BridgeConfig {

    /** Как часто фиксировать показания каждого устройства, в минутах. */
    static final String INTERVAL_KEY = "telemetry.interval.minutes";
    static final double DEFAULT_INTERVAL_MINUTES = 5;
    static final double MAX_INTERVAL_MINUTES = 24 * 60;

    private final double intervalMinutes;

    private BridgeConfig(double intervalMinutes) {
        this.intervalMinutes = intervalMinutes;
    }

    public static BridgeConfig load() {
        return load(Path.of(System.getProperty("bridge.config", "bridge.properties")));
    }

    static BridgeConfig load(Path path) {
        Properties props = new Properties();
        if (Files.isRegularFile(path)) {
            try (Reader in = new InputStreamReader(Files.newInputStream(path), StandardCharsets.UTF_8)) {
                props.load(in);
            } catch (IOException e) {
                System.out.println("⚠️ Не удалось прочитать " + path + ": " + e.getMessage()
                        + ". Используем значения по умолчанию.");
            }
        } else {
            System.out.println("ℹ️ Файл настроек " + path + " не найден, используем значения по умолчанию.");
        }
        return new BridgeConfig(parseMinutes(props.getProperty(INTERVAL_KEY)));
    }

    /**
     * @return интервал в минутах: число больше 0 и не больше 1440 (дробное можно, запятая тоже);
     * при пустом или неверном значении {@value #DEFAULT_INTERVAL_MINUTES}
     */
    static double parseMinutes(String raw) {
        if (raw == null || raw.isBlank()) {
            return DEFAULT_INTERVAL_MINUTES;
        }
        try {
            double minutes = Double.parseDouble(raw.trim().replace(',', '.'));
            if (minutes > 0 && minutes <= MAX_INTERVAL_MINUTES) {   // NaN и бесконечность не проходят
                return minutes;
            }
        } catch (NumberFormatException ignored) {
            // сообщение ниже
        }
        System.out.println("⚠️ " + INTERVAL_KEY + "=" + raw + " неверно (нужно число больше 0 и не больше "
                + (long) MAX_INTERVAL_MINUTES + "), берём " + (long) DEFAULT_INTERVAL_MINUTES + " мин.");
        return DEFAULT_INTERVAL_MINUTES;
    }

    public Duration interval() {
        return Duration.ofMillis(Math.max(1, Math.round(intervalMinutes * 60_000)));
    }

    /** Интервал для вывода в консоль: «5», «0.5». */
    public String intervalText() {
        return intervalMinutes == Math.rint(intervalMinutes)
                ? String.valueOf((long) intervalMinutes)
                : String.valueOf(intervalMinutes);
    }
}