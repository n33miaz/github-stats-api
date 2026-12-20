package com.n33miaz.stats.controller;

import com.n33miaz.stats.service.CacheMaintenanceService;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.core.env.Environment;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.net.URI;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// A different config name keeps the application's own property files out of these tests.
@WebMvcTest(controllers = MaintenanceController.class, properties = "spring.config.name=admin-test")
@org.springframework.context.annotation.Import(com.n33miaz.stats.limit.AllowedUsers.class)
class MaintenanceControllerTest {

    private static final String HEADER = "X-Admin-Secret";
    private static final String REFRESH = "/api/admin/refresh";
    private static final String SECRET = "test-only-secret";

    @MockitoBean
    private CacheMaintenanceService mockedService;

    // Fields are declared per nested class so that each one is injected from its own context.
    abstract static class Fixture {

        @Autowired
        MockMvc mockMvc;

        @Autowired
        CacheMaintenanceService maintenanceService;

        @Autowired
        Environment environment;

        // The startup listener also calls the mock, so only the admin-triggered refresh is checked.
        void assertNoRefresh() {
            verify(maintenanceService, after(200).never()).scheduledRefresh();
        }
    }

    @Nested
    class WithoutSecretProperty extends Fixture {

        @Test
        void answersNotFoundWhenSecretIsMissing() throws Exception {
            assertFalse(environment.containsProperty("admin.secret"));

            mockMvc.perform(post(REFRESH).header(HEADER, "admin123").param("secret", "admin123"))
                    .andExpect(status().isNotFound());
            mockMvc.perform(post(REFRESH)).andExpect(status().isNotFound());

            assertNoRefresh();
        }
    }

    @Nested
    @TestPropertySource(properties = "admin.secret=")
    class WithEmptySecret extends Fixture {

        @Test
        void answersNotFoundWhenSecretIsEmpty() throws Exception {
            assertEquals("", environment.getProperty("admin.secret"));

            mockMvc.perform(post(REFRESH)).andExpect(status().isNotFound());
            mockMvc.perform(post(REFRESH).header(HEADER, "").param("secret", ""))
                    .andExpect(status().isNotFound());
            mockMvc.perform(get(REFRESH)).andExpect(status().isNotFound());

            assertNoRefresh();
        }
    }

    @Nested
    @TestPropertySource(properties = "admin.secret=admin123")
    class WithFormerDefaultSecret extends Fixture {

        @Test
        void answersNotFoundForFormerDefault() throws Exception {
            assertEquals("admin123", environment.getProperty("admin.secret"));

            mockMvc.perform(post(REFRESH).header(HEADER, "admin123").param("secret", "admin123"))
                    .andExpect(status().isNotFound());

            assertNoRefresh();
        }
    }

    @Nested
    @TestPropertySource(properties = "admin.secret=" + SECRET)
    class WithConfiguredSecret extends Fixture {

        @Test
        void rejectsMissingHeader() throws Exception {
            mockMvc.perform(post(REFRESH)).andExpect(status().isUnauthorized());

            assertNoRefresh();
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "wrong", "test-only-secre", "test-only-secret-x", "TEST-ONLY-SECRET"})
        void rejectsWrongHeader(String value) throws Exception {
            mockMvc.perform(post(REFRESH).header(HEADER, value)).andExpect(status().isUnauthorized());

            assertNoRefresh();
        }

        @Test
        void rejectsSecretInQueryParameter() throws Exception {
            mockMvc.perform(post(REFRESH).param("secret", SECRET)).andExpect(status().isUnauthorized());

            assertNoRefresh();
        }

        @ParameterizedTest
        @ValueSource(strings = {"/api/%61dmin/refresh", "/api/admin;a=b/refresh", "//api//admin/refresh"})
        void guardsAlternativeSpellingsOfThePath(String path) throws Exception {
            mockMvc.perform(post(URI.create("http://localhost" + path))).andExpect(status().isUnauthorized());

            assertNoRefresh();
        }

        @Test
        void startsRefreshWithCorrectHeader() throws Exception {
            mockMvc.perform(post(REFRESH).header(HEADER, SECRET)).andExpect(status().isOk());

            verify(maintenanceService, timeout(2000)).scheduledRefresh();
        }
    }
}
