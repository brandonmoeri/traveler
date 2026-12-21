package com.traveler.mes.auth;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param maxFailures failed sign-ins in a row that lock a username
 * @param lockout     how long the lock lasts; an admin password reset ends it early
 */
@ConfigurationProperties("traveler.auth")
public record AuthProperties(@DefaultValue("5") int maxFailures, @DefaultValue("15m") Duration lockout) {}
