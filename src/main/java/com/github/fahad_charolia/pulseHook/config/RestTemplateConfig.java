package com.github.fahad_charolia.pulseHook.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

@Configuration
public class RestTemplateConfig {

    @Value("${pulseHook.delivery.connect-timeout:5_000}")
    private int deliveryConnectTimeout;

    @Value("${pulseHook.delivery.read-timeout:10_000}")
    private int deliveryReadTimeout;

    @Bean
    public RestTemplate restTemplate() {
        HttpComponentsClientHttpRequestFactory requestFactory = new HttpComponentsClientHttpRequestFactory();
        requestFactory.setConnectionRequestTimeout(deliveryConnectTimeout); // 5 seconds to establish a connection
        requestFactory.setReadTimeout(deliveryReadTimeout); // 10 seconds to read a response
        return new RestTemplate(requestFactory);
    }

}
