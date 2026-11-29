package org.example.client;

import org.example.config.AdapterConfig;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

/** Пересылает расшифрованную телеметрию в IoT Core по HTTP. */
public class IotCoreClient{

    private static final HttpClient CORE_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    /**
     * Отправляет {@code POST} с телеметрией на {@link AdapterConfig#CORE_URL}.
     * Идентификатор устройства уходит в заголовке {@code X-Device-Id}. Таймаут запроса 5 с.
     *
     * @return ответ IoT Core; при сетевой ошибке или таймауте завершается исключением
     */
    public CompletableFuture<HttpResponse<String>> send(String deviceId, byte[] body) {
        HttpRequest coreReq = HttpRequest.newBuilder(URI.create(AdapterConfig.CORE_URL))
                .timeout(Duration.ofSeconds(5))
                .header("Content-Type", "application/json")
                .header("X-Device-Id", deviceId)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();

        return CORE_CLIENT.sendAsync(coreReq, HttpResponse.BodyHandlers.ofString());
    }
}