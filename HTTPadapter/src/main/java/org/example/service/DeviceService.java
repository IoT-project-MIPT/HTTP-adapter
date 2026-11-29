package org.example.service;

import org.example.client.IotCoreClient;

import java.net.http.HttpResponse;
import java.util.concurrent.CompletableFuture;

/** Прослойка между обработчиком запросов и клиентом IoT Core. */
public class DeviceService {

    private final IotCoreClient repository;

    public DeviceService(IotCoreClient repository) {
        this.repository = repository;
    }

    /**
     * Пересылает тело запроса в IoT Core.
     *
     * @return ответ IoT Core
     */
    public CompletableFuture<HttpResponse<String>> forward(String deviceId, byte[] body) {
        return repository.send(deviceId, body);
    }
}
