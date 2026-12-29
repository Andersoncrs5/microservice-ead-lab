package com.lab.eda.order.entities;

import static org.assertj.core.api.Assertions.assertThat;

import com.lab.eda.order.entities.enums.OrderStatus;
import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Order")
class OrderTest {

    private final Order order = new Order();

    @Test
    void startsPendingEmptyAndWithNoTotal() {
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(order.getItems()).isEmpty();
        assertThat(order.getTotal()).isZero();
    }

    @Test
    void addsUpTheTotalOfItsItems() {
        order.addItem(item(2, "10.50"));
        order.addItem(item(3, "0.99"));

        assertThat(order.getTotal()).isEqualByComparingTo("23.97");
        assertThat(order.getItems()).hasSize(2);
    }

    @Test
    void linksTheItemBackToTheOrder() {
        OrderItem item = item(1, "1.00");

        order.addItem(item);

        assertThat(item.getOrder()).isSameAs(order);
    }

    private static OrderItem item(int quantity, String unitPrice) {
        OrderItem item = new OrderItem();
        item.setQuantity(quantity);
        item.setUnitPrice(new BigDecimal(unitPrice));
        return item;
    }
}
