import com.fasterxml.jackson.annotation.JsonProperty;
import io.javalin.Javalin;
import io.javalin.http.Context;
import java.sql.*;
import java.util.ArrayList;
import java.util.Map;

public final class DialogController {
    private record Dialog(int id, @JsonProperty("isGroup") boolean isGroup, int count, int userId, String name, String username,
                          String avatar, boolean online, String lastSeen, boolean pinned, int unread,
                          int lastId, String time, String preview, String author, boolean mine,
                          boolean premium) {}

    private static final String LIST = """
            SELECT c.id, c.name, c.is_group, p.pinned AND me.premium_demo AS pinned,
                   u.id AS other_id, u.username, u.display_name, u.profile_image, u.last_seen,
                   coalesce(u.premium_demo, false) AS other_premium,
                   u.is_online AND u.last_seen > now()-interval '90 seconds' AS online,
                   (SELECT count(*) FROM chat_participants x WHERE x.chat_id=c.id) AS members,
                   (SELECT count(*) FROM messages r WHERE r.chat_id=c.id AND NOT r.is_deleted
                     AND r.sender_id<>p.user_id AND r.id>greatest(p.cleared_through,p.last_read_id)) AS unread,
                   m.id AS mid, m.sender_id, m.content, m.file_type, m.file_name,
                   coalesce(nullif(author.display_name,''), author.username) AS author,
                   coalesce(m.created_at,c.created_at) AS activity
              FROM chat_participants p JOIN chats c ON c.id=p.chat_id
              JOIN users me ON me.id=p.user_id
              LEFT JOIN chat_participants peer ON NOT c.is_group AND peer.chat_id=c.id AND peer.user_id<>p.user_id
              LEFT JOIN users u ON u.id=peer.user_id
              LEFT JOIN LATERAL (
                 SELECT id, sender_id, content, created_at, file_type, file_name FROM messages
                  WHERE chat_id=c.id AND NOT is_deleted AND id>p.cleared_through
                  ORDER BY created_at DESC, id DESC LIMIT 1
              ) m ON true
              LEFT JOIN users author ON author.id=m.sender_id
             WHERE p.user_id=? AND (c.is_group OR (m.id IS NOT NULL AND u.id IS NOT NULL))
             ORDER BY pinned DESC, activity DESC, m.id DESC, c.id DESC
            """;

    public static void setupRoutes(Javalin app) {
        app.get("/api/dialogs", ctx -> {
            ctx.header("Cache-Control", "no-store");
            User me = ctx.sessionAttribute("user");
            if (me == null) { ctx.status(401); return; }
            var dialogs = new ArrayList<Dialog>();
            try (Connection db = DatabaseService.getConnection(); PreparedStatement q = db.prepareStatement(LIST)) {
                q.setInt(1, me.getId());
                try (ResultSet rs = q.executeQuery()) {
                    while (rs.next()) {
                        int id = rs.getInt("id"), mid = rs.getInt("mid"), sender = rs.getInt("sender_id");
                        boolean group = rs.getBoolean("is_group");
                        String name = group ? rs.getString("name") : rs.getString("display_name");
                        if (name == null || name.isBlank()) name = group ? "Группа" : rs.getString("username");
                        String avatar = rs.getString("profile_image");
                        String preview = "Пока нет сообщений";
                        if (mid != 0) {
                            preview = DatabaseService.messagePreview(mid, id, sender, rs.getString("content"));
                            if (preview.isBlank()) {
                                preview = switch (String.valueOf(rs.getString("file_type"))) {
                                    case "sticker" -> "Стикер";
                                    case "image" -> "Фото";
                                    case "voice" -> "Голосовое сообщение";
                                    case "audio" -> "Аудио";
                                    case "video" -> "Видео";
                                    default -> rs.getString("file_name");
                                };
                            }
                        }
                        Timestamp seen = rs.getTimestamp("last_seen");
                        dialogs.add(new Dialog(id, group, rs.getInt("members"), rs.getInt("other_id"), name,
                            rs.getString("username"), avatar == null ? null : "/api/files/" + avatar,
                            rs.getBoolean("online"), seen == null ? null : seen.toInstant().toString(),
                            rs.getBoolean("pinned"), rs.getInt("unread"), mid,
                            rs.getTimestamp("activity").toInstant().toString(), preview,
                            rs.getString("author"), sender == me.getId(),
                            !group && rs.getBoolean("other_premium")));
                    }
                }
            }
            ctx.json(dialogs);
        });
        app.post("/api/dialogs/{id}/read", ctx -> update(ctx, false));
        app.post("/api/dialogs/{id}/pin", ctx -> update(ctx, true));
    }

    private static void update(Context ctx, boolean pin) throws SQLException {
        User me = ctx.sessionAttribute("user");
        if (me == null) { ctx.status(401); return; }
        String sql = pin ? """
                UPDATE chat_participants p SET pinned=?
                 WHERE p.chat_id=? AND p.user_id=? AND EXISTS
                      (SELECT 1 FROM users WHERE id=p.user_id AND premium_demo)
                """ : """
                UPDATE chat_participants p SET last_read_id=greatest(p.last_read_id,m.id)
                  FROM messages m WHERE m.id=? AND p.chat_id=? AND p.user_id=?
                   AND m.chat_id=p.chat_id AND NOT m.is_deleted
                """;
        try (Connection db = DatabaseService.getConnection(); PreparedStatement q = db.prepareStatement(sql)) {
            if (pin) q.setBoolean(1, ctx.formParamAsClass("pinned", Boolean.class).get());
            else q.setInt(1, ctx.formParamAsClass("lastId", Integer.class).get());
            q.setInt(2, ctx.pathParamAsClass("id", Integer.class).get());
            q.setInt(3, me.getId());
            boolean success = q.executeUpdate() == 1;
            ctx.status(success ? 200 : 403).json(Map.of("success", success));
        }
    }
}
