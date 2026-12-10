package com.bank.management.notification.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.mail.MessagingException;
import jakarta.mail.SendFailedException;
import java.net.ConnectException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;

/**
 * Which failures are the <b>server's</b> (no try counted) and which are the <b>email's</b> (DESIGN
 * §10, after task 4.14). The exceptions are shaped like the ones Spring and Angus Mail really
 * throw; the texts are the ones Mailtrap sent us. No Spring, no network.
 */
class SmtpEmailSenderTest {
    private static final EmailMessage MESSAGE = new EmailMessage("sara@example.com", "Title", "Text");

    @Test
    void sendsFromOurAddress() {
        Recording mailServer = new Recording(null);

        new SmtpEmailSender(mailServer, "no-reply@bank.local").send(MESSAGE);

        assertThat(mailServer.sent).singleElement().satisfies(mail -> {
            assertThat(mail.getFrom()).isEqualTo("no-reply@bank.local");
            assertThat(mail.getTo()).containsExactly("sara@example.com");
            assertThat(mail.getSubject()).isEqualTo("Title");
            assertThat(mail.getText()).isEqualTo("Text");
        });
    }

    /** What Spring throws when it can't even connect: "Mail server connection failed". */
    @Test
    void cantConnectIsTheServers() {
        assertServerProblem(new MailSendException("Mail server connection failed",
                new MessagingException("Couldn't connect to host, port: sandbox.smtp.mailtrap.io, 2525",
                        new ConnectException("Connection refused"))));
    }

    /** Mailtrap's rate limit, word for word. The SMTP rules say it should be 4xx; it is 550. */
    @Test
    void tooManyPerSecondIsTheServers() {
        assertServerProblem(failedSend(
                "550 5.7.0 Too many emails per second. Please upgrade your plan https://mailtrap.io/billing/plans/testing"));
    }

    /** 4xx = "temporary, try later" by the SMTP rules. */
    @Test
    void temporaryReplyIsTheServers() {
        assertServerProblem(failedSend("421 4.7.0 Try again later, closing connection"));
    }

    /** This address is refused: a real failure of this email, counted as a try. */
    @Test
    void refusedAddressIsTheEmails() {
        MailSendException refused = failedSend("550 5.1.1 User unknown");

        assertThatThrownBy(() -> send(refused))
                .isSameAs(refused)
                .isNotInstanceOf(MailServerUnavailableException.class);
    }

    /**
     * Our own username or password is wrong: it won't fix itself, so it must end FAILED and be seen.
     * Even with a 4xx in the text: a login problem is checked first.
     */
    @Test
    void wrongLoginIsCounted() {
        MailAuthenticationException wrongLogin =
                new MailAuthenticationException(new MessagingException("421 535 5.7.8 Authentication failed"));

        assertThatThrownBy(() -> send(wrongLogin)).isSameAs(wrongLogin);
    }

    private static void assertServerProblem(MailException thrown) {
        assertThatThrownBy(() -> send(thrown))
                .isInstanceOf(MailServerUnavailableException.class)
                .hasCause(thrown);
    }

    private static void send(MailException thrown) {
        new SmtpEmailSender(new Recording(thrown), "no-reply@bank.local").send(MESSAGE);
    }

    /** How Spring reports a message the server refused: in its map of failed messages. */
    private static MailSendException failedSend(String serverAnswer) {
        return new MailSendException("Failed messages", null,
                Map.of(new SimpleMailMessage(), new SendFailedException(serverAnswer)));
    }

    /** A mail sender that keeps what it gets, or throws what it is given. */
    private static final class Recording extends JavaMailSenderImpl {
        private final MailException failure;
        private final List<SimpleMailMessage> sent = new ArrayList<>();

        Recording(MailException failure) {
            this.failure = failure;
        }

        @Override
        public void send(SimpleMailMessage... messages) {
            if (failure != null) {
                throw failure;
            }
            sent.addAll(List.of(messages));
        }

        @Override
        public void send(SimpleMailMessage message) {
            send(new SimpleMailMessage[] {message});
        }
    }
}
