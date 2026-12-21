package com.traveler.mes.testing;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param autoRetests automatic retests after a FAIL before a defect opens (per station visit); a station's
 *                    own {@code auto_retests} overrides it
 * @param transport   {@code kafka}: ingest publishes to Kafka, a listener processes. {@code direct}: processed
 *                    in-process (no broker; local demo only)
 * @param topic       Kafka topic for accepted results
 */
@ConfigurationProperties("traveler.testing")
public record TestingProperties(@DefaultValue("1") int autoRetests,
                                @DefaultValue("kafka") String transport,
                                @DefaultValue("test-results") String topic) {}
