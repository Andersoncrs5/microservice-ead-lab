package com.lab.eda.order.repositories;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.lab.eda.order.entities.Order;
import com.lab.eda.order.entities.OrderItem;
import com.lab.eda.order.entities.enums.OrderStatus;
import com.lab.eda.order.support.PostgresTestConfiguration;
import java.math.BigDecimal;
import java.util.UUID;
import org.hibernate.Hibernate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

@DataJpaTest
@Import(PostgresTestConfiguration.class)
@DisplayName("OrderRepository on Postgres")
class OrderRepositoryIntegrationTest {

    @Autowired
    private OrderRepository repository;

    @Autowired
    private OrderItemRepository itemRepository;

    @Autowired
    private TestEntityManager entityManager;

    @Test
    void savesTheItemsWithTheOrder() {
        Order order = savedOrder(UUID.randomUUID(), 2);

        assertThat(itemRepository.findByOrderId(order.getId())).hasSize(2);
        assertThat(order.getCreatedAt()).isNotNull();
        assertThat(order.getUpdatedAt()).isNotNull();
    }

    @Test
    void loadsTheOrderAndItsItemsInOneQuery() {
        UUID id = savedOrder(UUID.randomUUID(), 2).getId();

        Order found = repository.findWithItemsById(id).orElseThrow();

        assertThat(Hibernate.isInitialized(found.getItems())).isTrue();
        assertThat(found.getItems()).hasSize(2);
    }

    @Test
    void deletesItemsRemovedFromTheOrder() {
        Order order = repository
                .findWithItemsById(savedOrder(UUID.randomUUID(), 2).getId())
                .orElseThrow();

        order.getItems().removeFirst();
        entityManager.flush();

        assertThat(itemRepository.findByOrderId(order.getId())).hasSize(1);
    }

    @Test
    void pagesTheOrdersOfOneCustomer() {
        UUID customer = UUID.randomUUID();
        savedOrder(customer, 1);
        savedOrder(customer, 1);
        savedOrder(customer, 1);
        savedOrder(UUID.randomUUID(), 1);

        Page<Order> page = repository.findByCustomerId(customer, PageRequest.of(0, 2));

        assertThat(page.getContent())
                .hasSize(2)
                .extracting(Order::getCustomerId)
                .containsOnly(customer);
        assertThat(page.getTotalElements()).isEqualTo(3);
    }

    @Test
    void rejectsAnUpdateBasedOnAnOldVersion() {
        Order stale = savedOrder(UUID.randomUUID(), 0);
        Order current = repository.findById(stale.getId()).orElseThrow();
        current.setStatus(OrderStatus.CONFIRMED);
        entityManager.flush();
        entityManager.clear();

        stale.setStatus(OrderStatus.CANCELLED);

        assertThatThrownBy(() -> repository.saveAndFlush(stale))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }

    /** Saved and detached, so the tests read what is really in the database. */
    private Order savedOrder(UUID customerId, int items) {
        Order order = new Order();
        order.setCustomerId(customerId);
        for (int i = 0; i < items; i++) {
            OrderItem item = new OrderItem();
            item.setProductId(UUID.randomUUID());
            item.setQuantity(1);
            item.setUnitPrice(BigDecimal.TEN);
            order.addItem(item);
        }
        Order saved = repository.saveAndFlush(order);
        entityManager.clear();
        return saved;
    }
}
