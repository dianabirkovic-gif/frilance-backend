package com.frilanceos.backend.common.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * Sends through SMTP when one is configured (Spring Boot creates a
 * {@link JavaMailSender} only when {@code SPRING_MAIL_HOST} is set), and
 * otherwise only logs that a mail would have gone out. The body is logged only
 * when {@code app.mail.log-body} is on — the dev profile turns it on so a local
 * reset link can be copied from the console; elsewhere a body can hold a live
 * reset token and must never reach a log.
 */
@Component
public class DefaultOutgoingMail implements OutgoingMail {

    private static final Logger log = LoggerFactory.getLogger(DefaultOutgoingMail.class);

    private final JavaMailSender mailSender;
    private final String from;
    private final boolean logBody;

    public DefaultOutgoingMail(ObjectProvider<JavaMailSender> mailSender,
                               @Value("${app.mail.from:}") String from,
                               @Value("${app.mail.log-body:false}") boolean logBody) {
        this.mailSender = mailSender.getIfAvailable();
        this.from = from;
        this.logBody = logBody;
        if (this.mailSender == null) {
            log.warn("No SMTP server configured (SPRING_MAIL_HOST): e-mails such as password-reset links "
                    + "will NOT be delivered, only logged.");
        }
    }

    @Override
    public void send(String to, String subject, String textBody) {
        if (mailSender == null) {
            log.info("Mail not sent (no SMTP configured): subject='{}'", subject);
            if (logBody) {
                log.info("Mail body for {}:\n{}", to, textBody);
            }
            return;
        }
        SimpleMailMessage message = new SimpleMailMessage();
        if (!from.isBlank()) {
            message.setFrom(from);
        }
        message.setTo(to);
        message.setSubject(subject);
        message.setText(textBody);
        try {
            mailSender.send(message);
        } catch (RuntimeException ex) {
            // Never the recipient or body: the caller's answer must not depend on this.
            log.error("Sending mail '{}' failed: {}", subject, ex.getMessage());
        }
    }
}
