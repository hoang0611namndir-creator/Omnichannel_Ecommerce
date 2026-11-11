package com.omni.notification.service;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/** Gửi email văn bản UTF-8 qua SMTP (dev: MailHog). Trả về Message-ID để lưu provider_message_id. */
@Component
public class EmailSender {

    private final JavaMailSender mailSender;
    private final String from;

    public EmailSender(JavaMailSender mailSender, @Value("${omni.notification.from}") String from) {
        this.mailSender = mailSender;
        this.from = from;
    }

    public String send(String to, String subject, String body) {
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, false, StandardCharsets.UTF_8.name());
            helper.setFrom(from);
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(body, false);
            mailSender.send(message);
            return message.getMessageID();
        } catch (MessagingException e) {
            throw new MailPreparationException(e);
        }
    }

    static class MailPreparationException extends MailException {
        MailPreparationException(Throwable cause) {
            super("Không tạo được email", cause);
        }
    }
}
