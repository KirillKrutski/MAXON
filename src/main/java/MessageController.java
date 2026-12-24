import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.UploadedFile;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.*;

public class MessageController {
    private static final Path UPLOADS = Path.of("uploads", "chat_files");
    private static final String FILE_URL = "/api/files/chat_files/";
    private static final int MAX_BYTES = 10 * 1024 * 1024;
    private static final Set<String> REACTIONS = Set.of("👍", "❤️", "😂", "🔥", "😮", "😢");

    public static void setupRoutes(Javalin app) {
        app.post("/api/messages/send", MessageController::send);
        app.post("/api/messages/send-with-file", MessageController::send);
        app.post("/api/messages/upload-file", MessageController::send);
        app.get("/api/files/chat_files/{filename}", MessageController::download);
        app.patch("/api/messages/{messageId}", ctx -> changeMessage(ctx, false));
        app.post("/api/messages/{messageId}/reaction", ctx -> changeMessage(ctx, true));

        app.get("/api/chats/{chatId}/messages", ctx -> {
            User user = ctx.sessionAttribute("user");
            if (user == null) {
                error(ctx, 401, "Войдите в аккаунт");
                return;
            }
            try {
                int chatId = Integer.parseInt(ctx.pathParam("chatId"));
                if (!DatabaseService.isChatMember(chatId, user.getId())) {
                    error(ctx, 403, "Нет доступа к чату");
                    return;
                }
                ctx.json(DatabaseService.getChatMessages(chatId, user.getId()));
            } catch (NumberFormatException e) {
                error(ctx, 400, "Неверный идентификатор чата");
            }
        });

        app.post("/api/chats/private", ctx -> {
            User currentUser = ctx.sessionAttribute("user");
            if (currentUser == null) {
                ctx.status(401).json(Map.of("success", false, "message", "Not authenticated"));
                return;
            }

            String otherUserIdParam = ctx.formParam("otherUserId");
            if (otherUserIdParam == null) {
                ctx.json(Map.of("success", false, "message", "Не указан ID пользователя"));
                return;
            }

            try {
                int otherUserId = Integer.parseInt(otherUserIdParam);
                int chatId = DatabaseService.createPrivateChat(currentUser.getId(), otherUserId);

                if (chatId != -1) {
                    ctx.json(Map.of("success", true, "chatId", chatId));
                } else {
                    ctx.json(Map.of("success", false, "message", "Ошибка создания чата"));
                }
            } catch (NumberFormatException e) {
                ctx.json(Map.of("success", false, "message", "Неверный ID пользователя"));
            }
        });

        app.get("/api/chats", ctx -> {
            User currentUser = ctx.sessionAttribute("user");
            if (currentUser == null) {
                ctx.status(401).json(Map.of("error", "Not authenticated"));
                return;
            }

            List<Chat> chats = DatabaseService.getUserChats(currentUser.getId());
            ctx.json(chats);
        });

        app.post("/api/profile/upload-avatar", ctx -> {
            User currentUser = ctx.sessionAttribute("user");
            if (currentUser == null) {
                ctx.status(401).json(Map.of("success", false, "message", "Not authenticated"));
                return;
            }

            UploadedFile file = ctx.uploadedFile("avatar");
            if (file == null) {
                ctx.json(Map.of("success", false, "message", "Файл не выбран"));
                return;
            }

            String contentType = file.contentType();
            if (!isValidImageType(contentType)) {
                ctx.json(Map.of("success", false, "message", "Допустимы только JPG, JPEG и PNG файлы"));
                return;
            }

            if (file.size() > 5 * 1024 * 1024) {
                ctx.json(Map.of("success", false, "message", "Файл слишком большой (макс. 5MB)"));
                return;
            }

            boolean success = DatabaseService.updateUserAvatar(currentUser.getId(), file);
            if (success) {
                User updatedUser = DatabaseService.getUserById(currentUser.getId());
                ctx.sessionAttribute("user", updatedUser);
                ctx.json(Map.of("success", true, "message", "Аватар обновлен"));
            } else {
                ctx.json(Map.of("success", false, "message", "Ошибка загрузки аватарки"));
            }
        });

        app.get("/api/files/{filename}", ctx -> {
            String filename = ctx.pathParam("filename");
            if (!filename.matches("[a-zA-Z0-9_-]+[.][a-zA-Z0-9]+")) {
                ctx.status(404);
                return;
            }
            ctx.header("X-Content-Type-Options", "nosniff");
            DatabaseService.serveFile(ctx, filename);
        });

        app.post("/api/user/ping", ctx -> {
            User currentUser = ctx.sessionAttribute("user");
            if (currentUser != null) {
                DatabaseService.updateUserOnlineStatus(currentUser.getId(), true);
            }
            ctx.json(Map.of("success", true));
        });

        app.post("/api/user/logout", ctx -> {
            User currentUser = ctx.sessionAttribute("user");
            if (currentUser != null) {
                DatabaseService.updateUserOnlineStatus(currentUser.getId(), false);
            }
            ctx.json(Map.of("success", true));
        });

        app.delete("/api/messages/{messageId}", ctx -> {
            User currentUser = ctx.sessionAttribute("user");
            if (currentUser == null) {
                ctx.status(401).json(Map.of("success", false, "message", "Not authenticated"));
                return;
            }

            try {
                int messageId = Integer.parseInt(ctx.pathParam("messageId"));
                boolean success = DatabaseService.deleteMessage(messageId, currentUser.getId());
                ctx.json(Map.of("success", success));
            } catch (NumberFormatException e) {
                ctx.status(400).json(Map.of("success", false, "message", "Invalid message ID"));
            }
        });

        app.post("/api/reports", ctx -> {
            User currentUser = ctx.sessionAttribute("user");
            if (currentUser == null) {
                ctx.status(401).json(Map.of("success", false, "message", "Not authenticated"));
                return;
            }

            String messageIdParam = ctx.formParam("messageId");
            String reason = ctx.formParam("reason");

            if (messageIdParam == null || reason == null || reason.isBlank() || reason.length() > 500) {
                ctx.json(Map.of("success", false, "message", "Неверные параметры"));
                return;
            }

            try {
                int messageId = Integer.parseInt(messageIdParam);
                switch (DatabaseService.createReport(messageId, currentUser.getId(), reason.trim())) {
                    case CREATED -> ctx.json(Map.of("success", true, "message", "Жалоба отправлена"));
                    case DUPLICATE -> error(ctx, 409, "Вы уже жаловались на это сообщение");
                    case UNAVAILABLE -> error(ctx, 404, "Сообщение недоступно для жалобы");
                }
            } catch (NumberFormatException e) {
                ctx.json(Map.of("success", false, "message", "Неверный ID сообщения"));
            } catch (SQLException e) {
                error(ctx, 500, "Не удалось отправить жалобу");
            }
        });

        app.get("/api/chats/groups", ctx -> {
            User user = ctx.sessionAttribute("user");
            if (user == null) {
                ctx.status(401);
                return;
            }
            ctx.json(DatabaseService.getGroups(user.getId()));
        });

        app.post("/api/chats/group", ctx -> {
            User currentUser = ctx.sessionAttribute("user");
            if (currentUser == null) {
                ctx.status(401).json(Map.of("success", false, "message", "Not authenticated"));
                return;
            }

            try {
                Map<String, Object> requestBody = ctx.bodyAsClass(Map.class);
                String groupName = (String) requestBody.get("name");
                List<Integer> participantIds = (List<Integer>) requestBody.get("participantIds");

                if (groupName == null || groupName.trim().isEmpty()) {
                    ctx.json(Map.of("success", false, "message", "Введите название группы"));
                    return;
                }

                if (participantIds == null || participantIds.size() < 2) {
                    ctx.json(Map.of("success", false, "message", "Выберите минимум 2 участника"));
                    return;
                }

                int chatId = DatabaseService.createGroupChat(groupName, currentUser.getId(), participantIds);

                if (chatId != -1) {
                    ctx.json(Map.of("success", true, "chatId", chatId, "message", "Группа создана"));
                } else {
                    ctx.json(Map.of("success", false, "message", "Ошибка создания группы"));
                }
            } catch (Exception e) {
                System.err.println("Ошибка создания группы: " + e.getMessage());
                ctx.json(Map.of("success", false, "message", "Ошибка сервера"));
            }
        });
    }

