package com.n33miaz.stats.style;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;
import org.springframework.web.util.WebUtils;

/**
 * Applies {@link CardStyle} to every SVG answer under {@code /api}. Query parameters {@code style}
 * (classic, soft, glass, crisp) and {@code badge_font} (sans, rounded, mono) override
 * {@code stats.style.default} and {@code stats.style.badge-font}. Runs inside the ETag filter so
 * the ETag covers the styled body.
 */
@Component
public class CardStyleFilter extends OncePerRequestFilter implements Ordered {

    /** Just inside the ETag filter. */
    public static final int ORDER = Ordered.LOWEST_PRECEDENCE;

    private final CardStyle.Variant defaultVariant;
    private final CardStyle.BadgeFont defaultFont;

    public CardStyleFilter(@Value("${stats.style.default:soft}") String defaultVariant,
            @Value("${stats.style.badge-font:}") String defaultFont) {
        this.defaultVariant = CardStyle.Variant.parse(defaultVariant, CardStyle.Variant.SOFT);
        this.defaultFont = CardStyle.BadgeFont.parse(defaultFont, null);
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().substring(request.getContextPath().length()).startsWith("/api/");
    }

    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        HttpServletResponse target = response;
        if (!isAsyncDispatch(request) && WebUtils.getNativeResponse(response, StyledResponse.class) == null) {
            target = new StyledResponse(response);
        }
        chain.doFilter(request, target);
        if (!isAsyncStarted(request)) {
            finish(request, target);
        }
    }

    private void finish(HttpServletRequest request, HttpServletResponse response) throws IOException {
        StyledResponse wrapper = WebUtils.getNativeResponse(response, StyledResponse.class);
        if (wrapper == null) return;
        String type = wrapper.getContentType();
        if (type != null && type.startsWith("image/svg+xml") && wrapper.getContentSize() > 0) {
            CardStyle.Variant variant = CardStyle.Variant.parse(request.getParameter("style"), defaultVariant);
            CardStyle.BadgeFont font = CardStyle.BadgeFont.parse(request.getParameter("badge_font"), defaultFont);
            Charset charset = charsetOf(wrapper);
            String svg = new String(wrapper.getContentAsByteArray(), charset);
            byte[] styled = CardStyle.apply(svg, variant, font).getBytes(charset);
            wrapper.resetBuffer();
            wrapper.getOutputStream().write(styled);
        }
        wrapper.copyBodyToResponse();
    }

    private static Charset charsetOf(HttpServletResponse response) {
        try {
            String name = response.getCharacterEncoding();
            return name == null ? StandardCharsets.ISO_8859_1 : Charset.forName(name);
        } catch (RuntimeException e) {
            return StandardCharsets.ISO_8859_1;
        }
    }

    private static final class StyledResponse extends ContentCachingResponseWrapper {
        StyledResponse(HttpServletResponse response) {
            super(response);
        }
    }
}
