import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.util.Properties;

public final class EmailService {
    private static final String USER = System.getenv().getOrDefault("FLUPPY_MAIL_USER", "").strip();
    private static final String PASSWORD = System.getenv().getOrDefault("FLUPPY_MAIL_PASSWORD", "");

    static boolean configured() {
        return !USER.isBlank() && !PASSWORD.isBlank();
    }

    static String login(String address) {
        int at = address.indexOf('@');
        String domain = address.substring(at+1).toLowerCase(java.util.Locale.ROOT);
        return at > 0 && (domain.equals("yandex.ru") || domain.equals("ya.ru")) ? address.substring(0,at) : address;
    }

    static Session session() {
        Properties props = new Properties();
        props.setProperty("mail.smtp.host", "smtp.yandex.ru");
        props.setProperty("mail.smtp.port", "465");
        props.setProperty("mail.smtp.auth", "true");
        props.setProperty("mail.smtp.ssl.enable", "true");
        props.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        for (String timeout : new String[]{"connectiontimeout","timeout","writetimeout"}) {
            props.setProperty("mail.smtp." + timeout, "10000");
        }
        return Session.getInstance(props);
    }

    static MimeMessage message(Session session, String from, String to, String subject, String text)
            throws jakarta.mail.MessagingException {
        MimeMessage message = new MimeMessage(session);
        message.setFrom(new InternetAddress(from, true));
        message.setRecipient(jakarta.mail.Message.RecipientType.TO, new InternetAddress(to, true));
        message.setSubject(subject, "UTF-8");
        message.setText(text, "UTF-8");
        return message;
    }

    static boolean sendCode(String to, String code) {
        if (!configured()) return false;
        try {
            MimeMessage message = message(session(), USER, to, "Fluppy · Восстановление пароля",
                    "Код для смены пароля в Fluppy — " + code +
                    "\n\nВведите его в течение 15 минут. Никому не сообщайте код." +
                    "\nЕсли вы не запрашивали смену пароля, просто проигнорируйте это письмо.");
            Transport.send(message, login(USER), PASSWORD);
            return true;
        } catch (Exception e) {
            System.err.println("Reset email could not be sent (" + e.getClass().getSimpleName() + ")");
            return false;
        }
    }
}
