package com.lab.eda.delivery.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.lab.eda.delivery.entities.Delivery;
import com.lab.eda.delivery.entities.InboxEvent;
import com.lab.eda.delivery.entities.OutboxEvent;
import com.lab.eda.delivery.entities.enums.DeliveryStatus;
import com.lab.eda.delivery.entities.enums.OutboxStatus;
import com.lab.eda.delivery.events.DeliveryFailedEvent;
import com.lab.eda.delivery.events.DeliveryScheduledEvent;
import com.lab.eda.delivery.repositories.DeliveryRepository;
import com.lab.eda.delivery.repositories.InboxEventRepository;
import com.lab.eda.delivery.repositories.OutboxEventRepository;
import com.lab.eda.delivery.services.CarrierClient.CarrierScheduleResult;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(MockitoExtension.class)
@DisplayName("DeliveryService")
class DeliveryServiceTest {

    private static final String TRACEPARENT = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
    private static final String ADDRESS = "Rua das Flores, 100";

    private final UUID eventId = UUID.randomUUID();
    private final UUID orderId = UUID.randomUUID();
    private final UUID deliveryId = UUID.randomUUID();
    private final ObjectMapper objectMapper = JsonMapper.builder().build();

    @Mock
    private DeliveryRepository deliveryRepository;

    @Mock
    private OutboxEventRepository outboxEventRepository;

    @Mock
    private InboxEventRepository inboxEventRepository;

    @Mock
    private CarrierClient carrierClient;

    private DeliveryService service;

    @BeforeEach
    void setUp() {
        service = serviceWithTimeout(5);
        lenient().when(deliveryRepository.save(any())).thenAnswer(call -> {
            Delivery delivery = call.getArgument(0);
            delivery.setId(deliveryId);
            return delivery;
        });
    }

    @Test
    void savesAndAnnouncesAScheduledDelivery() {
        carrierAnswers(ADDRESS, new CarrierScheduleResult(true, "Scheduled"));

        schedule(ADDRESS);

        assertThat(savedDelivery())
                .extracting(Delivery::getOrderId, Delivery::getAddress, Delivery::getStatus)
                .containsExactly(orderId, ADDRESS, DeliveryStatus.SCHEDULED);
        DeliveryScheduledEvent event = announced("DeliveryScheduled", DeliveryScheduledEvent.class);
        assertThat(event)
                .extracting(
                        DeliveryScheduledEvent::orderId,
                        DeliveryScheduledEvent::deliveryId,
                        DeliveryScheduledEvent::address)
                .containsExactly(orderId, deliveryId, ADDRESS);
        assertThat(event.occurredAt()).isCloseTo(Instant.now(), within(10, ChronoUnit.SECONDS));
        assertRecordedInInbox();
    }

