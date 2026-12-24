import io.javalin.Javalin;
import io.javalin.http.Context;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Map;

final class GroupMembersController {
    record Member(int id, String name, boolean owner) {}

    static void setupRoutes(Javalin app) {
        app.get("/api/chats/{chatId}/members", GroupMembersController::list);
        app.post("/api/chats/{chatId}/members", ctx -> update(ctx, true));
        app.delete("/api/chats/{chatId}/members/{userId}", ctx -> update(ctx, false));
    }

    private static void list(Context ctx) throws SQLException {
        User user = ctx.sessionAttribute("user");
        if (user == null) {
            ctx.status(401);
            return;
        }
        int chatId = ctx.pathParamAsClass("chatId", Integer.class).get();
        String sql = """
                SELECT u.id, coalesce(nullif(u.display_name, ''), u.username) AS name, c.created_by
                  FROM chats c
                  JOIN chat_participants viewer ON viewer.chat_id = c.id AND viewer.user_id = ?
                  JOIN chat_participants member ON member.chat_id = c.id
                  JOIN users u ON u.id = member.user_id
                 WHERE c.id = ? AND c.is_group
                 ORDER BY u.id = c.created_by DESC, lower(u.username), u.id
                """;
        var members = new ArrayList<Member>();
        boolean canManage = false;
        try (var db = DatabaseService.getConnection(); var statement = db.prepareStatement(sql)) {
            statement.setInt(1, user.getId());
            statement.setInt(2, chatId);
            try (var rows = statement.executeQuery()) {
                while (rows.next()) {
                    int id = rows.getInt("id");
                    int owner = rows.getInt("created_by");
                    canManage = owner == user.getId();
                    members.add(new Member(id, rows.getString("name"), id == owner));
                }
            }
        }
        if (members.isEmpty()) {
            error(ctx, 403, "Группа недоступна");
            return;
        }
        ctx.json(Map.of("members", members, "canManage", canManage));
    }

    private static void update(Context ctx, boolean add) throws SQLException {
        User user = ctx.sessionAttribute("user");
        if (user == null) {
            ctx.status(401);
            return;
        }
        int chatId = ctx.pathParamAsClass("chatId", Integer.class).get();
        int memberId = add
                ? ctx.formParamAsClass("userId", Integer.class).get()
                : ctx.pathParamAsClass("userId", Integer.class).get();
        String sql = add ? """
                INSERT INTO chat_participants (chat_id, user_id)
                SELECT c.id, contact.contact_id FROM chats c
                  JOIN contacts contact ON contact.user_id = c.created_by AND contact.contact_id = ?
                 WHERE c.id = ? AND c.is_group AND c.created_by = ?
                ON CONFLICT (chat_id, user_id) DO NOTHING
                """ : """
                DELETE FROM chat_participants member USING chats c
                 WHERE member.user_id = ? AND c.id = ? AND member.chat_id = c.id AND c.is_group
                   AND member.user_id <> c.created_by AND (? IN (c.created_by, member.user_id))
                """;
        try (var db = DatabaseService.getConnection(); var statement = db.prepareStatement(sql)) {
            statement.setInt(1, memberId);
            statement.setInt(2, chatId);
            statement.setInt(3, user.getId());
            if (statement.executeUpdate() != 1) {
                error(ctx, 400, add ? "Можно добавить только друга, которого ещё нет в группе"
                                    : "Не удалось удалить участника из группы");
                return;
            }
        }
        ctx.json(Map.of("success", true));
    }

    private static void error(Context ctx, int status, String message) {
        ctx.status(status).json(Map.of("success", false, "message", message));
    }
}
