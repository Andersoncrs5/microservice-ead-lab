package com.lab.eda.order.messaging;

import static com.lab.eda.order.messaging.TestRecords.event;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.lab.eda.order.services.DeadLetterService;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
@DisplayName("DeadLetterListener")
class DeadLetterListenerTest {

    @Mock
    private DeadLetterService deadLetterService;

    @InjectMocks
    private DeadLetterListener listener;

    @Test
    void storesTheEventAsItWasBeforeItFailed() {
        ConsumerRecord<String, String> deadLetter = event("dead-letters", "id-1", "PaymentApproved", "{}");
        deadLetter
                .headers()
                .add("kafka_dlt-original-topic", bytes("payment-events"))
                .add(
                        "kafka_dlt-original-partition",
                        ByteBuffer.allocate(4).putInt(2).array())
                .add(
                        "kafka_dlt-original-offset",
                        ByteBuffer.allocate(8).putLong(42).array())
                .add("kafka_dlt-original-consumer-group", bytes("delivery-ms-group"))
                .add("deadLetterError", bytes("carrier down"));

        listener.onMessage(deadLetter);

        ArgumentCaptor<ConsumerRecord<String, String>> original = ArgumentCaptor.captor();
        verify(deadLetterService).record(original.capture(), eq("delivery-ms-group"), eq("carrier down"));
        assertThat(original.getValue())
                .extracting(
                        ConsumerRecord::topic,
                        ConsumerRecord::partition,
                        ConsumerRecord::offset,
                        ConsumerRecord::key,
                        ConsumerRecord::value)
                .containsExactly("payment-events", 2, 42L, "key", "{}");
        assertThat(original.getValue().headers())
                .extracting(Header::key)
                .containsExactlyInAnyOrder("eventId", "eventType");
    }

    @Test
    void failsWhenTheOriginIsUnknown() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> listener.onMessage(event("dead-letters", "id-1", "PaymentApproved", "{}")))
                .withMessage("Missing required Kafka header: kafka_dlt-original-topic");
        verifyNoInteractions(deadLetterService);
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
