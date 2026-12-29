package com.lab.eda.notification.support;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.stream.StreamSupport;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** Reads the emails that reached Mailpit through its HTTP API. */
public final class Mailbox {

    private final HttpClient http = HttpClient.newHttpClient();
    private final ObjectMapper objectMapper = JsonMapper.builder().build();
    private final String baseUrl;

    Mailbox(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public List<Email> emailsAbout(UUID orderId) {
        String query = URLEncoder.encode("subject:\"" + orderId + "\"", StandardCharsets.UTF_8);
        JsonNode messages = get("/api/v1/search?query=" + query).path("messages");
        return StreamSupport.stream(messages.spliterator(), false)
                .map(message -> get("/api/v1/message/" + message.path("ID").asString()))
                .map(message -> new Email(
                        message.path("From").path("Address").asString(),
                        message.path("To").path(0).path("Address").asString(),
                        message.path("Subject").asString(),
                        message.path("Text").asString().strip()))
                .toList();
    }

    private JsonNode get(String path) {
        try {
            HttpRequest request =
                    HttpRequest.newBuilder(URI.create(baseUrl + path)).build();
            return objectMapper.readTree(
                    http.send(request, HttpResponse.BodyHandlers.ofString()).body());
        } catch (IOException ex) {
            throw new IllegalStateException("Could not read from Mailpit", ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while reading from Mailpit", ex);
        }
    }

    public record Email(String from, String to, String subject, String text) {}
}
