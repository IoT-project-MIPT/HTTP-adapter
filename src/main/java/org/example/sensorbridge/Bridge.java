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
import java.util.UUID;

public class Bridge {

    private static final String CORE_URL = System.getenv()
            .getOrDefault("BRIDGE_CORE_URL", "http://localhost:8082").replaceAll("/+$", "");
    private static final String API_URL = CORE_URL + "/api/telemetry";

    // Если отправка не удалась, следующая попытка раньше обычного интервала
    private static final Duration RETRY_DELAY = Duration.ofSeconds(10);

    // Коды типов телеметрии согласно таблице вашей IoT Platform:
    private static final int TYPE_TEMPERATURE = 1; // Температура (°C)
    private static final int TYPE_HUMIDITY = 2;    // Влажность (%)
    private static final int TYPE_PRESSURE = 3;    // Атмосферное давление (гПа)

    public static void main(String[] args) {
        BridgeConfig config = BridgeConfig.load();
        if (config.device1() == null && config.device2() == null) {
            throw new IllegalArgumentException("Укажите device.1.id или device.2.id в bridge.properties");
        }
        SendThrottle throttle = new SendThrottle(config.interval(), RETRY_DELAY);
        System.out.println("Показания фиксируются раз в " + config.intervalText() + " мин");

        String portOverride = System.getenv("BRIDGE_SERIAL_PORT");
        SerialPort selectedPort;
        if (portOverride != null && !portOverride.isBlank()) {
            selectedPort = SerialPort.getCommPort(portOverride);
        } else {
            SerialPort[] ports = SerialPort.getCommPorts();
            if (ports.length == 0) {
                System.out.println("Последовательный порт не найден. Подключите плату или задайте BRIDGE_SERIAL_PORT.");
                return;
            }
            selectedPort = ports[0];
            for (SerialPort port : ports) {
                String name = port.getSystemPortName();
                if (name.contains("USB") || name.contains("ACM")) {
                    selectedPort = port;
                    break;
                }
            }
        }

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
        HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(selectedPort.getInputStream()))) {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    if (reader.ready()) {
                        String line = reader.readLine();
                        if (line == null) break;
                        if (!line.isBlank()) {
                            System.out.println("Получено с платы: " + line);
                            processIncomingLine(httpClient, config, throttle, line.trim());
                        }
                    } else {
                        Thread.sleep(100);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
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

    static void processIncomingLine(HttpClient client, BridgeConfig config, SendThrottle throttle, String line) {
        UUID deviceId;
        String payload;
        if (line.startsWith("DEV1:")) {
            // Строка вида DEV1:T=24.50
            deviceId = config.device1();
            payload = line.substring(5);

        } else if (line.startsWith("DEV2:")) {
            // Строка вида DEV2:T=24.60,H=45.10,P=750.20
            deviceId = config.device2();
            payload = line.substring(5);

        } else {
            System.out.println("ℹ️ Служебное сообщение платы: " + line);
            return;
        }

        // Плата шлёт данные чаще, чем нужно: фиксируем раз в интервал из bridge.properties
        if (deviceId == null || !throttle.due(deviceId.toString())) {
            return;
        }
        if (parseAndSendTelemetry(client, deviceId.toString(), payload)) {
            throttle.sent(deviceId.toString());
        } else {
            throttle.failed(deviceId.toString());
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

    private static boolean sendToBackend(HttpClient client, String deviceId, int telemetryType, double value) {
        try {
            String json = String.format(Locale.US,
                    "{\"deviceId\":\"%s\",\"time\":\"%s\",\"telemetryType\":%d,\"value\":%.2f}",
                    deviceId, Instant.now().toString(), telemetryType, value
            );

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(API_URL))
                    .timeout(Duration.ofSeconds(5))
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

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception e) {
            System.out.println("❌ Ошибка отправки: " + e.getClass().getSimpleName() + " - " + e.getMessage());
            return false;
        }
    }
}