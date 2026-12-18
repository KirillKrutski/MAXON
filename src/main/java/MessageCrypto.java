import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** v1:base64(nonce[12] || ciphertext || tag[16]). */
final class MessageCrypto {
    private static final String VERSION = "v1:";
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec key;

    MessageCrypto(byte[] bytes) {
        if (bytes.length != 32) throw new IllegalArgumentException("Expected 32-byte Fluppy message key");
        key = new SecretKeySpec(bytes, "AES");
    }

    private Cipher cipher(int mode, byte[] nonce, int id, int chat, int sender) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, nonce));
        // Привязка шифротекста к сообщению, чату и отправителю.
        cipher.updateAAD(ByteBuffer.allocate(16).putInt(1).putInt(id).putInt(chat).putInt(sender).array());
        return cipher;
    }

    String encrypt(int id, int chat, int sender, String text) {
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        try {
            byte[] encrypted = cipher(Cipher.ENCRYPT_MODE, nonce, id, chat, sender)
                    .doFinal(text.getBytes(StandardCharsets.UTF_8));
            byte[] record = ByteBuffer.allocate(nonce.length + encrypted.length).put(nonce).put(encrypted).array();
            return VERSION + Base64.getEncoder().encodeToString(record);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Message encryption failed", ex);
        }
    }

    String decrypt(int id, int chat, int sender, String record) {
        if (record == null || !record.startsWith(VERSION)) throw new IllegalStateException("Invalid message format");
        try {
            byte[] bytes = Base64.getDecoder().decode(record.substring(VERSION.length()));
            if (bytes.length < NONCE_BYTES + TAG_BITS / 8) throw new IllegalArgumentException();
            byte[] nonce = new byte[NONCE_BYTES];
            System.arraycopy(bytes, 0, nonce, 0, NONCE_BYTES);
            byte[] plain = cipher(Cipher.DECRYPT_MODE, nonce, id, chat, sender)
                    .doFinal(bytes, NONCE_BYTES, bytes.length - NONCE_BYTES);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw new IllegalStateException("Message authentication failed. Verify the Fluppy key and database.");
        }
    }
}
