package com.fitness.aiService.config;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class GeminiConfig {

    private static final String API_KEY_HEADER = "x-goog-api-key";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    // LLM completions routinely take far longer than internal service calls.
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(120);

    // Built from a fresh RestClient.builder() rather than the @LoadBalanced one:
    // Gemini is an external host, not a Eureka-registered service.
    @Bean
    public RestClient geminiRestClient(
            @Value("${gemini.api.url}") String baseUrl,
            @Value("${gemini.api.key}") String apiKey) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(CONNECT_TIMEOUT);
        requestFactory.setReadTimeout(READ_TIMEOUT);
        return RestClient.builder()
                .requestFactory(requestFactory)
                .baseUrl(baseUrl)
                .defaultHeader(API_KEY_HEADER, apiKey)
                .build();
    }
}
