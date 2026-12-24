import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.sql.*;
import java.util.*;
import javax.sql.DataSource;
import com.zaxxer.hikari.HikariDataSource;
import com.fasterxml.jackson.databind.ObjectMapper;
import at.favre.lib.crypto.bcrypt.BCrypt;
import io.javalin.http.Context;
import io.javalin.http.UploadedFile;
import org.jetbrains.annotations.NotNull;

public class DatabaseService {
    private static DataSource dataSource;
    private static final MessageCrypto messageCrypto = loadMessageKey();

    private static MessageCrypto loadMessageKey() {
        try {
            byte[] key = Files.readAllBytes(Paths.get("/run/fluppy/messages.key"));
            try {
                return new MessageCrypto(key);
            } finally {
                Arrays.fill(key, (byte) 0);
            }
        } catch (java.io.IOException e) {
            throw new IllegalStateException("Missing Fluppy messages.key; restore the original key", e);
        }
    }

    public static void initializeMessages() throws SQLException {
        try (Connection db = getConnection()) {
            MessageMigration.run(db, messageCrypto);
        }
    }

    private static final ObjectMapper objectMapper = new ObjectMapper();
    private static final BCrypt.Hasher bcryptHasher = BCrypt.withDefaults();
    private static final BCrypt.Verifyer bcryptVerifyer = BCrypt.verifyer();

    static {
        HikariDataSource ds = new HikariDataSource();
        ds.setJdbcUrl(System.getenv("DB_URL"));
        ds.setUsername(System.getenv("DB_USER"));
        ds.setPassword(System.getenv("DB_PASSWORD"));
        ds.setMaximumPoolSize(10);
        dataSource = ds;
    }

    public static Connection getConnection() throws SQLException {
        return dataSource.getConnection();
    }

    static void initializeLoginAttempts() throws SQLException {
        try (Connection db = getConnection(); Statement statement = db.createStatement()) {
            statement.execute("""
                    ALTER TABLE users ADD COLUMN IF NOT EXISTS login_failures smallint NOT NULL DEFAULT 0,
                                      ADD COLUMN IF NOT EXISTS last_login_failure timestamptz
                    """);
        }
    }

    static final int LOGIN_LIMIT = 6;
    record LoginResult(User user, int failures, int retrySeconds) {}

    static LoginResult login(String username, String password) throws SQLException {
        String sql = """
                SELECT *, ceil(extract(epoch FROM last_login_failure + interval '24 hours'
                        - clock_timestamp()))::bigint AS remaining
                FROM users WHERE username = ? FOR UPDATE
                """;
        try (Connection db = getConnection()) {
            db.setAutoCommit(false);
            try (PreparedStatement query = db.prepareStatement(sql)) {
                query.setString(1, username);
                try (ResultSet row = query.executeQuery()) {
                    if (!row.next()) {
                        db.rollback();
                        return new LoginResult(null, 0, 0);
                    }
                    long remaining = row.getLong("remaining");
                    int failures = remaining > 0 ? row.getInt("login_failures") : 0;
                    if (failures >= LOGIN_LIMIT) {
                        db.rollback();
                        return new LoginResult(null, failures, (int) remaining);
                    }
                    boolean valid = bcryptVerifyer.verify(password.toCharArray(), row.getString("password").toCharArray()).verified;
                    User user = valid ? mapUser(row) : null;
                    failures = valid ? 0 : failures + 1;
                    if (!valid || row.getInt("login_failures") != 0) {
                        String update = """
                                UPDATE users SET login_failures = ?,
                                    last_login_failure = CASE WHEN ? THEN NULL ELSE clock_timestamp() END
                                WHERE id = ?
                                """;
                        try (PreparedStatement save = db.prepareStatement(update)) {
                            save.setInt(1, failures);
                            save.setBoolean(2, valid);
                            save.setInt(3, row.getInt("id"));
                            save.executeUpdate();
                        }
                    }
                    db.commit();
                    return new LoginResult(user, failures, failures >= LOGIN_LIMIT ? 86400 : 0);
                }
            } catch (SQLException | RuntimeException e) {
                db.rollback();
                throw e;
            }
        }
    }

    public static User verifyCredentials(String username, String password) {
        String sql = "SELECT * FROM users WHERE username = ?";
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, username);
            ResultSet rs = stmt.executeQuery();

