package com.lab.eda.payment.entities;

import static org.assertj.core.api.Assertions.assertThat;

import com.lab.eda.payment.entities.enums.PaymentStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("Payment status")
class PaymentTest {

    private final Payment payment = new Payment();

    @Test
    void canBeApproved() {
        payment.approve();

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.APPROVED);
    }

    @Test
    void canBeRefused() {
        payment.refuse();

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.REFUSED);
    }

    @Test
    void anApprovedPaymentCanBeRefunded() {
        payment.approve();

        payment.refund();

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.REFUNDED);
    }

    @Test
    void aRefusedPaymentIsNotRefunded() {
        payment.refuse();

        payment.refund();

        assertThat(payment.getStatus()).isEqualTo(PaymentStatus.REFUSED);
    }
}
