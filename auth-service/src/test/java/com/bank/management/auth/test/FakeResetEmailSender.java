package com.bank.management.auth.test;

import com.bank.management.auth.password.ResetEmailSender;
import com.bank.management.auth.user.Language;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * The reset email sender every Spring test gets ({@code @Primary} wins over the SMTP one). It sends
 * nothing: it keeps each message, so a test can read the link a user would have received.
 */
@Component
@Primary
@Profile("test")
public class FakeResetEmailSender implements ResetEmailSender {
    public record SentEmail(String to, String firstName, Language language, String link) {
        /** The raw token, as the frontend would read it from {@code ?token=...}. */
        public String token() {
            return link.substring(link.indexOf("?token=") + "?token=".length());
        }
    }

    private final List<SentEmail> sent = new CopyOnWriteArrayList<>();

    @Override
    public void send(String toEmail, String firstName, Language language, String resetLink) {
        sent.add(new SentEmail(toEmail, firstName, language, resetLink));
    }

    public List<SentEmail> sentTo(String email) {
        return sent.stream().filter(mail -> mail.to().equals(email)).toList();
    }

    public Optional<SentEmail> lastTo(String email) {
        List<SentEmail> mails = sentTo(email);
        return mails.isEmpty() ? Optional.empty() : Optional.of(mails.get(mails.size() - 1));
    }
}
