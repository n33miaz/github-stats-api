package com.n33miaz.stats.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Decides whether a card draws its border. Order: the {@code border} parameter, then the older
 * {@code hide_border}, then a given {@code border_color} (asking for a colour means wanting the
 * border), then {@code stats.border.default}.
 */
@Component
public class BorderPolicy {

    private final boolean shownByDefault;

    public BorderPolicy(@Value("${stats.border.default:false}") boolean shownByDefault) {
        this.shownByDefault = shownByDefault;
    }

    /** True when the border must be hidden. */
    public boolean hide(Boolean border, Boolean hideBorder, String borderColor) {
        if (border != null) return !border;
        if (hideBorder != null) return hideBorder;
        if (borderColor != null && !borderColor.isBlank()) return false;
        return !shownByDefault;
    }
}
