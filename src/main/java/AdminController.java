import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.BadRequestResponse;
import io.javalin.http.ForbiddenResponse;
import io.javalin.http.ConflictResponse;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class AdminController {
    private record Account(int id, String username, String displayName, String avatar, boolean premium,
                           boolean online, boolean blocked, String until, String lastSeen, String reason) {}
    private record Entry(int id, String admin, String username, String action, String reason, String details, String time) {}

    public static void setupRoutes(Javalin app) {
        app.before("/api/admin/*", ctx -> {
            User admin = ctx.sessionAttribute("user");
            if (admin == null || !admin.isAdmin()) throw new ForbiddenResponse();
            // Обычная HTML-форма не может задать этот заголовок.
            if (!"GET".equals(ctx.req().getMethod()) && !"1".equals(ctx.header("X-Fluppy-Admin"))) {
                throw new ForbiddenResponse();
            }
        });
        app.get("/api/admin/users", ctx -> ctx.json(users()));
        app.get("/api/admin/reports", ctx -> ctx.json(DatabaseService.getPendingReports()));
        app.get("/api/admin/log", ctx -> ctx.json(log()));
        app.post("/api/admin/reports/{id}/decide", ctx -> act(ctx, true, ctx.formParam("decision")));
        app.post("/api/admin/users/{id}/unblock", ctx -> act(ctx, false, "unblock"));
        app.post("/api/admin/users/{id}/block", ctx -> {
            String type = Objects.toString(ctx.formParam("type"), "");
            act(ctx, false, switch (type) {
                case "temporary" -> "block_temporary";
                case "permanent" -> "block_permanent";
                default -> throw new BadRequestResponse("Выберите срок блокировки");
            });
        });
    }

    private static String time(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant().toString();
    }

    private static List<Account> users() throws SQLException {
        String sql = """
            SELECT id, username, display_name, profile_image, premium_demo, last_seen,
                   is_online AND last_seen > now()-interval '90 seconds' AS online,
                   is_blocked AND (blocked_until IS NULL OR blocked_until > now()) AS blocked, blocked_until,
                   CASE WHEN is_blocked THEN (SELECT reason FROM admin_logs WHERE target_user_id=u.id
                       AND action='BLOCK' ORDER BY id DESC LIMIT 1) END AS reason
              FROM users u WHERE role='USER' ORDER BY lower(username),id
            """;
        List<Account> items = new ArrayList<>();
        try (Connection db = DatabaseService.getConnection(); Statement q = db.createStatement();
             ResultSet rs = q.executeQuery(sql)) {
            while (rs.next()) {
                boolean blocked = rs.getBoolean("blocked");
                String image = rs.getString("profile_image");
                items.add(new Account(rs.getInt("id"), rs.getString("username"), rs.getString("display_name"),
                    image == null || image.isBlank() ? null : "/api/files/" + image,
                    rs.getBoolean("premium_demo"), !blocked && rs.getBoolean("online"), blocked,
                    blocked ? time(rs,"blocked_until") : null, time(rs,"last_seen"),
                    blocked ? rs.getString("reason") : null));
            }
        }
        return items;
    }

    private static List<Entry> log() throws SQLException {
        List<Entry> items = new ArrayList<>();
        String sql = """
            SELECT l.*, a.username AS actor, u.username AS target FROM admin_logs l
              JOIN users a ON a.id=l.admin_id JOIN users u ON u.id=l.target_user_id
             ORDER BY l.id DESC LIMIT 100
            """;
        try (Connection db = DatabaseService.getConnection(); Statement q = db.createStatement();
             ResultSet rs = q.executeQuery(sql)) {
            while (rs.next()) items.add(new Entry(rs.getInt("id"), rs.getString("actor"), rs.getString("target"),
                rs.getString("action"), rs.getString("reason"), rs.getString("details"), time(rs,"created_at")));
        }
        return items;
    }

    private static void act(Context ctx, boolean report, String decision) throws SQLException {
        User admin = ctx.sessionAttribute("user");
        int id = ctx.pathParamAsClass("id", Integer.class).get();
        String reason = Objects.toString(ctx.formParam("reason"), "").strip();
        if (reason.length() > 500 || reason.indexOf(0) >= 0) throw new BadRequestResponse("Проверьте причину");
        String action = switch (Objects.toString(decision, "")) {
            case "block_temporary", "block_permanent" -> "BLOCK";
            case "unblock" -> "UNBLOCK";
            case "dismiss" -> "DISMISS";
            case "approve" -> "APPROVE";
            default -> throw new BadRequestResponse("Выберите решение");
        };
        if (report && action.equals("UNBLOCK")) throw new BadRequestResponse("Недопустимое решение");
        Integer days = null;
        if ("block_temporary".equals(decision)) {
            days = ctx.formParamAsClass("days", Integer.class).get();
            if (days < 1 || days > 365) throw new BadRequestResponse("Укажите от 1 до 365 дней");
        }
        if (action.equals("BLOCK") && reason.isBlank()) throw new BadRequestResponse("Укажите причину");
        try (Connection db = DatabaseService.getConnection()) {
            db.setAutoCommit(false);
            try {
                moderate(db, admin.getId(), id, report, action, days, reason);
                db.commit();
            } catch (SQLException | RuntimeException e) {
                db.rollback();
                throw e;
            }
        }
        ctx.json(Map.of("success", true));
    }

    // При разборе жалобы берём автора из сообщения.
    static void moderate(Connection db, int admin, int id, boolean report, String action,
                         Integer days, String reason) throws SQLException {
        int target = id;
        if (report) {
            try (PreparedStatement q = db.prepareStatement("""
                    SELECT m.sender_id FROM reports r JOIN messages m ON m.id=r.message_id
                    WHERE r.id=? AND r.status='PENDING' FOR UPDATE OF r
                    """)) {
                q.setInt(1, id);
                try (ResultSet rs = q.executeQuery()) {
                    if (!rs.next()) throw new ConflictResponse("Жалоба уже закрыта или недоступна");
                    target = rs.getInt(1);
                }
            }
        }
        String details = switch (action) {
            case "BLOCK" -> days == null ? "Бессрочная блокировка" : "Блокировка на " + days + " дн.";
            case "UNBLOCK" -> "Блокировка снята";
            case "APPROVE" -> "Жалоба подтверждена без блокировки";
            case "DISMISS" -> "Жалоба отклонена";
            default -> throw new BadRequestResponse("Недопустимое действие");
        };
        if (action.equals("BLOCK") || action.equals("UNBLOCK")) {
            if (admin == target) throw new ForbiddenResponse();
            boolean block = action.equals("BLOCK");
            String sql = block ? """
                UPDATE users SET is_blocked=true, is_online=false, session_version=session_version+1,
                    blocked_until=now() + (?::integer * interval '1 day')
                 WHERE id=? AND role='USER' AND (NOT is_blocked OR blocked_until<=now())
                """ : """
                UPDATE users SET is_blocked=false, blocked_until=NULL
                 WHERE id=? AND role='USER' AND is_blocked AND (blocked_until IS NULL OR blocked_until>now())
                """;
            try (PreparedStatement q = db.prepareStatement(sql)) {
                if (block) q.setObject(1, days, Types.INTEGER);
                q.setInt(block ? 2 : 1, target);
                if (q.executeUpdate() != 1) throw new ConflictResponse("Статус изменился или аккаунт защищён");
            }
        }
        if (report) {
            try (PreparedStatement q = db.prepareStatement(
                    "UPDATE reports SET status=?, admin_decision=? WHERE id=? AND status='PENDING'")) {
                q.setString(1, action.equals("DISMISS") ? "REJECTED" : "APPROVED");
                q.setString(2, details);
                q.setInt(3, id);
                if (q.executeUpdate() != 1) throw new ConflictResponse("Жалоба уже закрыта");
            }
            details = "Жалоба №" + id + " · " + details;
        }
        try (PreparedStatement q = db.prepareStatement(
                "INSERT INTO admin_logs(admin_id,target_user_id,action,reason,details) VALUES (?,?,?,?,?)")) {
            q.setInt(1, admin);
            q.setInt(2, target);
            q.setString(3, action);
            q.setString(4, reason);
            q.setString(5, details);
            q.executeUpdate();
        }
    }
}