    @Test
    void savesAndAnnouncesAFailedDeliveryWithTheReason() {
        carrierAnswers(ADDRESS, new CarrierScheduleResult(false, "No route"));

        schedule(ADDRESS);

        assertThat(savedDelivery().getStatus()).isEqualTo(DeliveryStatus.FAILED);
        assertThat(announced("DeliveryFailed", DeliveryFailedEvent.class))
                .extracting(
                        DeliveryFailedEvent::orderId,
                        DeliveryFailedEvent::deliveryId,
                        DeliveryFailedEvent::address,
                        DeliveryFailedEvent::reason)
                .containsExactly(orderId, deliveryId, ADDRESS, "No route");
        assertRecordedInInbox();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "  "})
    void usesTheDefaultAddressWhenTheEventHasNone(String address) {
        carrierAnswers("Default Lab Address, 100", new CarrierScheduleResult(true, "Scheduled"));

        schedule(address);

        assertThat(savedDelivery().getAddress()).isEqualTo("Default Lab Address, 100");
    }

    @Test
    void reusesTheDeliveryTheOrderAlreadyHas() {
        Delivery existing = new Delivery();
        existing.setOrderId(orderId);
        existing.setAddress(ADDRESS);
        existing.markFailed();
        when(deliveryRepository.findByOrderId(orderId)).thenReturn(Optional.of(existing));
        carrierAnswers(ADDRESS, new CarrierScheduleResult(true, "Scheduled"));

        schedule(ADDRESS);

        assertThat(savedDelivery()).isSameAs(existing);
        assertThat(existing.getStatus()).isEqualTo(DeliveryStatus.SCHEDULED);
    }

    @Test
    void ignoresAnEventThatWasAlreadyProcessed() {
        when(inboxEventRepository.existsByEventId(eventId)).thenReturn(true);

        schedule(ADDRESS);

        verifyNoInteractions(carrierClient, deliveryRepository, outboxEventRepository);
        verify(inboxEventRepository, never()).save(any());
    }

    @Test
    void recordsNothingWhenTheCarrierCallFails() {
        when(carrierClient.scheduleDelivery(orderId, ADDRESS))
                .thenReturn(CompletableFuture.failedFuture(new IllegalArgumentException("carrier down")));

        assertThatIllegalStateException()
                .isThrownBy(() -> schedule(ADDRESS))
                .withMessage("Failed to schedule delivery for order " + orderId)
                .withCauseInstanceOf(ExecutionException.class)
                .withRootCauseInstanceOf(IllegalArgumentException.class);
        assertNothingRecorded();
    }

    @Test
    void recordsNothingWhenTheCarrierTakesTooLong() {
        service = serviceWithTimeout(0);
        when(carrierClient.scheduleDelivery(orderId, ADDRESS)).thenReturn(new CompletableFuture<>());

        assertThatIllegalStateException()
                .isThrownBy(() -> schedule(ADDRESS))
                .withCauseInstanceOf(TimeoutException.class);
        assertNothingRecorded();
    }

    @Test
    void keepsTheInterruptFlagWhenInterrupted() {
        when(carrierClient.scheduleDelivery(orderId, ADDRESS)).thenReturn(new CompletableFuture<>());
        Thread.currentThread().interrupt();

        assertThatIllegalStateException()
                .isThrownBy(() -> schedule(ADDRESS))
                .withCauseInstanceOf(InterruptedException.class);

        assertThat(Thread.interrupted()).as("interrupt flag").isTrue();
        assertNothingRecorded();
    }

    private void schedule(String address) {
        service.scheduleForOrder(eventId, "PaymentApproved", TRACEPARENT, orderId, address);
    }

    private void carrierAnswers(String address, CarrierScheduleResult result) {
        when(carrierClient.scheduleDelivery(eq(orderId), eq(address)))
                .thenReturn(CompletableFuture.completedFuture(result));
    }

    private Delivery savedDelivery() {
        ArgumentCaptor<Delivery> delivery = ArgumentCaptor.captor();
        verify(deliveryRepository).save(delivery.capture());
        return delivery.getValue();
    }

    private <T> T announced(String eventType, Class<T> payloadType) {
        ArgumentCaptor<OutboxEvent> outbox = ArgumentCaptor.captor();
        verify(outboxEventRepository).save(outbox.capture());
        assertThat(outbox.getValue())
                .extracting(
                        OutboxEvent::getAggregateType,
                        OutboxEvent::getAggregateId,
                        OutboxEvent::getEventType,
                        OutboxEvent::getTraceparent,
                        OutboxEvent::getStatus)
                .containsExactly("Delivery", orderId, eventType, TRACEPARENT, OutboxStatus.PENDING);
        return objectMapper.readValue(outbox.getValue().getPayload(), payloadType);
    }

    private void assertRecordedInInbox() {
        ArgumentCaptor<InboxEvent> inbox = ArgumentCaptor.captor();
        verify(inboxEventRepository).save(inbox.capture());
        assertThat(inbox.getValue())
                .extracting(InboxEvent::getEventId, InboxEvent::getEventType)
                .containsExactly(eventId, "PaymentApproved");
    }

    private void assertNothingRecorded() {
        verify(deliveryRepository, never()).save(any());
        verifyNoInteractions(outboxEventRepository);
        verify(inboxEventRepository, never()).save(any());
    }

    private DeliveryService serviceWithTimeout(long seconds) {
        return new DeliveryService(
                deliveryRepository, outboxEventRepository, inboxEventRepository, carrierClient, objectMapper, seconds);
    }
}
