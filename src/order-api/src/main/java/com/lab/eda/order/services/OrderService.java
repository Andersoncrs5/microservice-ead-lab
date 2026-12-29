package com.lab.eda.order.services;

import com.lab.eda.order.dto.request.CreateOrderRequest;
import com.lab.eda.order.dto.request.OrderItemRequest;
import com.lab.eda.order.dto.response.OrderResponse;
import com.lab.eda.order.entities.Order;
import com.lab.eda.order.entities.OrderItem;
import com.lab.eda.order.entities.OutboxEvent;
import com.lab.eda.order.entities.enums.OutboxStatus;
import com.lab.eda.order.events.OrderCreatedEvent;
import com.lab.eda.order.repositories.OrderRepository;
import com.lab.eda.order.repositories.OutboxEventRepository;
import com.lab.eda.order.shared.exceptions.OrderNotFoundException;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@Service
public class OrderService {

    private static final String AGGREGATE_TYPE_ORDER = "Order";
    private static final String EVENT_TYPE_ORDER_CREATED = "OrderCreated";

    private final OrderRepository orderRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;
    private final Tracer tracer;

    public OrderService(
            OrderRepository orderRepository,
            OutboxEventRepository outboxEventRepository,
            ObjectMapper objectMapper,
            Tracer tracer) {
        this.orderRepository = orderRepository;
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
        this.tracer = tracer;
    }

    @Transactional
    public OrderResponse createOrder(CreateOrderRequest request) {
        Order order = new Order();
        order.setCustomerId(request.customerId());

        for (OrderItemRequest itemReq : request.items()) {
            OrderItem item = new OrderItem();
            item.setProductId(itemReq.productId());
            item.setQuantity(itemReq.quantity());
            item.setUnitPrice(itemReq.unitPrice());
            order.addItem(item);
        }

        Order savedOrder = orderRepository.save(order);

        OutboxEvent outboxEvent = new OutboxEvent();
        outboxEvent.setAggregateType(AGGREGATE_TYPE_ORDER);
        outboxEvent.setAggregateId(savedOrder.getId());
        outboxEvent.setEventType(EVENT_TYPE_ORDER_CREATED);
        outboxEvent.setPayload(serializeEvent(OrderCreatedEvent.from(savedOrder)));
        outboxEvent.setTraceparent(currentTraceparent());
        outboxEvent.setStatus(OutboxStatus.PENDING);

        outboxEventRepository.save(outboxEvent);

        return OrderResponse.from(savedOrder);
    }

    @Transactional(readOnly = true)
    public OrderResponse getOrder(UUID id) {
        Order order = orderRepository.findWithItemsById(id).orElseThrow(() -> new OrderNotFoundException(id));
        return OrderResponse.from(order);
    }

    private String serializeEvent(OrderCreatedEvent event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Failed to serialize OrderCreatedEvent", ex);
        }
    }

    private String currentTraceparent() {
        Span span = tracer.currentSpan();
        if (span == null) {
            return null;
        }
        TraceContext ctx = span.context();
        String sampled = Boolean.TRUE.equals(ctx.sampled()) ? "01" : "00";
        return "00-" + ctx.traceId() + "-" + ctx.spanId() + "-" + sampled;
    }
}
