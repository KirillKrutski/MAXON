import java.security.SecureRandom;
import java.util.Base64;

public class MessageCryptoTest {
    private static void mustReject(Runnable operation) {
        try {
            operation.run();
        } catch (IllegalStateException expected) {
            return;
        }
        throw new AssertionError("Invalid ciphertext accepted");
    }

    public static void main(String[] args) {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        MessageCrypto crypto = new MessageCrypto(bytes);
        for (String text : new String[]{"", "v1:проверка 🔑", "Первая строка\nВторая строка", "я".repeat(8192)}) {
            String encoded = crypto.encrypt(1, 2, 3, text);
            if (!crypto.decrypt(1, 2, 3, encoded).equals(text)) throw new AssertionError();
            if (encoded.equals(crypto.encrypt(1, 2, 3, text))) throw new AssertionError("Repeated nonce");
            mustReject(() -> crypto.decrypt(2, 2, 3, encoded));
            mustReject(() -> crypto.decrypt(1, 4, 3, encoded));
            mustReject(() -> crypto.decrypt(1, 2, 5, encoded));
            mustReject(() -> new MessageCrypto(new byte[32]).decrypt(1, 2, 3, encoded));
            byte[] data = Base64.getDecoder().decode(encoded.substring(3));
            data[data.length - 1] ^= 1;
            mustReject(() -> crypto.decrypt(1, 2, 3, "v1:" + Base64.getEncoder().encodeToString(data)));
        }
        mustReject(() -> crypto.decrypt(1,2,3,"v1:bad"));
        mustReject(() -> crypto.decrypt(1,2,3,"plaintext"));
        System.out.println("Fluppy AES-GCM self-test OK");
    }
}
