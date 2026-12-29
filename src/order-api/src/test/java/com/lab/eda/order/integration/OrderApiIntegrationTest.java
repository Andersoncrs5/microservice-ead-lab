package com.lab.eda.order.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

import com.lab.eda.order.dto.response.OrderResponse;
import com.lab.eda.order.entities.Order;
import com.lab.eda.order.entities.OrderItem;
import com.lab.eda.order.entities.OutboxEvent;
import com.lab.eda.order.entities.enums.OrderStatus;
import com.lab.eda.order.entities.enums.OutboxStatus;
import com.lab.eda.order.events.OrderCreatedEvent;
import com.lab.eda.order.repositories.OrderRepository;
import com.lab.eda.order.repositories.OutboxEventRepository;
import com.lab.eda.order.support.KafkaProbe;
import com.lab.eda.order.support.ServiceIntegration;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.ObjectMapper;

@ServiceIntegration
@DisplayName("Orders from HTTP to Postgres and order-events")
class OrderApiIntegrationTest {

    private static final String ORDERS = "order-events";

    private final UUID customerId = UUID.randomUUID();
    private final UUID productId = UUID.randomUUID();

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private KafkaProbe kafka;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void createdOrdersAreStoredAndCanBeReadBack() {
        MvcTestResult created = createOrder(2);

        assertThat(created).hasStatus(HttpStatus.CREATED);
        OrderResponse order = body(created);
        assertThat(orderRepository.findWithItemsById(order.id())).get().satisfies(stored -> {
            assertThat(stored)
                    .extracting(Order::getCustomerId, Order::getStatus, Order::getTotal)
                    .containsExactly(customerId, OrderStatus.PENDING, new BigDecimal("39.98"));
            assertThat(stored.getItems())
                    .extracting(OrderItem::getProductId, OrderItem::getQuantity, OrderItem::getUnitPrice)
                    .containsExactly(tuple(productId, 2, new BigDecimal("19.99")));
        });

        String location = created.getResponse().getHeader("Location");
        MvcTestResult found = mvc.get().uri(location).exchange();
        assertThat(found).hasStatusOk();
        assertThat(body(found))
                .extracting(OrderResponse::id, OrderResponse::customerId, OrderResponse::status)
                .containsExactly(order.id(), customerId, OrderStatus.PENDING);
    }

    @Test
    void publishesOrderCreatedOnceWithTheTraceOfTheRequest() {
        UUID orderId = body(createOrder(2)).id();

        ConsumerRecord<String, String> published = kafka.awaitEvent(ORDERS, orderId, "OrderCreated");
        OrderCreatedEvent event = objectMapper.readValue(published.value(), OrderCreatedEvent.class);
        assertThat(event.orderId()).isEqualTo(orderId);
        assertThat(event.customerId()).isEqualTo(customerId);
        assertThat(event.total()).isEqualByComparingTo("39.98");
        assertThat(event.items()).containsExactly(new OrderCreatedEvent.Item(productId, 2, new BigDecimal("19.99")));

        UUID outboxId = UUID.fromString(KafkaProbe.header(published, "eventId"));
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(outboxEventRepository.findById(outboxId))
                        .get()
                        .extracting(OutboxEvent::getStatus)
                        .isEqualTo(OutboxStatus.SENT));
        OutboxEvent outbox = outboxEventRepository.findById(outboxId).orElseThrow();
        assertThat(outbox.getTraceparent()).matches("00-[0-9a-f]{32}-[0-9a-f]{16}-01");
        assertThat(published.headers().headers("traceparent"))
                .extracting(header -> new String(header.value(), StandardCharsets.UTF_8))
                .contains(outbox.getTraceparent())
                // KafkaTemplate adds a header of its own, and the consumers follow the last one.
                .allSatisfy(header -> assertThat(header.split("-")[1])
                        .isEqualTo(outbox.getTraceparent().split("-")[1]));
        assertThat(kafka.eventsFor(ORDERS, orderId)).hasSize(1);
    }

    @Test
    void anInvalidOrderIsNeitherStoredNorPublished() {
        long ordersBefore = orderRepository.count();
        long eventsBefore = outboxEventRepository.count();

        assertThat(createOrder(0)).hasStatus(HttpStatus.BAD_REQUEST);

        assertThat(orderRepository.count()).isEqualTo(ordersBefore);
        assertThat(outboxEventRepository.count()).isEqualTo(eventsBefore);
    }

    @Test
    void answers404ForAnUnknownOrder() {
        assertThat(mvc.get().uri("/orders/{id}", UUID.randomUUID())).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void servesTheApiDocumentation() {
        assertThat(mvc.get().uri("/docs")).hasStatus3xxRedirection().hasRedirectedUrl("/docs/index.html");
        assertThat(mvc.get().uri("/docs/index.html")).hasStatusOk();
        assertThat(mvc.get().uri("/v3/api-docs"))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.info.title")
                .isEqualTo("Order API");
    }

    private MvcTestResult createOrder(int quantity) {
        String json = """
                {"customerId": "%s", "items": [{"productId": "%s", "quantity": %d, "unitPrice": 19.99}]}
                """.formatted(customerId, productId, quantity);
        return mvc.post()
                .uri("/orders")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json)
                .exchange();
    }

    private OrderResponse body(MvcTestResult result) {
        return objectMapper.readValue(result.getResponse().getContentAsByteArray(), OrderResponse.class);
    }
}
