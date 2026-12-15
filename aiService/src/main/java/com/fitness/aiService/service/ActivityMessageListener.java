package com.fitness.aiService.service;

import com.fitness.aiService.repository.RecommendationRepository;
import com.fitness.aiService.schema.Activity;
import com.fitness.aiService.schema.Recommendation;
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
    private final RecommendationRepository recommendationRepository;

    @KafkaListener(topics = "${kafka.topic.name}", groupId = "activity-processor-group")
    public void processActivity(Activity activity){
        log.info("Received Activity for Processing: {}", activity.getUserId());
        try {
             Recommendation recommendation = activityAiService.generateRecommendations(activity);
             recommendationRepository.save(recommendation);

        } catch (RestClientException ex) {
            // Not rethrown: Kafka redelivery would repeat the Gemini call and use up the API quota
            log.error("Gemini call failed for user {}: {}", activity.getUserId(), ex.getMessage());
        }
    }
}
