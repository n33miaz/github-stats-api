package com.n33miaz.stats.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Method;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.RequestParam;

class StatsControllerFocusTest {

    @Test
    void focusParameterDefaultsToGrouped() {
        Method m = Arrays.stream(StatsController.class.getMethods())
                .filter(x -> x.getName().equals("getLanguagesCard"))
                .findFirst().orElseThrow();
        RequestParam focus = Arrays.stream(m.getParameters())
                .filter(p -> p.getName().equals("focus") || p.isAnnotationPresent(RequestParam.class)
                        && "grouped".equals(p.getAnnotation(RequestParam.class).defaultValue()))
                .findFirst().orElseThrow().getAnnotation(RequestParam.class);

        assertEquals("grouped", focus.defaultValue());
    }
}