    private static boolean isValidImageType(String contentType) {
        return contentType != null && (
                contentType.equals("image/jpeg") ||
                        contentType.equals("image/jpg") ||
                        contentType.equals("image/png") ||
                        contentType.equals("image/gif")
        );
    }
    private static void error(Context ctx, int status, String message) {
        ctx.status(status).json(Map.of("success", false, "message", message));
    }

    private static User sender(Context ctx) {
        User session = ctx.sessionAttribute("user");
        User user = session == null ? null : DatabaseService.getUserById(session.getId());
        if (user == null) {
            error(ctx, 401, "Войдите в аккаунт");
            return null;
        }
        if (!user.canSendMessages()) {
            error(ctx, 403, "Отправка сообщений заблокирована");
            return null;
        }
        return user;
    }

    private static void changeMessage(Context ctx, boolean reaction) {
        User user = sender(ctx);
        if (user == null) return;
        String field = reaction ? "emoji" : "content";
        try {
            int id = Integer.parseInt(ctx.pathParam("messageId"));
            String mime = Objects.toString(ctx.req().getContentType(), "");
            String value = mime.startsWith("application/json")
                    ? Objects.toString(ctx.bodyAsClass(Map.class).get(field), null)
                    : ctx.formParam(field);
            if (value == null || (reaction && !REACTIONS.contains(value))) {
                error(ctx, 400, "Неверные параметры сообщения");
                return;
            }
            boolean updated = reaction
                    ? DatabaseService.toggleReaction(id, user.getId(), value)
                    : DatabaseService.editMessage(id, user.getId(), value.strip());
            if (!updated) {
                error(ctx, 403, "Сообщение недоступно для изменения");
                return;
            }
            ctx.json(Map.of("success", true, "message", reaction ? "Реакция обновлена" : "Сообщение изменено"));
        } catch (NumberFormatException e) {
            error(ctx, 400, "Неверный идентификатор сообщения");
        } catch (SQLException e) {
            error(ctx, 500, "Не удалось изменить сообщение");
        }
    }

