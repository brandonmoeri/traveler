package com.traveler.mes.testing;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** No broker: processes in the request thread. For the local demo profile only. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "traveler.testing.transport", havingValue = "direct")
public class DirectTestResultPublisher implements TestResultPublisher {
    private final TestResultProcessor processor;

    @Override
    public void publish(TestResultEvent event, String payload) {
        processor.process(payload);
    }
}
