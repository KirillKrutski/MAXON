public final class EmailTest {
    public static void main(String[] args) throws Exception {
        boolean expected = args.length > 0 && args[0].equals("configured");
        if (EmailService.configured() != expected) throw new AssertionError("Mail configuration");
        var session = EmailService.session();
        if (!"smtp.yandex.ru".equals(session.getProperty("mail.smtp.host")) ||
                !"465".equals(session.getProperty("mail.smtp.port")) ||
                !"true".equals(session.getProperty("mail.smtp.ssl.enable")) ||
                !"true".equals(session.getProperty("mail.smtp.ssl.checkserveridentity")) ||
                !"sample".equals(EmailService.login("sample@yandex.ru"))) throw new AssertionError("SMTP");
        try (var smtp = session.getTransport("smtp")) {
            if (smtp.isConnected()) throw new AssertionError("unexpected network");
        }
        var mail = EmailService.message(session, "test@example.invalid",
                "user@example.invalid", "Fluppy · Проверка", "Код — 01234567");
        mail.saveChanges();
        if (!mail.getSubject().equals("Fluppy · Проверка") || mail.getAllRecipients().length != 1 ||
                !mail.getContent().toString().contains("01234567")) throw new AssertionError("MIME");
        System.out.println("Fluppy MIME self-test OK");
    }
}
