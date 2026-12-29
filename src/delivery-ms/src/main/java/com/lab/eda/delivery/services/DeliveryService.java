package com.lab.eda.delivery.services;

import com.lab.eda.delivery.entities.Delivery;
import com.lab.eda.delivery.entities.InboxEvent;
import com.lab.eda.delivery.entities.OutboxEvent;
import com.lab.eda.delivery.entities.enums.OutboxStatus;
import com.lab.eda.delivery.events.DeliveryFailedEvent;
import com.lab.eda.delivery.events.DeliveryScheduledEvent;
import com.lab.eda.delivery.repositories.DeliveryRepository;
import com.lab.eda.delivery.repositories.InboxEventRepository;
import com.lab.eda.delivery.repositories.OutboxEventRepository;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Service
public class DeliveryService {

    private static final Logger log = LoggerFactory.getLogger(DeliveryService.class);
    private static final String AGGREGATE_TYPE_DELIVERY = "Delivery";
    private static final String EVENT_TYPE_DELIVERY_SCHEDULED = "DeliveryScheduled";
    private static final String EVENT_TYPE_DELIVERY_FAILED = "DeliveryFailed";
    private static final String DEFAULT_ADDRESS = "Default Lab Address, 100";

    private final DeliveryRepository deliveryRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final InboxEventRepository inboxEventRepository;
    private final CarrierClient carrierClient;
    private final ObjectMapper objectMapper;
    private final long carrierTimeoutSeconds;

    public DeliveryService(
            DeliveryRepository deliveryRepository,
            OutboxEventRepository outboxEventRepository,
            InboxEventRepository inboxEventRepository,
            CarrierClient carrierClient,
            ObjectMapper objectMapper,
            @Value("${delivery.carrier.timeout-seconds:5}") long carrierTimeoutSeconds) {
        this.deliveryRepository = deliveryRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.inboxEventRepository = inboxEventRepository;
        this.carrierClient = carrierClient;
        this.objectMapper = objectMapper;
        this.carrierTimeoutSeconds = carrierTimeoutSeconds;
    }

    @Transactional
    public void scheduleForOrder(
            UUID eventId, String eventType, String traceparent, UUID orderId, String address) {
        if (inboxEventRepository.existsByEventId(eventId)) {
            log.info("Duplicate delivery event ignored eventId={} orderId={}", eventId, orderId);
            return;
        }

        String resolvedAddress =
                (address == null || address.isBlank()) ? DEFAULT_ADDRESS : address;

        Delivery delivery = deliveryRepository.findByOrderId(orderId).orElseGet(() -> {
            Delivery created = new Delivery();
            created.setOrderId(orderId);
            created.setAddress(resolvedAddress);
            return created;
        });

        CarrierClient.CarrierScheduleResult result = callCarrier(orderId, resolvedAddress);
        if (result.scheduled()) {
            delivery.markScheduled();
            Delivery saved = deliveryRepository.save(delivery);
            saveOutboxEvent(
                    orderId,
                    EVENT_TYPE_DELIVERY_SCHEDULED,
                    serialize(new DeliveryScheduledEvent(
                            orderId, saved.getId(), saved.getAddress(), Instant.now())),
                    traceparent);
        } else {
            delivery.markFailed();
            Delivery saved = deliveryRepository.save(delivery);
            saveOutboxEvent(
                    orderId,
                    EVENT_TYPE_DELIVERY_FAILED,
                    serialize(new DeliveryFailedEvent(
                            orderId,
                            saved.getId(),
                            saved.getAddress(),
                            result.reason(),
                            Instant.now())),
                    traceparent);
        }

        recordInboxEvent(eventId, eventType);
    }

    private CarrierClient.CarrierScheduleResult callCarrier(UUID orderId, String address) {
        try {
            return carrierClient.scheduleDelivery(orderId, address).get(carrierTimeoutSeconds, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while scheduling delivery for order " + orderId, ex);
        } catch (ExecutionException | TimeoutException ex) {
            throw new IllegalStateException("Failed to schedule delivery for order " + orderId, ex);
        }
    }

    private void saveOutboxEvent(UUID orderId, String eventType, String payload, String traceparent) {
        OutboxEvent outboxEvent = new OutboxEvent();
        outboxEvent.setAggregateType(AGGREGATE_TYPE_DELIVERY);
        outboxEvent.setAggregateId(orderId);
        outboxEvent.setEventType(eventType);
        outboxEvent.setPayload(payload);
        outboxEvent.setTraceparent(traceparent);
        outboxEvent.setStatus(OutboxStatus.PENDING);
        outboxEventRepository.save(outboxEvent);
    }

    private void recordInboxEvent(UUID eventId, String eventType) {
        InboxEvent inboxEvent = new InboxEvent();
        inboxEvent.setEventId(eventId);
        inboxEvent.setEventType(eventType);
        inboxEvent.setProcessedAt(Instant.now());
        inboxEventRepository.save(inboxEvent);
    }

    private String serialize(Object payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to serialize delivery event", ex);
        }
    }
}