package com.fitness.aiService.service;

import com.fitness.aiService.schema.Activity;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;

@Service
@Slf4j
@RequiredArgsConstructor
public class ActivityMessageListener {

    private final ActivityAiService activityAiService;

    @KafkaListener(topics = "${kafka.topic.name}", groupId = "activity-processor-group")
    public void processActivity(Activity activity){
        log.info("Received Activity for Processing: {}", activity.getUserId());
        try {
            String response = activityAiService.generateRecommendations(activity);
            log.info("response from google gemini{}", response);
        } catch (RestClientException ex) {
            // Not rethrown: Kafka redelivery would repeat the Gemini call and use up the API quota
            log.error("Gemini call failed for user {}: {}", activity.getUserId(), ex.getMessage());
        }
    }
}
