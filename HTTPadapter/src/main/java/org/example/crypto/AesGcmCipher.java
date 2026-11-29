package org.example.crypto;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;


/**
 * AES-256-GCM. Формат шифртекста: 12 байт IV, затем данные и 16-байтный тег.
 * IV случайный для каждого сообщения.
 */
public class AesGcmCipher {

    private static final int KEY_BYTES = 32;   // 256 бит
    private static final int IV_BYTES = 12;    // рекомендуемый размер для GCM
    private static final int TAG_BITS = 128;

    private final SecretKey key;
    private final SecureRandom random = new SecureRandom();

    /**
     * @param keyBytes ровно 32 байта
     * @throws IllegalArgumentException если длина ключа другая
     */
    public AesGcmCipher(byte[] keyBytes) {
        if (keyBytes.length != KEY_BYTES) {
            throw new IllegalArgumentException("AES-256 key must be exactly 32 bytes");
        }
        this.key = new SecretKeySpec(keyBytes, "AES");
    }

    /**
     * Берёт ключ из переменной {@code IOT_AES_KEY} (Base64). Если она не задана, использует
     * встроенный тестовый ключ и пишет предупреждение в stderr: только для разработки.
     */
    public static AesGcmCipher fromEnv() {
        String value = System.getenv("IOT_AES_KEY");
        if (value == null || value.isBlank()) {

            System.err.println("WARNING: IOT_AES_KEY is not set, using a built-in DEV key. Never use it in production.");
            value = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
        }
        return new AesGcmCipher(Base64.getDecoder().decode(value.trim()));
    }

    /**
     * @return новый случайный ключ в Base64, подходит для {@code IOT_AES_KEY}
     */
    public static String generateKey() throws GeneralSecurityException {
        KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        return Base64.getEncoder().encodeToString(generator.generateKey().getEncoded());
    }

    /**
     * Шифрует со случайным IV.
     *
     * @param aad не шифруется, но защищён тегом, см. {@link org.example.codec.Aad}
     * @return IV + шифртекст + тег
     */
    public byte[] encrypt(byte[] plain, byte[] aad) throws GeneralSecurityException {
        byte[] iv = new byte[IV_BYTES];
        random.nextBytes(iv);

        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
        cipher.updateAAD(aad);
        byte[] encrypted = cipher.doFinal(plain);
        byte[] result = new byte[IV_BYTES + encrypted.length];
        System.arraycopy(iv, 0, result, 0, IV_BYTES);
        System.arraycopy(encrypted, 0, result, IV_BYTES, encrypted.length);
        return result;
    }

    /**
     * Расшифровывает и проверяет тег.
     *
     * @throws GeneralSecurityException если данных меньше, чем IV и тег, данные или {@code aad}
     * изменены, или ключ другой
     */
    public byte[] decrypt(byte[] data, byte[] aad) throws GeneralSecurityException {
        if (data.length < IV_BYTES + TAG_BITS / 8) {
            throw new GeneralSecurityException("message is too short");
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, data, 0, IV_BYTES));
        cipher.updateAAD(aad);
        return cipher.doFinal(data, IV_BYTES, data.length - IV_BYTES);
    }
}