    private static void send(Context ctx) {
        User user = sender(ctx);
        if (user == null) return;
        Path stored = null;
        boolean saved = false;
        try {
            int chat = Integer.parseInt(ctx.formParam("chatId"));
            if (!DatabaseService.isChatMember(chat, user.getId())) {
                error(ctx, 403, "Нет доступа к чату");
                return;
            }
            String ref = ctx.formParam("replyToId");
            Integer replyTo = ref == null || ref.isBlank() ? null : Integer.valueOf(ref);
            String text = Objects.toString(ctx.formParam("content"), "").strip();
            boolean voice = Boolean.parseBoolean(ctx.formParam("voice"));
            String mime = Objects.toString(ctx.req().getContentType(), "");
            UploadedFile file = mime.startsWith("multipart/") ? ctx.uploadedFile("file") : null;
            String sticker = ctx.formParam("sticker");
            if (sticker == null && file == null && (text.isEmpty() || voice)) {
                error(ctx, 400, "Введите сообщение или выберите файл");
                return;
            }

            DatabaseService.Attachment attachment = null;
            if (sticker != null) {
                // Для стикера допустим только путь из каталога приложения.
                if (file != null || voice || !sticker.matches("/stickers/[a-z0-9_-]{1,48}/[0-9]{2,4}[.]png")
                        || MessageController.class.getResource("/public" + sticker) == null) {
                    error(ctx, 400, "Недоступный стикер");
                    return;
                }
                attachment = new DatabaseService.Attachment("Стикер", "sticker", sticker, 0);
            } else if (file != null) {
                long size = file.size();
                if (size > MAX_BYTES || size == 0) {
                    error(ctx, size > MAX_BYTES ? 413 : 400, size > MAX_BYTES ? "Максимальный размер файла — 10 МБ" : "Файл пуст");
                    return;
                }
                String name = file.filename().replace('\\', '/');
                name = name.substring(name.lastIndexOf('/') + 1).replaceAll("\\p{Cntrl}", "").strip();
                if (name.isEmpty()) name = "file";
                String ext = DatabaseService.getFileExtension(name).toLowerCase(Locale.ROOT);
                if (!ext.matches("[.][a-z0-9]{1,12}")) ext = ".bin";
                if (voice && !Set.of(".ogg", ".webm", ".mp4", ".m4a").contains(ext)) {
                    error(ctx, 400, "Неизвестный формат голосового сообщения");
                    return;
                }
                String type = voice ? "voice" : switch (ext) {
                    case ".png", ".jpg", ".jpeg", ".gif", ".webp", ".bmp", ".avif" -> "image";
                    case ".mp3", ".ogg", ".m4a", ".wav", ".aac", ".flac" -> "audio";
                    case ".mp4", ".mov", ".webm", ".m4v" -> "video";
                    default -> "file";
                };
                String filename = UUID.randomUUID() + ext;
                Files.createDirectories(UPLOADS);
                stored = UPLOADS.resolve(filename);
                try (InputStream content = file.content()) {
                    Files.copy(content, stored);
                }
                attachment = new DatabaseService.Attachment(name, type, FILE_URL + filename, size);
            }
            int messageId = DatabaseService.sendMessage(chat, user.getId(), text, replyTo, attachment);
            saved = messageId > 0;
            if (!saved) {
                error(ctx, 409, "Чат или исходное сообщение недоступны");
                return;
            }
            Map<String, Object> response = new HashMap<>();
            response.put("success", true);
            response.put("message", "Сообщение отправлено");
            response.put("messageId", messageId);
            if (attachment != null) response.put("fileUrl", attachment.url());
            ctx.json(response);
        } catch (NumberFormatException e) {
            error(ctx, 400, "Проверьте номер чата и исходного сообщения");
        } catch (IOException | SQLException e) {
            error(ctx, 500, "Не удалось сохранить сообщение");
        } finally {
            if (!saved && stored != null) {
                try {
                    Files.deleteIfExists(stored);
                } catch (IOException e) {
                    System.err.println("Не удалось удалить несохранённое вложение");
                }
            }
        }
    }

