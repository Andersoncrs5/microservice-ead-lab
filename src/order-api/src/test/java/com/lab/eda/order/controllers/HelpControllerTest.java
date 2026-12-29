package com.lab.eda.order.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

@WebMvcTest(HelpController.class)
@DisplayName("/help")
class HelpControllerTest {

    @Autowired
    private MockMvcTester mvc;

    @Test
    void returnsANewRandomUuidEachTime() {
        assertThat(mvc.get().uri("/help/uuid"))
                .hasStatusOk()
                .bodyText()
                .satisfies(body -> assertThatCode(() -> UUID.fromString(body)).doesNotThrowAnyException())
                .isNotEqualTo(new HelpController().generateUUID());
    }
}
