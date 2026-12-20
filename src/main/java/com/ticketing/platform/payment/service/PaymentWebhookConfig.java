package com.ticketing.platform.payment.service;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(PaymentWebhookProperties.class)
public class PaymentWebhookConfig {
}