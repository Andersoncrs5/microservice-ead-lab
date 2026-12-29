package com.lab.eda.order.controllers;

import com.lab.eda.order.dto.response.DeadLetterResponse;
import com.lab.eda.order.entities.enums.DeadLetterStatus;
import com.lab.eda.order.services.DeadLetterService;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/dead-letters")
public class DeadLetterController {

    private final DeadLetterService deadLetterService;

    public DeadLetterController(DeadLetterService deadLetterService) {
        this.deadLetterService = deadLetterService;
    }

    @GetMapping
    public ResponseEntity<Page<DeadLetterResponse>> list(
            @RequestParam(required = false) String topic,
            @RequestParam(required = false) DeadLetterStatus status,
            Pageable pageable) {
        return ResponseEntity.ok(deadLetterService.list(topic, status, pageable));
    }

    @GetMapping("/{id}")
    public ResponseEntity<DeadLetterResponse> getById(@PathVariable UUID id) {
        return ResponseEntity.ok(deadLetterService.getById(id));
    }

    @PostMapping("/{id}/reprocess")
    public ResponseEntity<DeadLetterResponse> reprocess(@PathVariable UUID id) {
        return ResponseEntity.ok(deadLetterService.reprocess(id));
    }

    @PostMapping("/{id}/discard")
    public ResponseEntity<DeadLetterResponse> discard(@PathVariable UUID id) {
        return ResponseEntity.ok(deadLetterService.discard(id));
    }
}