    private static String mediaType(String filename, boolean voice) {
        return switch (DatabaseService.getFileExtension(filename).toLowerCase(Locale.ROOT)) {
            case ".jpg", ".jpeg" -> "image/jpeg";
            case ".png" -> "image/png";
            case ".gif" -> "image/gif";
            case ".webp" -> "image/webp";
            case ".bmp" -> "image/bmp";
            case ".avif" -> "image/avif";
            case ".webm" -> voice ? "audio/webm" : "video/webm";
            case ".mp4" -> voice ? "audio/mp4" : "video/mp4";
            case ".m4v" -> "video/mp4";
            case ".mov" -> "video/quicktime";
            case ".m4a" -> "audio/mp4";
            case ".mp3" -> "audio/mpeg";
            case ".ogg" -> "audio/ogg";
            case ".wav" -> "audio/wav";
            case ".aac" -> "audio/aac";
            case ".flac" -> "audio/flac";
            default -> "application/octet-stream";
        };
    }

    private static void download(Context ctx) throws SQLException, IOException {
        User user = ctx.sessionAttribute("user");
        if (user == null) {
            ctx.status(401);
            return;
        }
        String filename = ctx.pathParam("filename");
        if (!filename.matches("[a-zA-Z0-9_-]+(?:[.][a-zA-Z0-9]+)?")) {
            ctx.status(404);
            return;
        }
        DatabaseService.Attachment file = DatabaseService.getAttachment(FILE_URL + filename, user.getId());
        Path path = UPLOADS.resolve(filename);
        if (file == null || !Files.isRegularFile(path)) {
            ctx.status(404);
            return;
        }

        String mime = mediaType(filename, "voice".equals(file.type()));
        String disposition = mime.startsWith("application/") ? "attachment" : "inline";
        String displayName = URLEncoder.encode(file.name(), StandardCharsets.UTF_8).replace("+", "%20");
        ctx.header("Content-Disposition", disposition + "; filename*=UTF-8''" + displayName);
        ctx.header("X-Content-Type-Options", "nosniff");
        ctx.header("Cache-Control", "private, no-store");
        ctx.contentType(mime);

        // Safari запрашивает первые байты перед началом воспроизведения.
        long length = Files.size(path);
        ctx.header("Accept-Ranges", "bytes");
        String range = ctx.header("Range");
        if (range == null || !range.matches("bytes=[0-9]{1,18}-[0-9]{0,18}")) {
            ctx.header("Content-Length", Long.toString(length));
            ctx.result(Files.newInputStream(path));
            return;
        }
        String[] parts = range.substring(6).split("-", 2);
        long from = Long.parseLong(parts[0]);
        long to = parts[1].isEmpty() ? length - 1 : Math.min(Long.parseLong(parts[1]), length - 1);
        if (from > to) {
            ctx.header("Content-Range", "bytes */" + length);
            ctx.status(416);
            return;
        }
        ctx.header("Content-Range", "bytes " + from + "-" + to + "/" + length);
        ctx.status(206);
        try (InputStream stream = Files.newInputStream(path)) {
            stream.skipNBytes(from);
            ctx.result(stream.readNBytes(Math.toIntExact(to - from + 1)));
        }
    }
}
