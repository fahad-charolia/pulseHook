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

    @Bean
    public FilterRegistrationBean<TenantAuthFilter> authFilterRegistration() {
        FilterRegistrationBean<TenantAuthFilter> reg = new FilterRegistrationBean<>(tenantAuthFilter);
        reg.addUrlPatterns("/api/*");
        reg.setOrder(1); // run first
        return reg;
    }

    @Bean
    public FilterRegistrationBean<AdminAuthFilter> adminAuthFilterRegistration(AdminAuthFilter filter) {
        FilterRegistrationBean<AdminAuthFilter> reg = new FilterRegistrationBean<>(filter);
        reg.addUrlPatterns("/api/internal/admin/*");
        reg.setOrder(2);
        return reg;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(10); // cost factor 10
    }
}