            if (rs.next()) {
                String storedHash = rs.getString("password");
                if (bcryptVerifyer.verify(password.toCharArray(), storedHash.toCharArray()).verified) {
                    return mapUser(rs);
                }
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return null;
    }

    public static boolean registerUser(String username, String password, String email) {
        String checkSql = "SELECT id FROM users WHERE username = ? OR email = ?";
        String insertSql = "INSERT INTO users (username, password, email) VALUES (?, ?, ?)";

        try (Connection conn = getConnection();
             PreparedStatement checkStmt = conn.prepareStatement(checkSql)) {
            checkStmt.setString(1, username);
            checkStmt.setString(2, email);

            try (ResultSet rs = checkStmt.executeQuery()) {
                if (rs.next()) {
                    return false;
                }
            }

            String hashedPassword = bcryptHasher.hashToString(12, password.toCharArray());

            try (PreparedStatement insertStmt = conn.prepareStatement(insertSql)) {
                insertStmt.setString(1, username);
                insertStmt.setString(2, hashedPassword);
                insertStmt.setString(3, email);

                return insertStmt.executeUpdate() > 0;
            }
        } catch (SQLException e) {
            e.printStackTrace();
            return false;
        }
    }

    public static List<User> searchUsers(String query) {
        List<User> users = new ArrayList<>();
        String sql = "SELECT * FROM users WHERE username ILIKE ? AND role = 'USER'";
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, "%" + query + "%");
            ResultSet rs = stmt.executeQuery();
            while (rs.next()) {
                users.add(mapUser(rs));
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return users;
    }

    public static User getUserById(int userId) {
        String sql = "SELECT * FROM users WHERE id = ?";
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, userId);
            ResultSet rs = stmt.executeQuery();
            if (rs.next()) {
                return mapUser(rs);
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return null;
    }

    public static List<User> getUserContacts(int userId) {
        List<User> contacts = new ArrayList<>();
        String sql = "SELECT u.* FROM users u " +
                "JOIN contacts c ON u.id = c.contact_id " +
                "WHERE c.user_id = ?";
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, userId);
            ResultSet rs = stmt.executeQuery();
            while (rs.next()) {
                contacts.add(mapUser(rs));
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return contacts;
    }

