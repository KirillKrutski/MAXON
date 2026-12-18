import com.fasterxml.jackson.databind.JsonNode;
import io.javalin.Javalin;
import io.javalin.http.Context;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;

public final class ProfileController {
    private static final String FIELDS = """
            id, username, display_name, bio, region, premium_demo, accent, profile_image,
            (is_online AND last_seen > CURRENT_TIMESTAMP - INTERVAL '90 seconds') AS online
            """;

    public static void setupRoutes(Javalin app) {
        app.get("/api/profiles/{id}", ctx -> {
            User viewer = currentUser(ctx);
            if (viewer == null) return;
            String value = ctx.pathParam("id");
            try {
                int id = "me".equals(value) ? viewer.getId() : Integer.parseInt(value);
                profile(ctx, viewer, "SELECT " + FIELDS + " FROM users WHERE id = ?", id);
            } catch (NumberFormatException e) {
                error(ctx, 400, "Неверный номер профиля");
            }
        });

        app.post("/api/profile/edit", ctx -> {
            User viewer = currentUser(ctx);
            if (viewer == null) return;
            JsonNode fields = request(ctx);
            if (fields == null) return;
            String name = fields.path("displayName").textValue();
            String bio = fields.path("bio").textValue();
            String region = fields.path("region").textValue();
            if (!valid(name, 60) || !valid(bio, 280) || !valid(region, 80)) {
                error(ctx, 400, "Имя до 60 символов, регион до 80, описание до 280.");
                return;
            }
            profile(ctx, viewer, """
                    UPDATE users SET display_name = ?, bio = ?, region = ?
                    WHERE id = ? RETURNING
                    """ + FIELDS, name.strip(), bio.strip(), region.strip(), viewer.getId());
        });

        app.post("/api/profile/accent", ctx -> {
            User viewer = currentUser(ctx);
            if (viewer == null) return;
            JsonNode data = request(ctx);
            if (data == null) return;
            String accent = data.path("accent").asText("");
            if (!java.util.Set.of("indigo", "ocean", "mint", "plum", "rose").contains(accent)) {
                error(ctx, 400, "Неизвестный цвет");
                return;
            }
            profile(ctx, viewer, "UPDATE users SET accent=? WHERE id=? AND premium_demo RETURNING " + FIELDS,
                    accent, viewer.getId());
        });

        app.post("/api/profile/premium", ctx -> {
            User viewer = currentUser(ctx);
            if (viewer == null) return;
            JsonNode request = request(ctx);
            if (request == null) return;
            JsonNode enabled = request.path("enabled");
            if (!enabled.isBoolean()) {
                error(ctx, 400, "Укажите состояние демоверсии Premium");
                return;
            }
            profile(ctx, viewer, "UPDATE users SET premium_demo = ? WHERE id = ? RETURNING " + FIELDS,
                    enabled.booleanValue(), viewer.getId());
        });
    }

    private static User currentUser(Context ctx) {
        ctx.header("Cache-Control", "no-store");
        User user = ctx.sessionAttribute("user");
        if (user == null) error(ctx, 401, "Войдите в аккаунт");
        return user;
    }

    private static JsonNode request(Context ctx) {
        String type = ctx.contentType();
        if (type == null || !"application/json".equalsIgnoreCase(type.split(";", 2)[0].strip())) {
            error(ctx, 415, "Ожидается JSON");
            return null;
        }
        try {
            JsonNode data = ctx.bodyAsClass(JsonNode.class);
            if (data != null && data.isObject()) return data;
        } catch (RuntimeException ignored) {
        }
        error(ctx, 400, "Проверьте данные профиля");
        return null;
    }

    private static boolean valid(String text, int limit) {
        return text != null && text.length() <= limit && text.indexOf(0) == -1;
    }

    private static void profile(Context ctx, User viewer, String sql, Object... params) throws SQLException {
        try (Connection conn = DatabaseService.getConnection();
             PreparedStatement statement = conn.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) statement.setObject(i + 1, params[i]);
            try (ResultSet rs = statement.executeQuery()) {
                if (!rs.next()) {
                    error(ctx, 404, "Профиль не найден");
                    return;
                }
                int id = rs.getInt("id");
                String image = rs.getString("profile_image");
                ctx.json(Map.of(
                        "id", id, "self", id == viewer.getId(),
                        "username", rs.getString("username"),
                        "displayName", rs.getString("display_name"),
                        "bio", rs.getString("bio"),
                        "region", rs.getString("region"),
                        "premium", rs.getBoolean("premium_demo"),
                        "accent", rs.getString("accent"),
                        "online", rs.getBoolean("online"),
                        "profileImageUrl", image == null || image.isBlank()
                                ? "/images/default-avatar.png" : "/api/files/" + image
                ));
            }
        }
    }

    private static void error(Context ctx, int code, String message) {
        ctx.status(code).json(Map.of("message", message));
    }
}
