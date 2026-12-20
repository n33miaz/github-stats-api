package com.n33miaz.stats.style;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class CardStyleFilterTest {

    private final CardStyleFilter filter = new CardStyleFilter("soft", "");

    private static MockHttpServletRequest request(String contextPath, String servletPath) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", contextPath + servletPath);
        request.setContextPath(contextPath);
        request.setServletPath(servletPath);
        return request;
    }

    @Test
    void apiPathsAreStyledWithoutAContextPath() {
        assertFalse(filter.shouldNotFilter(request("", "/api/banner")));
    }

    @Test
    void apiPathsAreStyledBehindAContextPath() {
        assertFalse(filter.shouldNotFilter(request("/stats", "/api/banner")));
    }

    @Test
    void otherPathsAreLeftAlone() {
        assertTrue(filter.shouldNotFilter(request("/stats", "/actuator/health")));
    }
}
