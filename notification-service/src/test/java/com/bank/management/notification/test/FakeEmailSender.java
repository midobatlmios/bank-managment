package com.bank.management.notification.test;

import com.bank.management.notification.email.EmailMessage;
import com.bank.management.notification.email.MailServerUnavailableException;
import com.bank.management.notification.email.EmailSender;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * The {@link EmailSender} every Spring test gets ({@code @Primary}): it sends nothing, it remembers.
 * A test can make it refuse the emails for one address, like a mail server that is down. Per
 * address, because other tests' emails may still be waiting in the same table.
 */
@Component
@Primary
@Profile("test")
public class FakeEmailSender implements EmailSender {
    private final List<EmailMessage> tried = new CopyOnWriteArrayList<>();
    private final Set<String> failingAddresses = ConcurrentHashMap.newKeySet();
    private final Set<String> busyAddresses = ConcurrentHashMap.newKeySet();

    @Override
    public void send(EmailMessage message) {
        tried.add(message);
        if (busyAddresses.contains(message.to())) {
            // What SmtpEmailSender turns Mailtrap's rate limit into.
            throw new MailServerUnavailableException("550 5.7.0 Too many emails per second (fake)", null);
        }
        if (failingAddresses.contains(message.to())) {
            throw new IllegalStateException("SMTP server not answering (fake)");
        }
    }

    public void failFor(String address) {
        failingAddresses.add(address);
    }

    /** The server can't take this address's emails right now (busy, over its limit, down). */
    public void busyFor(String address) {
        busyAddresses.add(address);
    }

    public void stopBeingBusyFor(String address) {
        busyAddresses.remove(address);
    }

    /** How many sends were tried, all addresses together. */
    public int triedCount() {
        return tried.size();
    }

    public void stopFailingFor(String address) {
        failingAddresses.remove(address);
    }

    /** Every try for this address, the failed ones included. */
    public List<EmailMessage> triedFor(String address) {
        return tried.stream().filter(message -> message.to().equals(address)).toList();
    }

    public void reset() {
        tried.clear();
        failingAddresses.clear();
        busyAddresses.clear();
    }
}
