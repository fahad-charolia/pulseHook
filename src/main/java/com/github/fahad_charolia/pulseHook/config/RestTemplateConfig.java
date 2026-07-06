package com.github.fahad_charolia.pulseHook.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.web.client.RestTemplate;

@Configuration
public class RestTemplateConfig {

    @Bean
    public RestTemplate restTemplate() {
        HttpComponentsClientHttpRequestFactory requestFactory = new HttpComponentsClientHttpRequestFactory();
        requestFactory.setConnectionRequestTimeout(5_000); // 5 seconds to establish a connection
        requestFactory.setReadTimeout(10_000); // 10 seconds to read a response
        return new RestTemplate(requestFactory);
    }

}
