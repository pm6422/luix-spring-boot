package com.luixtech.boot.dev;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class LuixDevViteAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(LuixDevViteAutoConfiguration.class));

    @Test
    void doesNotActivateOutsideDevProfileEvenWhenEnabled() {
        runner.withPropertyValues("luix.dev.vite.enabled=true")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(DevViteServerLauncher.class));
    }

    @Test
    void doesNotActivateInDevProfileWhenNotExplicitlyEnabled() {
        runner.withPropertyValues("spring.profiles.active=dev")
                .run(ctx -> assertThat(ctx).doesNotHaveBean(DevViteServerLauncher.class));
    }

    @Test
    void activatesInDevProfileWhenEnabledAndBindsProperties() {
        runner.withPropertyValues(
                        "spring.profiles.active=dev",
                        "luix.dev.vite.enabled=true",
                        "luix.dev.vite.dir=luix-scheduler-ui",
                        "luix.dev.vite.port=3006"
                )
                .run(ctx -> {
                    assertThat(ctx).hasSingleBean(DevViteServerLauncher.class);
                    DevViteServerLauncher launcher = ctx.getBean(DevViteServerLauncher.class);
                    assertThat(launcher.getPort()).isEqualTo(3006);
                    assertThat(launcher.getUiDir().getFileName().toString()).isEqualTo("luix-scheduler-ui");
                    assertThat(launcher.getCommand()).containsExactly("npm", "run", "dev");
                });
    }
}
