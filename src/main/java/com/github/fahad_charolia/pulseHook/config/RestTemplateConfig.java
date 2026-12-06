package com.github.fahad_charolia.pulseHook.config;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.http.client.HttpRedirects;
import org.springframework.boot.restclient.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestTemplate;

@Configuration
@RequiredArgsConstructor
public class RestTemplateConfig {

    private final PulseHookProperties properties;

    @Bean
    public RestTemplate restTemplate(RestTemplateBuilder builder) {
        PulseHookProperties.Delivery delivery = properties.getDelivery();
        // Never follow redirects: a customer URL could 302 to an internal address and bypass the SSRF check.
        return builder
                .redirects(HttpRedirects.DONT_FOLLOW)
                .connectTimeout(delivery.getConnectTimeout())
                .readTimeout(delivery.getReadTimeout())
                .build();
    }

}
