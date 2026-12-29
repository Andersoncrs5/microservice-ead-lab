package com.lab.eda.inventory.services;

import com.lab.eda.inventory.entities.InboxEvent;
import com.lab.eda.inventory.entities.OutboxEvent;
import com.lab.eda.inventory.entities.Product;
import com.lab.eda.inventory.entities.StockReservation;
import com.lab.eda.inventory.entities.enums.OutboxStatus;
import com.lab.eda.inventory.entities.enums.ReservationStatus;
import com.lab.eda.inventory.events.OrderCreatedEvent;
import com.lab.eda.inventory.events.StockRejectedEvent;
import com.lab.eda.inventory.events.StockReservedEvent;
import com.lab.eda.inventory.repositories.InboxEventRepository;
import com.lab.eda.inventory.repositories.OutboxEventRepository;
import com.lab.eda.inventory.repositories.ProductRepository;
import com.lab.eda.inventory.repositories.StockReservationRepository;
import io.github.resilience4j.retry.annotation.Retry;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Service
public class InventoryService {

    private static final Logger log = LoggerFactory.getLogger(InventoryService.class);
    private static final String AGGREGATE_TYPE_INVENTORY = "Inventory";
    private static final String EVENT_TYPE_STOCK_RESERVED = "StockReserved";
    private static final String EVENT_TYPE_STOCK_REJECTED = "StockRejected";

    private final ProductRepository productRepository;
    private final StockReservationRepository reservationRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final InboxEventRepository inboxEventRepository;
    private final ObjectMapper objectMapper;

    public InventoryService(
            ProductRepository productRepository,
            StockReservationRepository reservationRepository,
            OutboxEventRepository outboxEventRepository,
            InboxEventRepository inboxEventRepository,
            ObjectMapper objectMapper) {
        this.productRepository = productRepository;
        this.reservationRepository = reservationRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.inboxEventRepository = inboxEventRepository;
        this.objectMapper = objectMapper;
    }

    @Retry(name = "inventory-reserve")
    @Transactional
    public void handleOrderCreated(UUID eventId, String eventType, String traceparent, OrderCreatedEvent event) {
        if (inboxEventRepository.existsByEventId(eventId)) {
            log.info("Duplicate event ignored eventId={} orderId={}", eventId, event.orderId());
            return;
        }

        List<StockReservation> createdReservations = new ArrayList<>();
        List<StockReservedEvent.ReservedItem> reservedItems = new ArrayList<>();
        String rejectionReason = null;

        for (OrderCreatedEvent.Item item : event.items()) {
            Product product = productRepository.findById(item.productId()).orElse(null);
            if (product == null) {
                rejectionReason = "Product not found: " + item.productId();
                break;
            }

            if (product.getAvailableQty() < item.quantity()) {
                rejectionReason = "Insufficient stock for product: " + item.productId();
                break;
            }

            product.reserve(item.quantity());
            productRepository.save(product);

            StockReservation reservation = new StockReservation();
            reservation.setOrderId(event.orderId());
            reservation.setProductId(item.productId());
            reservation.setQuantity(item.quantity());
            reservation.setStatus(ReservationStatus.RESERVED);
            createdReservations.add(reservationRepository.save(reservation));

            reservedItems.add(new StockReservedEvent.ReservedItem(item.productId(), item.quantity()));
        }

        if (rejectionReason != null) {
            releaseReservations(createdReservations);
            saveOutboxEvent(
                    event.orderId(),
                    EVENT_TYPE_STOCK_REJECTED,
                    serialize(new StockRejectedEvent(event.orderId(), rejectionReason, Instant.now())),
                    traceparent);
        } else {
            saveOutboxEvent(
                    event.orderId(),
                    EVENT_TYPE_STOCK_RESERVED,
                    serialize(new StockReservedEvent(event.orderId(), event.total(), reservedItems, Instant.now())),
                    traceparent);
        }

        recordInboxEvent(eventId, eventType);
    }

    /** Compensates the reservation when a later step of the saga cancels the order. */
    @Retry(name = "inventory-reserve")
    @Transactional
    public void handleOrderCancelled(UUID eventId, String eventType, UUID orderId) {
        if (inboxEventRepository.existsByEventId(eventId)) {
            log.info("Duplicate event ignored eventId={} orderId={}", eventId, orderId);
            return;
        }

        List<StockReservation> reservations =
                reservationRepository.findByOrderIdAndStatus(orderId, ReservationStatus.RESERVED);
        releaseReservations(reservations);
        log.info("Released {} reservations of cancelled orderId={}", reservations.size(), orderId);

        recordInboxEvent(eventId, eventType);
    }

    private void releaseReservations(List<StockReservation> reservations) {
        for (StockReservation reservation : reservations) {
            productRepository.findById(reservation.getProductId()).ifPresent(product -> {
                product.release(reservation.getQuantity());
                productRepository.save(product);
            });
            reservation.setStatus(ReservationStatus.RELEASED);
            reservationRepository.save(reservation);
        }
    }

    private void saveOutboxEvent(UUID orderId, String eventType, String payload, String traceparent) {
        OutboxEvent outboxEvent = new OutboxEvent();
        outboxEvent.setAggregateType(AGGREGATE_TYPE_INVENTORY);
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
            throw new IllegalStateException("Failed to serialize inventory event", ex);
        }
    }
}
