import io.javalin.Javalin;
import io.javalin.config.SizeUnit;
import io.javalin.http.staticfiles.Location;
import io.javalin.rendering.template.JavalinThymeleaf;
import io.javalin.json.JavalinJackson;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;
import java.util.HashMap;
import java.util.Map;

public class Main {
    public static void main(String[] args) throws Exception {
        String host = System.getenv().getOrDefault("APP_HOST", "127.0.0.1");
        String password = LocalHttps.password();
        ObjectMapper objectMapper = createObjectMapper();

        Javalin app = Javalin.create(config -> {
            LocalHttps.configure(config, host, password);
            // 10 МиБ на вложение и запас для подписи и multipart-заголовков.
            config.http.maxRequestSize = 11 * 1024 * 1024;
            config.jetty.multipartConfig.maxFileSize(11 * 1024 * 1024, SizeUnit.BYTES);
            config.jetty.multipartConfig.maxTotalRequestSize(11 * 1024 * 1024, SizeUnit.BYTES);
            config.jetty.multipartConfig.maxInMemoryFileSize(256 * 1024, SizeUnit.BYTES);

            config.staticFiles.add(staticFiles -> {
                staticFiles.hostedPath = "/";
                staticFiles.directory = "/public";
                staticFiles.location = Location.CLASSPATH;
            });

            config.fileRenderer(new JavalinThymeleaf(createTemplateEngine()));

            config.jsonMapper(new JavalinJackson(objectMapper, true));
        });

        app.before(ctx -> {
            ctx.header("Cache-Control", "no-store");
            ctx.header("X-Content-Type-Options", "nosniff");
            ctx.header("X-Frame-Options", "DENY");
            String path = ctx.path();
            boolean page = path.equals("/admin") || path.equals("/chat");
            if (!page && (!path.startsWith("/api/") || path.equals("/api/logout") || path.equals("/api/login"))) return;
            User viewer = ctx.sessionAttribute("user");
            if (viewer == null) return;
            User fresh = DatabaseService.getUserById(viewer.getId());
            Long version = ctx.sessionAttribute("loginVersion");
            if (fresh == null || fresh.isCurrentlyBlocked() || version == null || version != fresh.sessionVersion
                    || !fresh.getRole().equals(viewer.getRole())) {
                ctx.req().getSession().invalidate();
                if (page) { ctx.redirect("/"); return; }
                throw new io.javalin.http.UnauthorizedResponse("Войдите заново");
            }
        });

        AuthController.setupRoutes(app);
        ProfileController.setupRoutes(app);
        ChatController.setupRoutes(app);
        DialogController.setupRoutes(app);
        GroupMembersController.setupRoutes(app);
        MessageController.setupRoutes(app);
        AdminController.setupRoutes(app);

        app.get("/", ctx -> {
            ctx.render("login.html", Map.of("mailReady", EmailService.configured()));
        });

        app.get("/chat", ctx -> {
            User user = ctx.sessionAttribute("user");
            if (user == null) {
                ctx.redirect("/");
                return;
            }
            Map<String, Object> model = new HashMap<>();
            model.put("user", user);
            model.put("username", user.getUsername());
            ctx.render("chat.html", model);
        });

        app.get("/admin", ctx -> {
            User user = ctx.sessionAttribute("user");
            if (user == null || !"ADMIN".equals(user.getRole())) {
                ctx.redirect("/");
                return;
            }
            Map<String, Object> model = new HashMap<>();
            model.put("user", user);
            model.put("username", user.getUsername());
            model.put("role", user.getRole());
            ctx.render("admin.html", model);
        });

        DatabaseService.initializeLoginAttempts();
        DatabaseService.initializeMessages();
        app.start(host, LocalHttps.PORT);
        LocalHttps.redirectBookmarks(host);
        System.out.println("Fluppy: " + LocalHttps.URL);
    }

    private static ObjectMapper createObjectMapper() {
        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        objectMapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        return objectMapper;
    }

    private static TemplateEngine createTemplateEngine() {
        TemplateEngine templateEngine = new TemplateEngine();
        ClassLoaderTemplateResolver templateResolver = new ClassLoaderTemplateResolver();
        templateResolver.setPrefix("templates/");
        templateResolver.setSuffix(".html");
        templateResolver.setCharacterEncoding("UTF-8");
        templateEngine.setTemplateResolver(templateResolver);
        return templateEngine;
    }
}
