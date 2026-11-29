package com.ticketing.platform.booking.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "booking.holds.sweeper-enabled", havingValue = "true", matchIfMissing = true)
public class HoldSchedulingConfig {}