    public static boolean addContact(int userId, int contactId) {
        String sql = "INSERT INTO contacts (user_id, contact_id) VALUES (?, ?)";
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, userId);
            stmt.setInt(2, contactId);
            return stmt.executeUpdate() > 0;
        } catch (SQLException e) {
            e.printStackTrace();
            return false;
        }
    }

    public static List<Chat> getUserChats(int userId) {
        List<Chat> chats = new ArrayList<>();
        String sql = "SELECT c.*, cp.cleared_through FROM chats c " +
                "JOIN chat_participants cp ON c.id = cp.chat_id " +
                "WHERE cp.user_id = ? ORDER BY c.created_at DESC";
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, userId);
            ResultSet rs = stmt.executeQuery();
            while (rs.next()) {
                Chat chat = mapChat(rs);
                chat.setParticipants(getChatParticipants(chat.getId()));
                chat.setLastMessage(getLastMessage(chat.getId(), rs.getInt("cleared_through")));
                chats.add(chat);
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return chats;
    }

    public static int createPrivateChat(int user1Id, int user2Id) {
        String checkSql = "SELECT c.id FROM chats c " +
                "JOIN chat_participants cp1 ON c.id = cp1.chat_id " +
                "JOIN chat_participants cp2 ON c.id = cp2.chat_id " +
                "WHERE c.is_group = false AND cp1.user_id = ? AND cp2.user_id = ?";

        String insertSql = "INSERT INTO chats (is_group, created_by) VALUES (false, ?) RETURNING id";

        try (Connection conn = getConnection();
             PreparedStatement checkStmt = conn.prepareStatement(checkSql);
             PreparedStatement insertStmt = conn.prepareStatement(insertSql)) {
            checkStmt.setInt(1, user1Id);
            checkStmt.setInt(2, user2Id);
            ResultSet rs = checkStmt.executeQuery();

            if (rs.next()) {
                return rs.getInt("id");
            }

            insertStmt.setInt(1, user1Id);
            rs = insertStmt.executeQuery();

            if (rs.next()) {
                int chatId = rs.getInt(1);
                addParticipantToChat(chatId, user1Id);
                addParticipantToChat(chatId, user2Id);
                return chatId;
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return -1;
    }

    public static List<Map<String, Object>> getGroups(int userId) throws SQLException {
        String sql = """
                SELECT c.id, c.name, count(*) AS members
                FROM chats c JOIN chat_participants p ON p.chat_id = c.id
                WHERE c.is_group AND EXISTS (
                    SELECT 1 FROM chat_participants me WHERE me.chat_id = c.id AND me.user_id = ?)
                GROUP BY c.id ORDER BY c.id DESC
                """;
        List<Map<String, Object>> groups = new ArrayList<>();
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, userId);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    groups.add(Map.of("id", rs.getInt("id"), "name", rs.getString("name"),
                            "count", rs.getInt("members")));
                }
            }
        }
        return groups;
    }

    public static int createGroupChat(String name, int createdBy, List<Integer> participantIds) {
        String sql = "INSERT INTO chats (name, is_group, created_by) VALUES (?, true, ?) RETURNING id";
        try (Connection conn = getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, name);
            stmt.setInt(2, createdBy);
            ResultSet rs = stmt.executeQuery();

            if (rs.next()) {
                int chatId = rs.getInt(1);
                addParticipantToChat(chatId, createdBy);
                for (int participantId : participantIds) {
                    addParticipantToChat(chatId, participantId);
                }

                return chatId;
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return -1;
    }

    private static void addParticipantToChat(int chatId, int userId) {
        String sql = "INSERT INTO chat_participants (chat_id, user_id) VALUES (?, ?)";
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, chatId);
            stmt.setInt(2, userId);
            stmt.executeUpdate();
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }

    private static List<User> getChatParticipants(int chatId) {
        List<User> participants = new ArrayList<>();
        String sql = "SELECT u.* FROM users u " +
                "JOIN chat_participants cp ON u.id = cp.user_id " +
                "WHERE cp.chat_id = ?";
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, chatId);
            ResultSet rs = stmt.executeQuery();
            while (rs.next()) {
                participants.add(mapUser(rs));
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return participants;
    }

    static String messagePreview(int messageId, int chatId, int senderId, String ciphertext) {
        String text = messageCrypto.decrypt(messageId, chatId, senderId, ciphertext);
        return text.codePointCount(0, text.length()) > 120 ? text.substring(0, text.offsetByCodePoints(0, 120)) + "…" : text;
    }

    public static boolean isChatMember(int chatId, int userId) throws SQLException {
        String sql = "SELECT 1 FROM chat_participants WHERE chat_id = ? AND user_id = ?";
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, chatId);
            stmt.setInt(2, userId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next();
            }
        }
    }

    public record Attachment(String name, String type, String url, long size) {}

    // Только участники могут отправлять сообщения. Цитата должна быть из того же чата.
    public static int sendMessage(int chatId, int senderId, String content, Integer replyToId,
                                  Attachment file) throws SQLException {
        String sql = """
                INSERT INTO messages (chat_id, sender_id, content, reply_to_id,
                                      has_file, file_name, file_type, file_url, file_size, id)
                SELECT cp.chat_id, cp.user_id, ?, ?, ?, ?, ?, ?, ?, ?
                  FROM chat_participants cp
                 WHERE cp.chat_id = ? AND cp.user_id = ?
                   AND (?::integer IS NULL OR EXISTS (
                       SELECT 1 FROM messages target
                        WHERE target.id = ? AND target.chat_id = cp.chat_id AND target.id > cp.cleared_through AND NOT target.is_deleted))
                RETURNING id
                """;
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            // ID сообщения входит в данные аутентификации AES-GCM.
            int id;
            try (Statement seq = conn.createStatement();
                 ResultSet next = seq.executeQuery("SELECT nextval(pg_get_serial_sequence('messages','id'))")) {
                next.next();
                id = next.getInt(1);
            }
            stmt.setString(1, messageCrypto.encrypt(id, chatId, senderId, content));
            stmt.setObject(2, replyToId, Types.INTEGER);
            stmt.setBoolean(3, file != null);
            stmt.setString(4, file == null ? null : file.name());
            stmt.setString(5, file == null ? null : file.type());
            stmt.setString(6, file == null ? null : file.url());
            stmt.setLong(7, file == null ? 0 : file.size());
            stmt.setInt(8, id);
            stmt.setInt(9, chatId);
            stmt.setInt(10, senderId);
            stmt.setObject(11, replyToId, Types.INTEGER);
            stmt.setObject(12, replyToId, Types.INTEGER);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? rs.getInt(1) : -1;
            }
        }
    }

    public static Attachment getAttachment(String url, int userId) throws SQLException {
        String sql = """
                SELECT m.file_name, m.file_type, m.file_size FROM messages m
                JOIN chat_participants cp ON cp.chat_id = m.chat_id
                WHERE m.file_url = ? AND m.has_file AND NOT m.is_deleted AND cp.user_id = ? AND m.id > cp.cleared_through
                """;
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, url);
            stmt.setInt(2, userId);
            try (ResultSet rs = stmt.executeQuery()) {
                return rs.next() ? new Attachment(rs.getString(1), rs.getString(2), url, rs.getLong(3)) : null;
            }
        }
    }

    public static List<Message> getChatMessages(int chatId, int viewerId) throws SQLException {
        List<Message> messages = new ArrayList<>();
        String sql = """
                SELECT m.*, u.username AS sender_name, r.emoji, r.total, r.mine
                  FROM messages m
                  JOIN users u ON u.id = m.sender_id
                  JOIN chat_participants cp ON cp.chat_id = m.chat_id AND cp.user_id = ?
                  LEFT JOIN LATERAL (
                      SELECT emoji, count(*) AS total, bool_or(user_id = cp.user_id) AS mine
                        FROM message_reactions WHERE message_id = m.id GROUP BY emoji
                  ) r ON true
                 WHERE m.chat_id = ? AND NOT m.is_deleted AND m.id > cp.cleared_through
                 ORDER BY m.created_at, m.id, r.emoji
                """;
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, viewerId);
            stmt.setInt(2, chatId);
            try (ResultSet rs = stmt.executeQuery()) {
                Message message = null;
                while (rs.next()) {
                    if (message == null || message.getId() != rs.getInt("id")) {
                        message = mapMessage(rs);
                        messages.add(message);
                    }
                    String emoji = rs.getString("emoji");
                    if (emoji != null) {
                        message.getReactions().add(new Message.Reaction(emoji, rs.getInt("total"), rs.getBoolean("mine")));
                    }
                }
            }
        }
        return messages;
    }

    public static boolean editMessage(int messageId, int userId, String content) throws SQLException {
        String sql = """
                UPDATE messages m SET content = ?, edited_at = CURRENT_TIMESTAMP
                 WHERE m.id = ? AND m.sender_id = ? AND NOT m.is_deleted
                   AND (m.has_file OR ?)
                   AND EXISTS (SELECT 1 FROM chat_participants cp
                               WHERE cp.chat_id = m.chat_id AND cp.user_id = m.sender_id AND m.id > cp.cleared_through)
                """;
        try (Connection conn = getConnection();
             PreparedStatement lookup = conn.prepareStatement("SELECT chat_id FROM messages WHERE id=? AND sender_id=?");
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            lookup.setInt(1, messageId);
            lookup.setInt(2, userId);
            try (ResultSet row = lookup.executeQuery()) {
                if (!row.next()) return false;
                stmt.setString(1, messageCrypto.encrypt(messageId, row.getInt(1), userId, content));
            }
            stmt.setInt(2, messageId);
            stmt.setInt(3, userId);
            stmt.setBoolean(4, !content.isEmpty());
            return stmt.executeUpdate() == 1;
        }
    }

    // Повторный выбор снимает реакцию, другая реакция заменяет предыдущую.
    public static boolean toggleReaction(int messageId, int userId, String emoji) throws SQLException {
        String lock = """
                SELECT m.id FROM messages m JOIN chat_participants cp ON m.chat_id = cp.chat_id
                 WHERE m.id = ? AND cp.user_id = ? AND NOT m.is_deleted AND m.id > cp.cleared_through FOR UPDATE OF m
                """;
        String remove = "DELETE FROM message_reactions WHERE message_id = ? AND user_id = ? AND emoji = ?";
        String set = """
                INSERT INTO message_reactions (message_id, user_id, emoji) VALUES (?, ?, ?)
                ON CONFLICT (message_id, user_id) DO UPDATE SET emoji = EXCLUDED.emoji
                """;
        try (Connection conn = getConnection()) {
            conn.setAutoCommit(false);
            try (PreparedStatement target = conn.prepareStatement(lock);
                 PreparedStatement clear = conn.prepareStatement(remove);
                 PreparedStatement save = conn.prepareStatement(set)) {
                target.setInt(1, messageId);
                target.setInt(2, userId);
                try (ResultSet rs = target.executeQuery()) {
                    if (!rs.next()) {
                        conn.rollback();
                        return false;
                    }
                }
                clear.setInt(1, messageId);
                clear.setInt(2, userId);
                clear.setString(3, emoji);
                if (clear.executeUpdate() == 0) {
                    save.setInt(1, messageId);
                    save.setInt(2, userId);
                    save.setString(3, emoji);
                    save.executeUpdate();
                }
                conn.commit();
                return true;
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            }
        }
    }

    private static Message getLastMessage(int chatId, int clearedThrough) {
        String sql = "SELECT m.*, u.username as sender_name FROM messages m " +
                "JOIN users u ON m.sender_id = u.id " +
                "WHERE m.chat_id = ? AND m.is_deleted = false AND m.id > ? " +
                "ORDER BY m.created_at DESC, m.id DESC LIMIT 1";
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, chatId);
            stmt.setInt(2, clearedThrough);
            ResultSet rs = stmt.executeQuery();
            if (rs.next()) {
                return mapMessage(rs);
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return null;
    }

    public static boolean deleteMessage(int messageId, int senderId) {
        String sql = """
                UPDATE messages m SET is_deleted = true WHERE m.id = ? AND m.sender_id = ? AND NOT m.is_deleted
                   AND EXISTS (SELECT 1 FROM chat_participants cp
                               WHERE cp.chat_id = m.chat_id AND cp.user_id = m.sender_id AND m.id > cp.cleared_through)
                """;
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, messageId);
            stmt.setInt(2, senderId);
            return stmt.executeUpdate() > 0;
        } catch (SQLException e) {
            e.printStackTrace();
            return false;
        }
    }

    public static Message getMessageById(int messageId) {
        String sql = "SELECT m.*, u.username as sender_name FROM messages m " +
                "JOIN users u ON m.sender_id = u.id " +
                "WHERE m.id = ?";
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, messageId);
            ResultSet rs = stmt.executeQuery();
            if (rs.next()) {
                return mapMessage(rs);
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return null;
    }

    enum ReportResult { CREATED, DUPLICATE, UNAVAILABLE }

    static ReportResult createReport(int messageId, int reporterId, String reason) throws SQLException {
        String lock = """
                SELECT m.id FROM messages m JOIN chat_participants cp ON cp.chat_id = m.chat_id
                 WHERE m.id = ? AND cp.user_id = ? AND cp.user_id <> m.sender_id
                   AND NOT m.is_deleted AND m.id > cp.cleared_through
                   FOR NO KEY UPDATE OF m
                """;
        String insert = """
                INSERT INTO reports (message_id, reporter_id, reason)
                SELECT ?, ?, ?
                 WHERE NOT EXISTS (SELECT 1 FROM reports WHERE message_id = ? AND reporter_id = ?)
                """;
        try (Connection conn = getConnection()) {
            conn.setAutoCommit(false);
            try (PreparedStatement target = conn.prepareStatement(lock);
                 PreparedStatement save = conn.prepareStatement(insert)) {
                target.setInt(1, messageId);
                target.setInt(2, reporterId);
                try (ResultSet rs = target.executeQuery()) {
                    if (!rs.next()) {
                        conn.rollback();
                        return ReportResult.UNAVAILABLE;
                    }
                }
                // Новый SQL-запрос увидит жалобу, записанную параллельной транзакцией до снятия блокировки.
                save.setInt(1, messageId);
                save.setInt(2, reporterId);
                save.setString(3, reason);
                save.setInt(4, messageId);
                save.setInt(5, reporterId);
                boolean created = save.executeUpdate() == 1;
                conn.commit();
                return created ? ReportResult.CREATED : ReportResult.DUPLICATE;
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            }
        }
    }

    public record PendingReport(int id, int targetId, String username, String reporter, String reason,
                                String time, String content, String file, String sticker, boolean deleted) {}

    public static List<PendingReport> getPendingReports() throws SQLException {
        String sql = """
            SELECT r.id, r.created_at, r.reason, reporter.username AS reporter, target.username,
                   m.id AS mid, m.chat_id, m.sender_id, m.content, m.is_deleted, m.file_name, m.file_type, m.file_url
              FROM reports r JOIN users reporter ON r.reporter_id=reporter.id
              JOIN messages m ON m.id=r.message_id JOIN users target ON target.id=m.sender_id
             WHERE r.status='PENDING' ORDER BY r.created_at, r.id
            """;
        List<PendingReport> items = new ArrayList<>();
        try (Connection db = getConnection(); Statement q = db.createStatement(); ResultSet rs = q.executeQuery(sql)) {
            while (rs.next()) {
                boolean deleted = rs.getBoolean("is_deleted");
                String body = deleted ? "" : messageCrypto.decrypt(rs.getInt("mid"), rs.getInt("chat_id"),
                    rs.getInt("sender_id"), rs.getString("content"));
                boolean sticker = !deleted && "sticker".equals(rs.getString("file_type"));
                items.add(new PendingReport(rs.getInt("id"), rs.getInt("sender_id"), rs.getString("username"),
                    rs.getString("reporter"), rs.getString("reason"), rs.getTimestamp("created_at").toInstant().toString(),
                    body, deleted || sticker ? null : rs.getString("file_name"), sticker ? rs.getString("file_url") : null,
                    deleted));
            }
        }
        return items;
    }

    private static User mapUser(ResultSet rs) throws SQLException {
        User user = new User();
        user.setId(rs.getInt("id"));
        user.setUsername(rs.getString("username"));
        user.setPassword(rs.getString("password"));
        user.setEmail(rs.getString("email"));
        user.setRole(rs.getString("role"));
        user.sessionVersion = rs.getLong("session_version");
        user.setProfileImage(rs.getString("profile_image"));
        user.setBlocked(rs.getBoolean("is_blocked"));

        Timestamp lastSeen = rs.getTimestamp("last_seen");
        if (lastSeen != null) {
            user.setLastSeen(lastSeen.toInstant());
            // После закрытия вкладки определяем статус по времени последнего запроса.
            user.setOnline(rs.getBoolean("is_online") &&
                    lastSeen.toInstant().isAfter(java.time.Instant.now().minusSeconds(90)));
        }

        Timestamp blockedUntil = rs.getTimestamp("blocked_until");
        if (blockedUntil != null) {
            user.setBlockedUntil(blockedUntil.toLocalDateTime());
        }

        Timestamp createdAt = rs.getTimestamp("created_at");
        if (createdAt != null) {
            user.setCreatedAt(createdAt.toLocalDateTime());
        }

        if (!user.isCurrentlyBlocked()) {
            user.setBlocked(false);
            user.setBlockedUntil(null);
        }
        return user;
    }

    private static Chat mapChat(ResultSet rs) throws SQLException {
        Chat chat = new Chat();
        chat.setId(rs.getInt("id"));
        chat.setName(rs.getString("name"));
        chat.setGroup(rs.getBoolean("is_group"));
        chat.setCreatedBy(rs.getInt("created_by"));

        Timestamp createdAt = rs.getTimestamp("created_at");
        if (createdAt != null) {
            chat.setCreatedAt(createdAt.toLocalDateTime());
        }

        return chat;
    }

    private static Message mapMessage(ResultSet rs) throws SQLException {
        Message message = new Message();
        message.setId(rs.getInt("id"));
        message.setChatId(rs.getInt("chat_id"));
        message.setSenderId(rs.getInt("sender_id"));
        message.setSenderName(rs.getString("sender_name"));
        message.setContent(messageCrypto.decrypt(message.getId(), message.getChatId(),
                message.getSenderId(), rs.getString("content")));
        message.setDeleted(rs.getBoolean("is_deleted"));
        message.setReplyToId(rs.getObject("reply_to_id", Integer.class));
        Timestamp editedAt = rs.getTimestamp("edited_at");
        if (editedAt != null) {
            message.setEditedAt(editedAt.toInstant());
        }

        message.setHasFile(rs.getBoolean("has_file"));
        if (message.isHasFile()) {
            message.setFileName(rs.getString("file_name"));
            message.setFileType(rs.getString("file_type"));
            message.setFileUrl(rs.getString("file_url"));
            message.setFileSize(rs.getLong("file_size"));
        }

        Timestamp createdAt = rs.getTimestamp("created_at");
        if (createdAt != null) {
            message.setCreatedAt(createdAt.toInstant());
        }

        return message;
    }

    public static List<User> searchUsers(String query, int currentUserId) {
        List<User> users = new ArrayList<>();
        String sql = "SELECT * FROM users WHERE username ILIKE ? AND id != ? AND role = 'USER'";
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, "%" + query + "%");
            stmt.setInt(2, currentUserId);
            ResultSet rs = stmt.executeQuery();
            while (rs.next()) {
                users.add(mapUser(rs));
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return users;
    }

    public static boolean isContact(int userId, int contactId) {
        String sql = "SELECT 1 FROM contacts WHERE user_id = ? AND contact_id = ?";
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, userId);
            stmt.setInt(2, contactId);
            ResultSet rs = stmt.executeQuery();
            return rs.next();
        } catch (SQLException e) {
            e.printStackTrace();
            return false;
        }
    }

    public static boolean hasFriendRequest(int fromUserId, int toUserId) {
        String sql = "SELECT 1 FROM friend_requests WHERE from_user_id = ? AND to_user_id = ? AND status = 'PENDING'";
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, fromUserId);
            stmt.setInt(2, toUserId);
            ResultSet rs = stmt.executeQuery();
            return rs.next();
        } catch (SQLException e) {
            e.printStackTrace();
            return false;
        }
    }

    public static boolean sendFriendRequest(int fromUserId, int toUserId) {
        String sql = "INSERT INTO friend_requests (from_user_id, to_user_id, status) VALUES (?, ?, 'PENDING')";
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, fromUserId);
            stmt.setInt(2, toUserId);
            return stmt.executeUpdate() > 0;
        } catch (SQLException e) {
            e.printStackTrace();
            return false;
        }
    }

    public static List<FriendRequest> getIncomingRequests(int userId) {
        List<FriendRequest> requests = new ArrayList<>();
        String sql = "SELECT fr.*, u.username as from_username FROM friend_requests fr " +
                "JOIN users u ON fr.from_user_id = u.id " +
                "WHERE fr.to_user_id = ? AND fr.status = 'PENDING'";
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setInt(1, userId);
            ResultSet rs = stmt.executeQuery();
            while (rs.next()) {
                requests.add(mapFriendRequest(rs));
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return requests;
    }

    public static boolean acceptFriendRequest(int requestId, int userId) {
        Connection conn = null;
        try {
            conn = getConnection();
            conn.setAutoCommit(false);

            String getRequestSql = "SELECT * FROM friend_requests WHERE id = ? AND to_user_id = ? AND status = 'PENDING'";
            PreparedStatement getStmt = conn.prepareStatement(getRequestSql);
            getStmt.setInt(1, requestId);
            getStmt.setInt(2, userId);
            ResultSet rs = getStmt.executeQuery();

            if (rs.next()) {
                int fromUserId = rs.getInt("from_user_id");

                String updateSql = "UPDATE friend_requests SET status = 'ACCEPTED' WHERE id = ?";
                PreparedStatement updateStmt = conn.prepareStatement(updateSql);
                updateStmt.setInt(1, requestId);
                updateStmt.executeUpdate();

                addContact(conn, userId, fromUserId);
                addContact(conn, fromUserId, userId);

                conn.commit();
                return true;
            } else {
                conn.rollback();
                return false;
            }
        } catch (SQLException e) {
            if (conn != null) {
                try {
                    conn.rollback();
                } catch (SQLException ex) {
                    ex.printStackTrace();
                }
            }
            e.printStackTrace();
            return false;
        } finally {
            if (conn != null) {
                try {
                    conn.setAutoCommit(true);
                    conn.close();
                } catch (SQLException e) {
                    e.printStackTrace();
                }
            }
        }
    }

    public static void updateUserOnlineStatus(int userId, boolean isOnline) {
        String sql = "UPDATE users SET is_online = ?, last_seen = CURRENT_TIMESTAMP WHERE id = ?";
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setBoolean(1, isOnline);
            stmt.setInt(2, userId);
            stmt.executeUpdate();
        } catch (SQLException e) {
            System.err.println("Не удалось обновить статус: " + e.getSQLState());
        }
    }

    public static String getFileExtension(String filename) {
        if (filename == null || filename.isEmpty()) {
            return "";
        }
        int lastDot = filename.lastIndexOf(".");
        return lastDot > 0 ? filename.substring(lastDot) : "";
    }

    public static void serveFile(@NotNull Context ctx, String filename) {
        try {
            java.nio.file.Path filePath = Paths.get("uploads/" + filename);
            if (Files.exists(filePath)) {
                byte[] fileBytes = Files.readAllBytes(filePath);

                String contentType = "application/octet-stream";
                if (filename.toLowerCase().endsWith(".jpg") || filename.toLowerCase().endsWith(".jpeg")) {
                    contentType = "image/jpeg";
                } else if (filename.toLowerCase().endsWith(".png")) {
                    contentType = "image/png";
                }

                ctx.contentType(contentType);
                ctx.result(fileBytes);
            } else {
                ctx.status(404).result("File not found");
            }
        } catch (Exception e) {
            System.err.println("Ошибка чтения файла: " + e.getClass().getSimpleName());
            ctx.status(500).result("Error serving file");
        }
    }

    private static void addContact(Connection conn, int userId, int contactId) throws SQLException {
        String sql = "INSERT INTO contacts (user_id, contact_id) VALUES (?, ?) ON CONFLICT (user_id, contact_id) DO NOTHING";
        PreparedStatement stmt = conn.prepareStatement(sql);
        stmt.setInt(1, userId);
        stmt.setInt(2, contactId);
        stmt.executeUpdate();
    }

    private static FriendRequest mapFriendRequest(ResultSet rs) throws SQLException {
        FriendRequest request = new FriendRequest();
        request.setId(rs.getInt("id"));
        request.setFromUserId(rs.getInt("from_user_id"));
        request.setToUserId(rs.getInt("to_user_id"));
        request.setFromUsername(rs.getString("from_username"));
        request.setStatus(rs.getString("status"));
        request.setCreatedAt(rs.getTimestamp("created_at").toLocalDateTime());
        return request;
    }

    public static User getUserByUsername(String username) {
        String sql = "SELECT * FROM users WHERE username = ?";
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, username);
            ResultSet rs = stmt.executeQuery();
            if (rs.next()) {
                return mapUser(rs);
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return null;
    }

    // Смена пароля и блокировка отзывают предыдущие сессии и коды.
    public static boolean updateUserPassword(int userId, long version, String newPassword) {
        String sql = "UPDATE users SET password=?, login_failures=0, last_login_failure=NULL, session_version=session_version+1 WHERE id=? AND session_version=?";
        String hash = bcryptHasher.hashToString(12, newPassword.toCharArray());
        try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
            stmt.setString(1, hash);
            stmt.setInt(2, userId);
            stmt.setLong(3, version);
            return stmt.executeUpdate() == 1;
        } catch (SQLException e) {
            System.err.println("Password update failed: " + e.getSQLState());
            return false;
        }
    }

    public static boolean updateUserAvatar(int userId, UploadedFile file) {
        String originalFilename = file.filename();
        String fileExtension = getFileExtension(originalFilename);
        String filename = "avatar_" + userId + "_" + System.currentTimeMillis() + fileExtension;
        String uploadDir = "uploads/";

        try {
            Files.createDirectories(Paths.get(uploadDir));

            java.nio.file.Path filePath = Paths.get(uploadDir + filename);
            Files.copy(file.content(), filePath, StandardCopyOption.REPLACE_EXISTING);

            String sql = "UPDATE users SET profile_image = ? WHERE id = ?";
            try (Connection conn = getConnection(); PreparedStatement stmt = conn.prepareStatement(sql)) {
                stmt.setString(1, filename);
                stmt.setInt(2, userId);
                return stmt.executeUpdate() > 0;
            }
        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }
}
