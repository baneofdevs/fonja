package com.fonja.common.config;

import com.fonja.admin.service.AdminService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(AdminBootstrapConfig.Properties.class)
public class AdminBootstrapConfig {

    @Bean
    ApplicationRunner adminBootstrapRunner(Properties properties, AdminService adminService) {
        return new ApplicationRunner() {
            @Override
            public void run(ApplicationArguments args) {
                if (!properties.enabled()) {
                    return;
                }
                if (properties.email() == null || properties.email().isBlank()) {
                    throw new IllegalStateException(
                            "FONJA_ADMIN_BOOTSTRAP_EMAIL must be set when admin bootstrap is enabled");
                }
                adminService.grantAdminByEmail(properties.email());
            }
        };
    }

    @ConfigurationProperties("fonja.admin.bootstrap")
    public record Properties(boolean enabled, String email) {}
}
