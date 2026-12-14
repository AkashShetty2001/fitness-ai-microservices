package com.fitness.aiService.service;

import com.fitness.aiService.client.GeminiClient;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class GeminiService {

    private final GeminiClient geminiClient;

    public String getRecommendations(String details){
        return geminiClient.generateRecommendation(details);
    }
}
