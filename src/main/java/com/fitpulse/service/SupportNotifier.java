package com.fitpulse.service;

import com.fitpulse.model.entity.SupportMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * Emails the support address when a new message arrives.
 * Sends only when SMTP is configured (spring.mail.host, e.g. in .env); otherwise it only logs.
 * The message itself stays in the database and in /admin/messages either way.
 */
@Component
public class SupportNotifier {
    private static final Logger LOG = LoggerFactory.getLogger(SupportNotifier.class);
    private final ObjectProvider<JavaMailSender> mail;
    private final String supportEmail;
    private final String from;
    private final String publicUrl;
    private final boolean enabled;

    public SupportNotifier(ObjectProvider<JavaMailSender> mail,
                           @Value("${fitpulse.support.email}") String supportEmail,
                           @Value("${spring.mail.username:}") String from,
                           @Value("${fitpulse.public-url}") String publicUrl,
                           @Value("${fitpulse.support.notify:true}") boolean enabled) {
        this.mail = mail;
        this.supportEmail = supportEmail;
        this.from = from.isBlank() ? supportEmail : from;
        this.publicUrl = publicUrl.replaceAll("/+$", "");
        this.enabled = enabled;
    }

    /** True when an email would actually be sent. */
    public boolean active() {
        return enabled && !supportEmail.isBlank() && mail.getIfAvailable() != null;
    }

    /** Builds the notification; separate from sending so it can be checked without SMTP. */
    public SimpleMailMessage message(SupportMessage message) {
        var email = new SimpleMailMessage();
        email.setTo(supportEmail);
        email.setFrom(from);
        email.setReplyTo(oneLine(message.getReplyEmail()));
        email.setSubject("[FitPulse] Ново съобщение: " + oneLine(message.getSubject()));
        email.setText("""
                Ново съобщение до поддръжката на FitPulse.

                Категория: %s
                Тема: %s
                Отговор до: %s

                %s

                Отвори в админ панела: %s/admin/messages/%d
                (Ако отговориш на този имейл, отговорът отива директно до подателя.)
                """.formatted(message.getCategory().getDisplayName(), oneLine(message.getSubject()),
                oneLine(message.getReplyEmail()), message.getDescription(), publicUrl, message.getId()));
        return email;
    }

    /** Called after the message is saved; runs off the request thread so a slow SMTP server never delays the user. */
    public void newMessage(SupportMessage message) {
        if (!active()) {
            LOG.info("New support message {}: email notification is off (no SMTP configured)", message.getId());
            return;
        }
        var email = message(message);
        var sender = mail.getObject();
        Thread.ofVirtual().name("support-notify-" + message.getId()).start(() -> {
            try {
                sender.send(email);
            } catch (MailException e) {
                LOG.warn("Cannot email support message {} to the support address: {}", message.getId(), e.getMessage());
            }
        });
    }

    private static String oneLine(String value) {
        return value == null ? "" : value.replaceAll("[\\r\\n]+", " ").strip();
    }
}
