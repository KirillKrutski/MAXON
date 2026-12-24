import io.javalin.Javalin;
import java.util.Map;
import java.util.concurrent.*;
import java.nio.charset.StandardCharsets;

public class AuthController {
    private static final ResetCodes codes = new ResetCodes();
    private static final ThreadPoolExecutor mail = new ThreadPoolExecutor(1, 2, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(8), Thread.ofPlatform().daemon().factory());

    private static void deliver(String username) {
        User user = DatabaseService.getUserByUsername(username);
        if (user == null || user.getEmail() == null || user.getEmail().toLowerCase(java.util.Locale.ROOT).matches(".*[.](test|invalid)")) return;
        String code = codes.issue(username, new ResetCodes.Account(user.getId(), user.sessionVersion),
                System.currentTimeMillis());
        if (!EmailService.sendCode(user.getEmail(), code)) codes.discard(username, code);
    }

    private static boolean tooLong(String password) {
        return password.getBytes(StandardCharsets.UTF_8).length > 72;
    }

    public static void setupRoutes(Javalin app) {
        app.post("/api/login", ctx -> {
            String username = ctx.formParam("username");
            String password = ctx.formParam("password");

            if (username == null || password == null || username.trim().isEmpty()) {
                ctx.json(Map.of("success", false, "message", "Заполните все поля"));
                return;
            }

            if (password.isEmpty() || tooLong(password)) {
                ctx.json(Map.of("success", false, "message", "Введите пароль длиной от 1 до 72 байт"));
                return;
            }
            var result = DatabaseService.login(username.trim(), password);
            if (result.retrySeconds() > 0) {
                int minutes = (result.retrySeconds() + 59) / 60;
                String wait = minutes < 60 ? minutes + " мин." : minutes / 60 + " ч. " + minutes % 60 + " мин.";
                ctx.header("Retry-After", String.valueOf(result.retrySeconds()));
                ctx.status(429).json(Map.of("success", false, "message",
                        "Вход заблокирован на 24 часа. Повторите через " + wait + " Или восстановите пароль по почте."));
                return;
            }
            User user = result.user();
            if (user != null && user.isCurrentlyBlocked()) {
                ctx.status(403).json(Map.of("success", false, "message", "Аккаунт заблокирован"));
                return;
            }
            if (user != null) {
                DatabaseService.updateUserOnlineStatus(user.getId(), true);
                ctx.req().getSession();
                ctx.req().changeSessionId();
                ctx.sessionAttribute("loginVersion", user.sessionVersion);
                ctx.sessionAttribute("user", user);
                ctx.json(Map.of("success", true, "role", user.getRole()));
            } else {
                String message = "Неверное имя пользователя или пароль";
                int left = DatabaseService.LOGIN_LIMIT - result.failures();
                if (left <= 3) {
                    message += ". До блокировки на 24 часа " + (left == 1 ? "осталась 1 попытка" : "осталось " + left + " попытки");
                }
                ctx.json(Map.of("success", false, "message", message));
            }
        });

        app.post("/api/register", ctx -> {
            String username = ctx.formParam("username");
            String password = ctx.formParam("password");
            String email = ctx.formParam("email");

            if (username == null || password == null || email == null ||
                    username.trim().isEmpty() || email.trim().isEmpty()) {
                ctx.json(Map.of("success", false, "message", "Заполните все поля"));
                return;
            }

            if (username.length() < 3) {
                ctx.json(Map.of("success", false, "message", "Имя пользователя должно содержать минимум 3 символа"));
                return;
            }

            if (password.isBlank() || password.length() < 3 || tooLong(password)) {
                ctx.json(Map.of("success", false, "message", "Пароль должен содержать минимум 3 символа и не более 72 байт"));
                return;
            }

            if (!email.contains("@") || !email.contains(".")) {
                ctx.json(Map.of("success", false, "message", "Введите корректный email адрес"));
                return;
            }

            boolean success = DatabaseService.registerUser(username, password, email);
            if (success) {
                ctx.json(Map.of("success", true, "message", "Регистрация успешна! Теперь войдите в систему."));
            } else {
                ctx.json(Map.of("success", false, "message", "Имя пользователя или email уже заняты"));
            }
        });

        app.post("/api/forgot-password", ctx -> {
            String username = ctx.formParam("username");
            if (!EmailService.configured()) {
                ctx.status(503).json(Map.of("success", false, "message", "Отправка писем пока не настроена"));
                return;
            }
            if (username == null || username.isBlank() || username.length() > 256) {
                ctx.status(400).json(Map.of("success", false, "message", "Проверьте имя пользователя"));
                return;
            }
            String name = username.strip();
            if (!codes.reserve(name, System.currentTimeMillis())) {
                ctx.status(429).json(Map.of("success", false, "message", "Повторите запрос через минуту"));
                return;
            }
            try {
                mail.execute(() -> deliver(name));
                ctx.json(Map.of("success", true));
            } catch (RejectedExecutionException e) {
                ctx.status(503).json(Map.of("success", false, "message", "Почта занята. Попробуйте через минуту"));
            }
        });

        app.post("/api/reset-password", ctx -> {
            String username = ctx.formParam("username");
            String code = ctx.formParam("code");
            String password = ctx.formParam("password");
            if (password == null || password.isBlank() || password.length() < 8 || tooLong(password)) {
                ctx.status(400).json(Map.of("success", false, "message", "Минимум 8 символов, максимум 72 байта"));
                return;
            }
            ResetCodes.Account account = username == null || code == null || !code.matches("[0-9]{8}") ? null
                    : codes.consume(username.strip(), code, System.currentTimeMillis());
            if (account == null || !DatabaseService.updateUserPassword(account.id(), account.version(), password)) {
                ctx.status(400).json(Map.of("success", false, "message", "Код неверный или устарел. Проверьте код или запросите новый."));
                return;
            }
            ctx.json(Map.of("success", true));
        });

        app.post("/api/change-password", ctx -> {
            User currentUser = ctx.sessionAttribute("user");
            if (currentUser == null) {
                ctx.status(401).json(Map.of("success", false, "message", "Не авторизован"));
                return;
            }

            String currentPassword = ctx.formParam("currentPassword");
            String newPassword = ctx.formParam("newPassword");

            if (currentPassword == null || newPassword == null ||
                    currentPassword.trim().isEmpty() || newPassword.trim().isEmpty()) {
                ctx.json(Map.of("success", false, "message", "Заполните все поля"));
                return;
            }

            if (newPassword.length() < 3 || tooLong(newPassword)) {
                ctx.json(Map.of("success", false, "message", "Новый пароль должен содержать минимум 3 символа и не более 72 байт"));
                return;
            }

            User verifiedUser = DatabaseService.verifyCredentials(currentUser.getUsername(), currentPassword);
            if (verifiedUser == null || verifiedUser.isCurrentlyBlocked()) {
                ctx.json(Map.of("success", false, "message", "Неверный текущий пароль"));
                return;
            }

            boolean success = DatabaseService.updateUserPassword(currentUser.getId(), currentUser.sessionVersion, newPassword);

            if (success) {
                ctx.sessionAttribute("loginVersion", currentUser.sessionVersion + 1);
                User updatedUser = DatabaseService.getUserById(currentUser.getId());
                ctx.sessionAttribute("user", updatedUser);

                ctx.json(Map.of("success", true, "message", "Пароль успешно изменен"));
            } else {
                ctx.json(Map.of("success", false, "message", "Ошибка изменения пароля"));
            }
        });

        app.get("/api/user/current", ctx -> {
            User user = ctx.sessionAttribute("user");
            if (user != null) {
                ctx.json(DatabaseService.getUserById(user.getId()));
            } else {
                ctx.status(401).json(Map.of("error", "Not authenticated"));
            }
        });

        app.post("/api/logout", ctx -> {
            User currentUser = ctx.sessionAttribute("user");
            if (currentUser != null) {
                DatabaseService.updateUserOnlineStatus(currentUser.getId(), false);
            }
            ctx.req().getSession().invalidate();
            ctx.redirect("/");
        });
    }
}
