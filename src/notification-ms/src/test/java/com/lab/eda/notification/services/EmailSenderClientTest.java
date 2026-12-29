package com.lab.eda.notification.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

@ExtendWith(MockitoExtension.class)
@DisplayName("EmailSenderClient")
class EmailSenderClientTest {

    @Mock
    private JavaMailSender mailSender;

    @Test
    void sendsAPlainTextMessageFromTheConfiguredAddress() {
        EmailSenderClient client = new EmailSenderClient(mailSender, "no-reply@lab.test");

        client.sendEmail("customer@lab.test", "Subject", "Body");

        ArgumentCaptor<SimpleMailMessage> message = ArgumentCaptor.captor();
        verify(mailSender).send(message.capture());
        assertThat(message.getValue()).satisfies(sent -> {
            assertThat(sent.getFrom()).isEqualTo("no-reply@lab.test");
            assertThat(sent.getTo()).containsExactly("customer@lab.test");
            assertThat(sent.getSubject()).isEqualTo("Subject");
            assertThat(sent.getText()).isEqualTo("Body");
        });
    }

    @Test
    void letsMailServerErrorsReachTheCaller() {
        EmailSenderClient client = new EmailSenderClient(mailSender, "no-reply@lab.test");
        doThrow(new MailSendException("server down")).when(mailSender).send(any(SimpleMailMessage.class));

        assertThatThrownBy(() -> client.sendEmail("customer@lab.test", "Subject", "Body"))
                .isInstanceOf(MailSendException.class)
                .hasMessage("server down");
    }
}
