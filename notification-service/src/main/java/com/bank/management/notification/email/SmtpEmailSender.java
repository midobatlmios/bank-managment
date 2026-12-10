package com.bank.management.notification.email;

import jakarta.mail.MessagingException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * The real sender: SMTP, through the {@link JavaMailSender} Spring Boot builds from
 * {@code spring.mail.*} (Mailtrap in development).
 *
 * <p><b>Two kinds of failure</b> (DESIGN §10, after task 4.14):
 * <ul>
 *   <li>The <b>server</b> can't take emails now → {@link MailServerUnavailableException}: it can't
 *       be reached (a network {@link IOException} somewhere in the causes), or it answered with an
 *       SMTP {@code 4xx} code ("temporary, try later" by the SMTP rules), or its answer says "too
 *       many" (Mailtrap's rate limit is a {@code 550 5.7.0 Too many emails per second}, though the
 *       rules say it should be {@code 4xx}).
 *   <li>Anything else (a bad address, a {@code 5xx} for this email) → the {@link MailException}
 *       itself: it counts as one of the email's tries.
 * </ul>
 * Only the standard {@code jakarta.mail} API is used: the SMTP library (Angus Mail) is a runtime
 * detail. Its exception message starts with the server's answer, code first ("421 …", "550 …").
 */
@Component
public class SmtpEmailSender implements EmailSender {
    private static final Pattern TEMPORARY_REPLY = Pattern.compile("^4\\d\\d[ -].*", Pattern.DOTALL);

    private final JavaMailSender mailSender;
    private final String from;

    public SmtpEmailSender(JavaMailSender mailSender, @Value("${banking.mail.from}") String from) {
        this.mailSender = mailSender;
        this.from = from;
    }

    @Override
    public void send(EmailMessage message) {
        SimpleMailMessage mail = new SimpleMailMessage();
        mail.setFrom(from);
        mail.setTo(message.to());
        mail.setSubject(message.subject());
        mail.setText(message.text());
        try {
            mailSender.send(mail);
        } catch (MailException e) {
            if (isServerProblem(e)) {
                throw new MailServerUnavailableException(e.getMessage(), e);
            }
            throw e;
        }
    }

    /**
     * Wrong username or password is a problem of ours, not of this email, but it won't fix itself
     * either: counted, so it ends FAILED and gets noticed, instead of retrying for ever.
     */
    static boolean isServerProblem(MailException e) {
        if (e instanceof MailAuthenticationException) {
            return false;
        }
        for (Throwable cause : causes(e)) {
            if (cause instanceof IOException) {
                return true;
            }
            if (cause instanceof MessagingException && cause.getMessage() != null) {
                String reply = cause.getMessage().strip();
                if (TEMPORARY_REPLY.matcher(reply).matches()
                        || reply.toLowerCase(Locale.ROOT).contains("too many")) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * The exception, its causes, and the per-message exceptions Spring keeps in a
     * {@link MailSendException} (with their causes too).
     */
    private static List<Throwable> causes(MailException e) {
        List<Throwable> roots = new ArrayList<>();
        roots.add(e);
        if (e instanceof MailSendException send) {
            roots.addAll(List.of(send.getMessageExceptions()));
        }
        List<Throwable> all = new ArrayList<>();
        for (Throwable root : roots) {
            for (Throwable t = root; t != null && !all.contains(t); t = t.getCause()) {
                all.add(t);
            }
        }
        return all;
    }
}
