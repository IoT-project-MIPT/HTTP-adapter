package org.example.config;

/** Настройки адаптера из переменных окружения. */
public class AdapterConfig {

    /** Порт адаптера, переменная {@code PORT}, по умолчанию 8080. */
    public static final int PORT = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));

    /** Адрес IoT Core, переменная {@code IOT_CORE_URL}. По умолчанию тестовый httpbin.org. */
    public static final String CORE_URL = System.getenv().getOrDefault("IOT_CORE_URL", "https://httpbin.org/post");

    /** Максимальный размер тела запроса, байт (1 МиБ). */
    public static final int MAX_BODY = 1024 * 1024;
    private AdapterConfig() {
    }
}
