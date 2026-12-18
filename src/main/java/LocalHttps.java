import com.sun.net.httpserver.HttpServer;
import io.javalin.config.JavalinConfig;
import org.eclipse.jetty.server.HttpConnectionFactory;
import org.eclipse.jetty.server.SecureRequestCustomizer;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.server.SslConnectionFactory;
import org.eclipse.jetty.util.ssl.SslContextFactory;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;

final class LocalHttps {
    static final int PORT = 8443;
    static final String URL = "https://127.0.0.1:" + PORT + "/";

    static void configure(JavalinConfig config, String host, String password) {
        config.jetty.addConnector((server, http) -> {
            SslContextFactory.Server ssl = new SslContextFactory.Server();
            ssl.setKeyStoreType("PKCS12");
            ssl.setKeyStorePath("/run/fluppy/https.p12");
            ssl.setKeyStorePassword(password);
            ssl.setIncludeProtocols("TLSv1.3", "TLSv1.2");
            http.addCustomizer(new SecureRequestCustomizer());
            ServerConnector connector = new ServerConnector(server,
                    new SslConnectionFactory(ssl, "http/1.1"), new HttpConnectionFactory(http));
            connector.setHost(host);
            connector.setPort(PORT);
            return connector;
        });
        config.jetty.modifyServletContextHandler(handler -> {
            var cookies = handler.getSessionHandler().getSessionCookieConfig();
            cookies.setSecure(true);
            cookies.setHttpOnly(true);
        });
    }

    static String password() throws IOException {
        return Files.readString(Path.of("/run/fluppy/https.pass")).strip();
    }

    // HTTP обслуживает только переходы со старых закладок.
    static void redirectBookmarks(String host) throws IOException {
        HttpServer redirect = HttpServer.create(new InetSocketAddress(host, 8080), 0);
        redirect.createContext("/", exchange -> {
            try (exchange) {
                String path = exchange.getRequestURI().getPath();
                boolean bookmark = path.equals("/") || path.equals("/chat") || path.equals("/admin");
                if (bookmark && ("GET".equals(exchange.getRequestMethod()) || "HEAD".equals(exchange.getRequestMethod()))) {
                    exchange.getResponseHeaders().set("Location", URL);
                    exchange.sendResponseHeaders(302, -1);
                } else {
                    exchange.sendResponseHeaders(403, -1);
                }
            }
        });
        redirect.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> redirect.stop(0)));
    }
}
