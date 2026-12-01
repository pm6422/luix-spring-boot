package com.luixtech.boot.dev;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;

/**
 * Auto-configuration that registers {@link DevViteServerLauncher} when running under the {@code dev} profile
 * with {@code luix.dev.vite.enabled=true}.
 */
@AutoConfiguration
@Profile("dev")
@EnableConfigurationProperties(LuixDevViteProperties.class)
@ConditionalOnProperty(prefix = "luix.dev.vite", name = "enabled", havingValue = "true")
public class LuixDevViteAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public DevViteServerLauncher devViteServerLauncher(LuixDevViteProperties properties) {
        return new DevViteServerLauncher(properties);
    }
}
