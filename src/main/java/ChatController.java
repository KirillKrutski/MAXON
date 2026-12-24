import io.javalin.Javalin;
import java.sql.Connection;
import java.sql.PreparedStatement;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashMap;
import java.util.Map;
import java.util.List;

public class ChatController {
    private static final ObjectMapper objectMapper = new ObjectMapper();

    public static void setupRoutes(Javalin app) {
        app.get("/api/users/search", ctx -> {
            User currentUser = ctx.sessionAttribute("user");
            if (currentUser == null) {
                ctx.status(401).json(Map.of("error", "Not authenticated"));
                return;
            }

            String query = ctx.queryParam("q");
            if (query == null || query.trim().isEmpty()) {
                ctx.json(List.of());
                return;
            }

            List<User> users = DatabaseService.searchUsers(query, currentUser.getId());
            ctx.json(users);
        });

        app.post("/api/friend-request", ctx -> {
            User currentUser = ctx.sessionAttribute("user");
            if (currentUser == null) {
                ctx.status(401).json(Map.of("error", "Not authenticated"));
                return;
            }

            int toUserId = Integer.parseInt(ctx.formParam("toUserId"));

            if (DatabaseService.isContact(currentUser.getId(), toUserId)) {
                ctx.json(Map.of("success", false, "message", "Пользователь уже у вас в друзьях"));
                return;
            }

            if (DatabaseService.hasFriendRequest(currentUser.getId(), toUserId)) {
                ctx.json(Map.of("success", false, "message", "Запрос уже отправлен"));
                return;
            }

            boolean success = DatabaseService.sendFriendRequest(currentUser.getId(), toUserId);
            ctx.json(Map.of("success", success, "message",
                    success ? "Запрос отправлен" : "Ошибка отправки"));
        });

        app.get("/api/friend-requests/incoming", ctx -> {
            User currentUser = ctx.sessionAttribute("user");
            if (currentUser == null) {
                ctx.status(401).json(Map.of("error", "Not authenticated"));
                return;
            }

            List<FriendRequest> requests = DatabaseService.getIncomingRequests(currentUser.getId());
            ctx.json(requests);
        });

        app.post("/api/friend-requests/{id}/accept", ctx -> {
            User currentUser = ctx.sessionAttribute("user");
            if (currentUser == null) {
                ctx.status(401).json(Map.of("error", "Not authenticated"));
                return;
            }

            int requestId = Integer.parseInt(ctx.pathParam("id"));
            boolean success = DatabaseService.acceptFriendRequest(requestId, currentUser.getId());
            ctx.json(Map.of("success", success, "message",
                    success ? "Запрос принят" : "Ошибка"));
        });

        app.post("/api/friend-requests/{id}/reject", ctx -> {
            User currentUser = ctx.sessionAttribute("user");
            if (currentUser == null) {
                ctx.status(401).json(Map.of("error", "Not authenticated"));
                return;
            }

            int requestId = Integer.parseInt(ctx.pathParam("id"));
            try (Connection db = DatabaseService.getConnection();
                 PreparedStatement q = db.prepareStatement(
                         "UPDATE friend_requests SET status='REJECTED' WHERE id=? AND to_user_id=? AND status='PENDING'")) {
                q.setInt(1, requestId);
                q.setInt(2, currentUser.getId());
                ctx.json(Map.of("success", q.executeUpdate() == 1));
            }
        });

        app.delete("/api/contacts/{id}", ctx -> {
            User me = ctx.sessionAttribute("user");
            if (me == null) { ctx.status(401); return; }
            int other = ctx.pathParamAsClass("id", Integer.class).get();
            try (Connection db = DatabaseService.getConnection();
                 PreparedStatement q = db.prepareStatement("""
                         DELETE FROM contacts WHERE (user_id=? AND contact_id=?)
                                                  OR (user_id=? AND contact_id=?)
                         """)) {
                q.setInt(1, me.getId());
                q.setInt(2, other);
                q.setInt(3, other);
                q.setInt(4, me.getId());
                ctx.json(Map.of("success", q.executeUpdate() > 0));
            }
        });

        app.delete("/api/chats/{id}/history", ctx -> {
            User me = ctx.sessionAttribute("user");
            if (me == null) { ctx.status(401); return; }
            int id = ctx.pathParamAsClass("id", Integer.class).get();
            try (Connection db = DatabaseService.getConnection();
                 PreparedStatement q = db.prepareStatement("""
                         UPDATE chat_participants p
                         SET cleared_through = GREATEST(p.cleared_through,
                             COALESCE((SELECT max(m.id) FROM messages m WHERE m.chat_id=p.chat_id), 0))
                         FROM chats c WHERE c.id=p.chat_id AND NOT c.is_group
                         AND p.chat_id=? AND p.user_id=?
                         """)) {
                q.setInt(1, id);
                q.setInt(2, me.getId());
                ctx.json(Map.of("success", q.executeUpdate() == 1));
            }
        });

        app.get("/api/contacts", ctx -> {
            User currentUser = ctx.sessionAttribute("user");
            if (currentUser == null) {
                ctx.status(401).json(Map.of("error", "Not authenticated"));
                return;
            }

            List<User> contacts = DatabaseService.getUserContacts(currentUser.getId());
            ctx.json(contacts);
        });
    }
}
