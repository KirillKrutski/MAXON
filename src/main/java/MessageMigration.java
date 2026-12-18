import java.sql.*;
import java.util.Objects;

final class MessageMigration {
    private static final String PROBE = "fluppy/messages/v1";
    private static final String ROWS = "SELECT id, chat_id, sender_id, content FROM messages ORDER BY id";

    static void run(Connection db, MessageCrypto crypto) throws SQLException {
        db.setAutoCommit(false);
        try (Statement sql = db.createStatement()) {
            sql.execute("SET LOCAL lock_timeout = '15s'");
            sql.execute("LOCK TABLE messages IN ACCESS EXCLUSIVE MODE");
            // Старый текст тоже может начинаться с v1:. Ориентируемся на запись о миграции.
            sql.execute("""
                    CREATE TABLE IF NOT EXISTS fluppy_message_crypto (
                        version integer PRIMARY KEY CHECK (version=1), key_check text NOT NULL
                    )
                    """);
            String probe;
            try (ResultSet rs = sql.executeQuery("SELECT key_check FROM fluppy_message_crypto WHERE version=1")) {
                probe = rs.next() ? rs.getString(1) : null;
            }
            if (probe == null) {
                try (ResultSet rs = sql.executeQuery("""
                        SELECT 1 FROM pg_constraint WHERE conrelid = 'messages'::regclass
                        AND conname = 'fluppy_ciphertext_v1'
                        """)) {
                    if (rs.next()) throw new SQLException("Missing encryption metadata; aborting migration");
                }
                int migrated = migrateRows(db, crypto);
                sql.execute("""
                        ALTER TABLE messages ADD CONSTRAINT fluppy_ciphertext_v1
                        CHECK (content IS NOT NULL AND left(content,3) = 'v1:' AND length(content) >= 43)
                        """);
                try (PreparedStatement save = db.prepareStatement("INSERT INTO fluppy_message_crypto VALUES (1, ?)")) {
                    save.setString(1, crypto.encrypt(0, 0, 0, PROBE));
                    save.executeUpdate();
                }
                db.commit();
                System.out.println("Fluppy AES-GCM: migrated and verified " + migrated + " messages");
            } else {
                if (!PROBE.equals(crypto.decrypt(0, 0, 0, probe))) throw new SQLException("Invalid encryption key");
                db.commit();
                System.out.println("Fluppy AES-GCM: key verified");
            }
        } catch (SQLException | RuntimeException e) {
            db.rollback();
            throw e;
        }
    }

    private static int migrateRows(Connection db, MessageCrypto crypto) throws SQLException {
        int count = 0;
        try (Statement scan = db.createStatement();
             PreparedStatement update = db.prepareStatement("UPDATE messages SET content=? WHERE id=? RETURNING content")) {
            scan.setFetchSize(200);
            try (ResultSet rs = scan.executeQuery(ROWS)) {
                while (rs.next()) {
                    int id = rs.getInt(1), chat = rs.getInt(2), sender = rs.getInt(3);
                    String text = Objects.toString(rs.getString(4), "");
                    update.setString(1, crypto.encrypt(id, chat, sender, text));
                    update.setInt(2, id);
                    try (ResultSet saved = update.executeQuery()) {
                        if (!saved.next() || !text.equals(crypto.decrypt(id, chat, sender, saved.getString(1)))) {
                            throw new SQLException("Message migration verification failed");
                        }
                    }
                    count++;
                }
            }
        }
        return count;
    }
}
