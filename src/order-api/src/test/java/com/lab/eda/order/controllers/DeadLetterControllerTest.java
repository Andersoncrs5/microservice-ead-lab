package com.lab.eda.order.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.lab.eda.order.dto.response.DeadLetterResponse;
import com.lab.eda.order.entities.enums.DeadLetterStatus;
import com.lab.eda.order.services.DeadLetterService;
import com.lab.eda.order.shared.exceptions.DeadLetterNotFoundException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

@WebMvcTest(DeadLetterController.class)
@DisplayName("/dead-letters")
class DeadLetterControllerTest {

    private final UUID id = UUID.randomUUID();

    @Autowired
    private MockMvcTester mvc;

    @MockitoBean
    private DeadLetterService deadLetterService;

    @Test
    void listsWithFiltersAndPaging() {
        when(deadLetterService.list(eq("payment-events"), eq(DeadLetterStatus.PENDING), any()))
                .thenReturn(new PageImpl<>(List.of(response(DeadLetterStatus.PENDING)), PageRequest.of(1, 5), 6));

        MvcTestResult result = mvc.get()
                .uri("/dead-letters?topic=payment-events&status=PENDING&page=1&size=5")
                .exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.content[0].id").isEqualTo(id.toString());
        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.captor();
        verify(deadLetterService).list(any(), any(), pageable.capture());
        assertThat(pageable.getValue())
                .extracting(Pageable::getPageNumber, Pageable::getPageSize)
                .containsExactly(1, 5);
    }

    @Test
    void filtersAreOptional() {
        when(deadLetterService.list(isNull(), isNull(), any())).thenReturn(new PageImpl<>(List.of()));

        assertThat(mvc.get().uri("/dead-letters"))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.content")
                .asArray()
                .isEmpty();
    }

    @Test
    void rejectsAnUnknownStatus() {
        assertThat(mvc.get().uri("/dead-letters?status=LOST")).hasStatus(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(deadLetterService);
    }

    @Test
    void returnsOneDeadLetter() {
        when(deadLetterService.getById(id)).thenReturn(response(DeadLetterStatus.PENDING));

        MvcTestResult result = mvc.get().uri("/dead-letters/{id}", id).exchange();

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.topic").isEqualTo("payment-events");
        assertThat(result).bodyJson().extractingPath("$.headers.eventType").isEqualTo("PaymentRefused");
    }

    @Test
    void reprocesses() {
        when(deadLetterService.reprocess(id)).thenReturn(response(DeadLetterStatus.REPROCESSED));

        assertThat(mvc.post().uri("/dead-letters/{id}/reprocess", id))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.status")
                .isEqualTo("REPROCESSED");
    }

    @Test
    void discards() {
        when(deadLetterService.discard(id)).thenReturn(response(DeadLetterStatus.DISCARDED));

        assertThat(mvc.post().uri("/dead-letters/{id}/discard", id))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.status")
                .isEqualTo("DISCARDED");
    }

    @Test
    void answers404WhenTheDeadLetterDoesNotExist() {
        when(deadLetterService.getById(id)).thenThrow(new DeadLetterNotFoundException(id));

        MvcTestResult result = mvc.get().uri("/dead-letters/{id}", id).exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND).hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Dead Letter Not Found");
    }

    private DeadLetterResponse response(DeadLetterStatus status) {
        return new DeadLetterResponse(
                id,
                "payment-events",
                0,
                7L,
                "key",
                "{}",
                Map.of("eventType", "PaymentRefused"),
                "payment-ms-group",
                "boom",
                1,
                status,
                Instant.now(),
                Instant.now());
    }
}
