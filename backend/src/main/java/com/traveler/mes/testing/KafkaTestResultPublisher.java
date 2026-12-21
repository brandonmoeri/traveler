package com.traveler.mes.testing;

import com.traveler.mes.common.Nulls;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/** Keyed by unit serial, so results for one unit are processed in order. Waits for the broker's ack. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "traveler.testing.transport", havingValue = "kafka", matchIfMissing = true)
public class KafkaTestResultPublisher implements TestResultPublisher {
    private final KafkaTemplate<String, String> kafka;
    private final TestingProperties props;

    @Override
    public void publish(TestResultEvent event, String payload) {
        try {
            kafka.send(Nulls.require(props.topic(), "traveler.testing.topic"),
                    Nulls.require(event.unitSerial(), "unitSerial"), payload).get(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted publishing test result", e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("Could not publish test result " + event.eventId(), e);
        }
    }
}
