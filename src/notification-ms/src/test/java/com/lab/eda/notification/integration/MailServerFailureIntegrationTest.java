package com.lab.eda.notification.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.lab.eda.notification.entities.Notification;
import com.lab.eda.notification.entities.enums.NotificationStatus;
import com.lab.eda.notification.repositories.InboxEventRepository;
import com.lab.eda.notification.repositories.NotificationRepository;
import com.lab.eda.notification.services.NotificationService;
import com.lab.eda.notification.support.ServiceIntegration;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@ServiceIntegration
@DisplayName("Notifications while the mail server is failing")
class MailServerFailureIntegrationTest {

    private static final int RETRY_ATTEMPTS = 3;

    private final UUID eventId = UUID.randomUUID();
    private final UUID orderId = UUID.randomUUID();

    @MockitoBean
    private JavaMailSenderImpl mailSender;

    @Autowired
    private NotificationService service;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private InboxEventRepository inboxEventRepository;

    @Test
    void retriesUntilTheEmailIsAccepted() {
        doThrow(new MailSendException("temporary failure"))
                .doNothing()
                .when(mailSender)
                .send(any(SimpleMailMessage.class));

        service.notifyOrderOutcome(eventId, "OrderConfirmed", orderId, null);

        verify(mailSender, times(2)).send(any(SimpleMailMessage.class));
        assertThat(notificationRepository.findByOrderId(orderId))
                .extracting(Notification::getStatus)
                .containsExactly(NotificationStatus.SENT);
    }

    @Test
    void storesTheFailureAfterTheLastAttempt() {
        doThrow(new MailSendException("server down")).when(mailSender).send(any(SimpleMailMessage.class));

        service.notifyOrderOutcome(eventId, "OrderConfirmed", orderId, null);

        verify(mailSender, times(RETRY_ATTEMPTS)).send(any(SimpleMailMessage.class));
        assertThat(notificationRepository.findByOrderId(orderId))
                .singleElement()
                .satisfies(notification -> {
                    assertThat(notification.getStatus()).isEqualTo(NotificationStatus.FAILED);
                    assertThat(notification.getSentAt()).isNull();
                });
        assertThat(inboxEventRepository.existsByEventId(eventId)).isTrue();
    }
}
