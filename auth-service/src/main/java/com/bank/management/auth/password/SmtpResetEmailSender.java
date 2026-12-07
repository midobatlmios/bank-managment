package com.bank.management.auth.password;

import com.bank.management.auth.user.Language;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * The real sender: one plain-text email over SMTP (Mailtrap in development, §10). Plain text on
 * purpose: no HTML to get wrong, and the link is shown in full, so the user can see where it goes.
 */
@Component
public class SmtpResetEmailSender implements ResetEmailSender {
    private final JavaMailSender mailSender;
    private final String from;

    public SmtpResetEmailSender(JavaMailSender mailSender, @Value("${banking.mail.from}") String from) {
        this.mailSender = mailSender;
        this.from = from;
    }

    @Override
    public void send(String toEmail, String firstName, Language language, String resetLink) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(toEmail);
        if (language == Language.FR) {
            message.setSubject("Réinitialisation de votre mot de passe");
            message.setText("Bonjour " + firstName + ",\n\n"
                    + "Pour choisir un nouveau mot de passe, ouvrez ce lien dans les 30 minutes :\n"
                    + resetLink + "\n\n"
                    + "Si vous n'êtes pas à l'origine de cette demande, ignorez ce message : "
                    + "votre mot de passe actuel reste valable.\n");
        } else {
            message.setSubject("Reset your password");
            message.setText("Hello " + firstName + ",\n\n"
                    + "To choose a new password, open this link within 30 minutes:\n"
                    + resetLink + "\n\n"
                    + "If you didn't ask for this, ignore this email: your current password still works.\n");
        }
        mailSender.send(message);
    }
}
