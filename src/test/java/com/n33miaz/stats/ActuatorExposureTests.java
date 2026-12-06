package com.n33miaz.stats;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.n33miaz.stats.service.CacheMaintenanceService;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.config.name=integration-test")
class ActuatorExposureTests {

    @MockitoBean
    private CacheMaintenanceService cacheMaintenanceService;

    @Autowired
    private TestRestTemplate rest;

    @Test
    void healthIsUpWithoutComponentsOrDetails() {
        ResponseEntity<String> response = rest.getForEntity("/actuator/health", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("\"status\"");
        assertThat(response.getBody()).doesNotContain("components").doesNotContain("details");
    }

    @Test
    void otherEndpointsAreNotExposed() {
        for (String endpoint : new String[] { "logfile", "env", "beans", "metrics", "info", "caches" }) {
            ResponseEntity<String> response = rest.getForEntity("/actuator/" + endpoint, String.class);
            assertThat(response.getStatusCode())
                    .as("/actuator/%s", endpoint)
                    .isEqualTo(HttpStatus.NOT_FOUND);
        }
    }
}

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.config.name=integration-test",
        "management.endpoints.web.exposure.include=*",
        "management.endpoint.health.show-details=always",
        "management.endpoint.health.show-components=always"
})
class ActuatorExposureOverrideTests {

    @MockitoBean
    private CacheMaintenanceService cacheMaintenanceService;

    @Autowired
    private TestRestTemplate rest;

    @Test
    void hardenedSettingsWinOverConfiguredValues() {
        ResponseEntity<String> health = rest.getForEntity("/actuator/health", String.class);
        assertThat(health.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(health.getBody()).doesNotContain("components").doesNotContain("details");

        assertThat(rest.getForEntity("/actuator/env", String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(rest.getForEntity("/actuator/logfile", String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }
}
