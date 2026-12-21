package com.traveler.mes.testing;

/** Hands an accepted, validated result to processing. */
public interface TestResultPublisher {
    void publish(TestResultEvent event, String payload);
}
