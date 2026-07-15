package com.github.fahad_charolia.pulseHook.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;

@Configuration
public class RestTemplateConfig {

    @Value("${pulseHook.delivery.connect-timeout:5_000}")
    private long deliveryConnectTimeout;

    @Value("${pulseHook.delivery.read-timeout:10_000}")
    private long deliveryReadTimeout;

    @Bean
    public RestTemplate restTemplate(RestTemplateBuilder builder) {
        return builder
                .connectTimeout(Duration.ofSeconds(deliveryConnectTimeout))
                .readTimeout(Duration.ofSeconds(deliveryReadTimeout))
                .build();
    }

}
