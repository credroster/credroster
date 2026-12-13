package dev.credroster.support;

import dev.credroster.notification.MailSender;
import dev.credroster.notification.NotificationSettings;
import dev.credroster.notification.SmtpMailSender;
import io.micronaut.context.annotation.Replaces;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Captures email instead of sending it. Addresses in {@link #failFor} are refused, as a down server would. */
@Singleton
@Replaces(SmtpMailSender.class)
public class FakeMailSender implements MailSender {

    public final List<Mail> sent = new CopyOnWriteArrayList<>();
    public final Set<String> failFor = ConcurrentHashMap.newKeySet();

    @Override
    public void send(NotificationSettings settings, @Nullable String password, Mail mail) {
        if (failFor.contains(mail.to())) {
            throw new MailException("Connection refused", null);
        }
        sent.add(mail);
    }

    public List<Mail> to(String address) {
        return sent.stream().filter(m -> m.to().equals(address)).toList();
    }
}
