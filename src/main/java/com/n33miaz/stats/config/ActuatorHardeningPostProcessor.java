package com.n33miaz.stats.config;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.Map;

/**
 * Forces the actuator exposure settings so that only the health endpoint is
 * reachable over HTTP, without components or details, regardless of what the
 * application configuration files or environment variables say.
 */
public class ActuatorHardeningPostProcessor implements EnvironmentPostProcessor, Ordered {

    static final String SOURCE_NAME = "actuatorHardening";

    private static final Map<String, Object> SETTINGS = Map.of(
            "management.endpoints.web.exposure.include", "health",
            "management.endpoints.web.exposure.exclude", "",
            "management.endpoint.health.show-details", "never",
            "management.endpoint.health.show-components", "never");

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        environment.getPropertySources().addFirst(new MapPropertySource(SOURCE_NAME, SETTINGS));
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
