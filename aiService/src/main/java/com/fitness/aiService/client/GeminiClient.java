package com.fitness.aiService.client;

import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.fitness.aiService.schema.Activity;

import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class GeminiClient {

    private final RestClient geminiRestClient;

    @Value("${gemini.api.model}")
    private String model;

    public String generateRecommendation(String details) {
        Map<String, Object> requestBody = Map.of(
                "model", model,
                "input", details);

        String response =  geminiRestClient.post()
                .uri("/interactions")
                .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .body(requestBody)
                .retrieve()
                .body(String.class);
        return response;
    }


}
