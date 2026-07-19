package com.github.fahad_charolia.pulseHook.config;

import com.github.fahad_charolia.pulseHook.security.filter.AdminAuthFilter;
import com.github.fahad_charolia.pulseHook.security.filter.TenantAuthFilter;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@RequiredArgsConstructor
public class WebConfig implements WebMvcConfigurer {

    private final TenantAuthFilter tenantAuthFilter;
    private final AdminAuthFilter adminAuthFilter;

    @Bean
    public FilterRegistrationBean<TenantAuthFilter> authFilterRegistration() {
        FilterRegistrationBean<TenantAuthFilter> reg = new FilterRegistrationBean<>(tenantAuthFilter);
        reg.addUrlPatterns("/api/v1/*");
        reg.setOrder(1); // run first
        return reg;
    }

    @Bean
    public FilterRegistrationBean<AdminAuthFilter> adminAuthFilterRegistration() {
        FilterRegistrationBean<AdminAuthFilter> reg = new FilterRegistrationBean<>(adminAuthFilter);
        reg.addUrlPatterns("/api/v1/internal/admin/*");
        reg.setOrder(2);
        return reg;
    }

}
