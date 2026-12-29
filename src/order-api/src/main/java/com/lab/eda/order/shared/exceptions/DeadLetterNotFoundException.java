package com.lab.eda.order.shared.exceptions;

import java.util.UUID;

public class DeadLetterNotFoundException extends RuntimeException {

    public DeadLetterNotFoundException(UUID id) {
        super("Dead letter not found: " + id);
    }
}
