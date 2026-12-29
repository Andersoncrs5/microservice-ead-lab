package com.lab.eda.order.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.lab.eda.order.dto.request.CreateOrderRequest;
import com.lab.eda.order.dto.request.OrderItemRequest;
import com.lab.eda.order.dto.response.OrderItemResponse;
import com.lab.eda.order.dto.response.OrderResponse;
import com.lab.eda.order.entities.enums.OrderStatus;
import com.lab.eda.order.services.OrderService;
import com.lab.eda.order.shared.exceptions.OrderNotFoundException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

@WebMvcTest(OrderController.class)
@DisplayName("/orders")
class OrderControllerTest {

    private static final String CUSTOMER = "11111111-1111-1111-1111-111111111111";
    private static final String PRODUCT = "22222222-2222-2222-2222-222222222222";

    private final UUID orderId = UUID.randomUUID();

    @Autowired
    private MockMvcTester mvc;

    @MockitoBean
    private OrderService orderService;

    @Test
    void createsAnOrder() {
        when(orderService.createOrder(any())).thenReturn(response());

        MvcTestResult result = post(body('"' + CUSTOMER + '"', item('"' + PRODUCT + '"', "2", "10.50")));

        assertThat(result).hasStatus(HttpStatus.CREATED).hasHeader("Location", "http://localhost/orders/" + orderId);
        assertThat(result).bodyJson().extractingPath("$.id").isEqualTo(orderId.toString());
        assertThat(result).bodyJson().extractingPath("$.status").isEqualTo("PENDING");
        assertThat(result).bodyJson().extractingPath("$.items[0].productId").isEqualTo(PRODUCT);
        verify(orderService)
                .createOrder(new CreateOrderRequest(
                        UUID.fromString(CUSTOMER),
                        List.of(new OrderItemRequest(UUID.fromString(PRODUCT), 2, new BigDecimal("10.50")))));
    }

    @ParameterizedTest(name = "{0}: {1}")
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            value = {
                "items[0].productId | productId is required                 | null | 1    | 10",
                "items[0].quantity  | quantity is required                  | ID   | null | 10",
                "items[0].quantity  | quantity must be at least 1           | ID   | 0    | 10",
                "items[0].unitPrice | unitPrice is required                 | ID   | 1    | null",
                "items[0].unitPrice | unitPrice must be greater than zero   | ID   | 1    | 0"
            })
    void rejectsAnInvalidItem(String field, String message, String productId, String quantity, String unitPrice) {
        String product = "ID".equals(productId) ? '"' + PRODUCT + '"' : productId;

        assertValidationError(post(body('"' + CUSTOMER + '"', item(product, quantity, unitPrice))), field, message);
    }

    @Test
    void rejectsAnOrderWithoutACustomer() {
        assertValidationError(
                post(body("null", item('"' + PRODUCT + '"', "1", "10"))), "customerId", "customerId is required");
    }

    @Test
    void rejectsAnOrderWithoutItems() {
        assertValidationError(post(body('"' + CUSTOMER + '"', "")), "items", "items must not be empty");
    }

    @Test
    void rejectsABodyThatIsNotValidJson() {
        assertThat(post("not json")).hasStatus(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(orderService);
    }

    @Test
    void returnsAnOrder() {
        when(orderService.getOrder(orderId)).thenReturn(response());

        MvcTestResult result = mvc.get().uri("/orders/{id}", orderId).exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.id").isEqualTo(orderId.toString());
        assertThat(result).bodyJson().extractingPath("$.customerId").isEqualTo(CUSTOMER);
        assertThat(result).bodyJson().extractingPath("$.total").isEqualTo(21.0);
    }

    @Test
    void answers404WhenTheOrderDoesNotExist() {
        when(orderService.getOrder(orderId)).thenThrow(new OrderNotFoundException(orderId));

        MvcTestResult result = mvc.get().uri("/orders/{id}", orderId).exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Order Not Found");
        assertThat(result).bodyJson().extractingPath("$.detail").isEqualTo("Order not found: " + orderId);
    }

    @Test
    void rejectsAnIdThatIsNotAUuid() {
        assertThat(mvc.get().uri("/orders/abc")).hasStatus(HttpStatus.BAD_REQUEST);
    }

    private void assertValidationError(MvcTestResult result, String field, String message) {
        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Validation Error");
        assertThat(result).bodyJson().extractingPath("$.errors").asMap().containsExactly(entry(field, message));
        verifyNoInteractions(orderService);
    }

    private MvcTestResult post(String body) {
        return mvc.post()
                .uri("/orders")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body)
                .exchange();
    }

    private static String body(String customerId, String items) {
        return "{\"customerId\": " + customerId + ", \"items\": [" + items + "]}";
    }

    private static String item(String productId, String quantity, String unitPrice) {
        return "{\"productId\": " + productId + ", \"quantity\": " + quantity + ", \"unitPrice\": " + unitPrice + "}";
    }

    private OrderResponse response() {
        return new OrderResponse(
                orderId,
                UUID.fromString(CUSTOMER),
                OrderStatus.PENDING,
                new BigDecimal("21.00"),
                List.of(new OrderItemResponse(UUID.randomUUID(), UUID.fromString(PRODUCT), 2, new BigDecimal("10.50"))),
                Instant.now(),
                Instant.now());
    }
}
