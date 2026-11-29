package org.example.sensorbridge;
import com.fazecast.jSerialComm.SerialPort;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

public class Bridge {

    // 1. ID первого устройства (термометр DS18B20)
    private static final String DEVICE_1_ID = "eacb51a6-26be-4b5c-b635-3a0096b89bd9";
    // 2. ID второго устройства (BME280: температура, влажность, давление)
    private static final String DEVICE_2_ID = "d9059be3-50df-49c4-9629-12099ac06e8f";

    private static final String API_URL = "http://localhost:8082/api/telemetry";
    private static final String DEVICES_BASE_URL = "http://localhost:8082/api/devices/";

    // Если отправка не удалась, следующая попытка раньше обычного интервала
    private static final Duration RETRY_DELAY = Duration.ofSeconds(10);

    // Коды типов телеметрии согласно таблице вашей IoT Platform:
    private static final int TYPE_TEMPERATURE = 1; // Температура (°C)
    private static final int TYPE_HUMIDITY = 2;    // Влажность (%)
    private static final int TYPE_PRESSURE = 3;    // Атмосферное давление (гПа)

    public static void main(String[] args) {
        BridgeConfig config = BridgeConfig.load();
        SendThrottle throttle = new SendThrottle(config.interval(), RETRY_DELAY);
        System.out.println("Показания фиксируются раз в " + config.intervalText() + " мин");

        SerialPort[] ports = SerialPort.getCommPorts();
        if (ports.length == 0) {
            System.out.println("Ошибка: Не найдено ни одного COM-порта! Подключи плату.");
            return;
        }

        SerialPort selectedPort = null;
        for (SerialPort port : ports) {
            String name = port.getSystemPortName();
            System.out.println("Найден порт: " + name);
            if (name.contains("USB") || name.contains("ACM")) {
                selectedPort = port;
                break;
            }
        }

        if (selectedPort == null) selectedPort = ports[0];

        System.out.println("Подключаемся к порту: " + selectedPort.getSystemPortName());
        selectedPort.setBaudRate(115200);
        selectedPort.setNumDataBits(8);
        selectedPort.setNumStopBits(SerialPort.ONE_STOP_BIT);
        selectedPort.setParity(SerialPort.NO_PARITY);

        if (!selectedPort.openPort()) {
            System.out.println("Не удалось открыть порт! Закройте Монитор порта в Arduino IDE.");
            return;
        }

        System.out.println("Порт открыт! Ждем данные с датчиков...");
        HttpClient httpClient = HttpClient.newHttpClient();

        // Включаем статус ON для обоих устройств при запуске (без изменения батареи)
        updateDeviceState(httpClient, DEVICE_1_ID, "temperature sensor");
        updateDeviceState(httpClient, DEVICE_2_ID, "climate sensor");

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(selectedPort.getInputStream()))) {
            while (true) {
                try {
                    if (reader.ready()) {
                        String line = reader.readLine();
                        if (line != null && !line.trim().isEmpty()) {
                            System.out.println("Получено с платы: " + line);
                            processIncomingLine(httpClient, throttle, line.trim());
                        }
                    } else {
                        Thread.sleep(100);
                    }
                } catch (Exception e) {
                    System.out.println("Ошибка чтения строки: " + e.getMessage());
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            selectedPort.closePort();
        }
    }

    private static void processIncomingLine(HttpClient client, SendThrottle throttle, String line) {
        String deviceId;
        String payload;
        if (line.startsWith("DEV1:")) {
            // Строка вида DEV1:T=24.50
            deviceId = DEVICE_1_ID;
            payload = line.substring(5);

        } else if (line.startsWith("DEV2:")) {
            // Строка вида DEV2:T=24.60,H=45.10,P=750.20
            deviceId = DEVICE_2_ID;
            payload = line.substring(5);

        } else {
            System.out.println("ℹ️ Служебное сообщение платы: " + line);
            return;
        }

        // Плата шлёт данные чаще, чем нужно: фиксируем раз в интервал из bridge.properties
        if (!throttle.due(deviceId)) {
            return;
        }
        if (parseAndSendTelemetry(client, deviceId, payload)) {
            throttle.sent(deviceId);
        } else {
            throttle.failed(deviceId);
        }
    }

    /** @return true, если хотя бы одно значение ушло на сервер */
    private static boolean parseAndSendTelemetry(HttpClient client, String deviceId, String payload) {
        boolean sent = false;
        String[] pairs = payload.split(",");
        for (String pair : pairs) {
            String[] kv = pair.split("=");
            if (kv.length != 2) continue;

            try {
                String key = kv[0].trim();
                double value = Double.parseDouble(kv[1].trim().replace(",", "."));

                int telemetryType = switch (key) {
                    case "T" -> TYPE_TEMPERATURE;
                    case "H" -> TYPE_HUMIDITY;
                    case "P" -> TYPE_PRESSURE;
                    default -> -1;
                };

                // Переводим давление с платы (мм рт. ст.) в гПа для вашего сервера
                if (telemetryType == TYPE_PRESSURE) {
                    value = value * 1.33322;
                }

                if (telemetryType != -1) {
                    sent |= sendToBackend(client, deviceId, telemetryType, value);
                }
            } catch (NumberFormatException e) {
                System.out.println("❌ Не удалось прочитать число из: " + pair);
            }
        }
        return sent;
    }

    private static void updateDeviceState(HttpClient client, String deviceId, String defaultName) {
        try {
            String deviceUrl = DEVICES_BASE_URL + deviceId;

            HttpRequest getRequest = HttpRequest.newBuilder()
                    .uri(URI.create(deviceUrl))
                    .GET()
                    .build();
            HttpResponse<String> getResponse = client.send(getRequest, HttpResponse.BodyHandlers.ofString());

            if (getResponse.statusCode() != 200) {
                System.out.println("⚠️ Не удалось получить данные устройства " + deviceId + ": " + getResponse.statusCode());
                return;
            }

            String body = getResponse.body();
            String userId = extractJsonField(body, "userId");
            String manufacturer = extractJsonField(body, "manufacturer");
            String deviceName = extractJsonField(body, "name");

            // Передаём только актуальные поля без batteryLevel
            String json = String.format(
                    "{\"name\":\"%s\",\"userId\":%s,\"manufacturer\":%s,\"state\":\"ON\"}",
                    deviceName != null ? deviceName : defaultName,
                    userId != null ? "\"" + userId + "\"" : "null",
                    manufacturer != null ? "\"" + manufacturer + "\"" : "null"
            );

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(deviceUrl))
                    .header("Content-Type", "application/json")
                    .PUT(HttpRequest.BodyPublishers.ofString(json))
                    .build();

            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200) {
                System.out.printf("✅ Устройство [%s...]: статус ON%n", deviceId.substring(0, 8));
            } else {
                System.out.println("⚠️ Не удалось обновить статус. Код: " + response.statusCode() + " " + response.body());
            }
        } catch (Exception e) {
            System.out.println("❌ Ошибка обновления статуса: " + e.getMessage());
        }
    }

    private static String extractJsonField(String json, String field) {
        String key = "\"" + field + "\":";
        int start = json.indexOf(key);
        if (start == -1) return null;
        start += key.length();
        if (json.startsWith("null", start)) return null;
        if (json.startsWith("\"", start)) {
            int end = json.indexOf("\"", start + 1);
            return json.substring(start + 1, end);
        }
        return null;
    }

    private static boolean sendToBackend(HttpClient client, String deviceId, int telemetryType, double value) {
        try {
            String json = String.format(Locale.US,
                    "{\"deviceId\":\"%s\",\"time\":\"%s\",\"telemetryType\":%d,\"value\":%.2f}",
                    deviceId, Instant.now().toString(), telemetryType, value
            );

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(API_URL))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();

            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

            boolean ok = response.statusCode() == 202 || response.statusCode() == 200;
            if (ok) {
                System.out.printf("✅ Отправлено [%s... | type=%d]: %.2f%n", deviceId.substring(0, 8), telemetryType, value);
            } else {
                System.out.println("⚠️ Ошибка сервера: " + response.statusCode() + " " + response.body());
            }
            return ok;

        } catch (Exception e) {
            System.out.println("❌ Ошибка отправки: " + e.getClass().getSimpleName() + " - " + e.getMessage());
            return false;
        }
    }
}