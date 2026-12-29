package com.lab.eda.notification.services;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

@Component
public class EmailSenderClient {

    private static final Logger log = LoggerFactory.getLogger(EmailSenderClient.class);

    private final JavaMailSender mailSender;
    private final String fromAddress;

    public EmailSenderClient(
            JavaMailSender mailSender,
            @Value("${notification.mail.from:no-reply@eda-lab.local}") String fromAddress) {
        this.mailSender = mailSender;
        this.fromAddress = fromAddress;
    }

    @Retry(name = "notification-email")
    @CircuitBreaker(name = "notification-email")
    public void sendEmail(String recipient, String subject, String body) {
        SimpleMailMessage message = new SimpleMailMessage();

        message.setFrom(fromAddress);
        message.setTo(recipient);
        message.setSubject(subject);
        message.setText(body);
        mailSender.send(message);

        log.info("Email sent to={} subject={}", recipient, subject);
    }
}