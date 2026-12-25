package com.n33miaz.stats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.bind.annotation.RequestParam;

import com.n33miaz.stats.service.SvgService;

class StatsControllerBannerTest {

    private SvgService svgService;
    private StatsController controller;

    @BeforeEach
    void setUp() {
        svgService = mock(SvgService.class);
        when(svgService.generateProjectBanner(anyString(), anyString(), anyString(), any(), anyString(), anyString()))
                .thenReturn("<svg/>");
        controller = new StatsController();
        ReflectionTestUtils.setField(controller, "svgService", svgService);
    }

    @Test
    void declaredDefaultsAreTheGenericConstants() throws Exception {
        Method m = StatsController.class.getMethod("getProjectBanner",
                String.class, String.class, String.class, String.class, String.class, String.class, String.class,
                Boolean.class, String.class, String.class, java.util.Map.class);
        Parameter[] p = m.getParameters();
        assertEquals(StatsController.DEFAULT_BANNER_TITLE, p[0].getAnnotation(RequestParam.class).defaultValue());
        assertEquals(StatsController.DEFAULT_BANNER_SUBTITLE, p[1].getAnnotation(RequestParam.class).defaultValue());
        assertEquals(StatsController.DEFAULT_BANNER_TAG, p[2].getAnnotation(RequestParam.class).defaultValue());
    }

    @Test
    void passesExplicitParametersThrough() {
        ResponseEntity<String> r = controller.getProjectBanner("T", "S", "G", null, null, null, null, null, null, null, java.util.Map.of()).block();

        assertEquals(200, r.getStatusCode().value());
        verify(svgService).generateProjectBanner(eq("T"), eq("S"), eq("G"), any(), anyString(), eq("monogram"));
    }
}
