package com.traveler.mes.testing;

import org.springframework.lang.NonNull;
import com.traveler.mes.common.Nulls;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.stereotype.Component;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
@ConditionalOnProperty(name = "traveler.testing.transport", havingValue = "kafka", matchIfMissing = true)
public class KafkaConfig {

    @Bean
    NewTopic testResultsTopic(TestingProperties props) {
        return TopicBuilder.name(Nulls.require(props.topic(), "traveler.testing.topic")).partitions(3).replicas(1).build();
    }

    @Bean
    NewTopic testResultsDeadLetterTopic(TestingProperties props) {
        return TopicBuilder.name(props.topic() + ".DLT").partitions(3).replicas(1).build();
    }

    /** Transient failures (e.g. a concurrent update of the same unit) retry; poison messages go to the DLT. */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(@NonNull KafkaTemplate<String, String> template) {
        DefaultErrorHandler handler = new DefaultErrorHandler(new DeadLetterPublishingRecoverer(template),
                new FixedBackOff(500L, 3));
        handler.addNotRetryableExceptions(IllegalArgumentException.class);
        return handler;
    }

    @Slf4j
    @Component
    @ConditionalOnProperty(name = "traveler.testing.transport", havingValue = "kafka", matchIfMissing = true)
    static class TestResultListener {
        private final TestResultProcessor processor;

        TestResultListener(TestResultProcessor processor) {
            this.processor = processor;
        }

        @KafkaListener(topics = "${traveler.testing.topic:test-results}", groupId = "traveler-mes")
        void onResult(String payload) {
            processor.process(payload);
        }
    }
}
