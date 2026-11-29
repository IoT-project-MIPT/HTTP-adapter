package org.example.codec;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.zip.CRC32;

/**
 * CRC-32 для обнаружения случайных искажений при передаче.
 * От намеренной подделки не защищает, это делает AES-GCM.
 */
public final class Checksum {

    private Checksum() {
    }

    /**
     * @return CRC-32 в виде 8 hex-символов в нижнем регистре
     */
    public static String crc32Hex(byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(data, 0, data.length);
        return String.format("%08x", crc.getValue());
    }

    /**
     * Сравнивает CRC-32 данных с ожидаемым. Регистр и пробелы по краям не важны.
     *
     * @return {@code false}, если {@code expectedHex} равен {@code null}
     */
    public static boolean matches(byte[] data, String expectedHex) {
        if (expectedHex == null) {
            return false;
        }
        byte[] expected = expectedHex.trim().toLowerCase().getBytes(StandardCharsets.UTF_8);
        byte[] actual = crc32Hex(data).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, actual);
    }
}