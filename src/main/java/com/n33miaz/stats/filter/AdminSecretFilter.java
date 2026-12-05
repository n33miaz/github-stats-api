package com.n33miaz.stats.filter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Guards every route under {@code /api/admin}. It runs before request mapping, so that
 * a disabled admin area looks the same as a missing one for any method or sub-path.
 */
@Component
public class AdminSecretFilter extends OncePerRequestFilter {

    public static final String SECRET_HEADER = "X-Admin-Secret";

    private static final String ADMIN_PATH = "/api/admin";

    // Publicly known former fallback value; never accepted as a configured secret.
    private static final String REJECTED_SECRET = "admin123";

    private final byte[] adminSecret;

    public AdminSecretFilter(@Value("${admin.secret:}") String adminSecret) {
        boolean usable = !adminSecret.isBlank() && !REJECTED_SECRET.equals(adminSecret);
        this.adminSecret = usable ? adminSecret.getBytes(StandardCharsets.UTF_8) : null;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // Decoded, without matrix parameters or duplicate slashes, as request mapping sees it.
        String path = UrlPathHelper.defaultInstance.getPathWithinApplication(request);
        return !path.equals(ADMIN_PATH) && !path.startsWith(ADMIN_PATH + "/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {

        if (adminSecret == null) {
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }

        String provided = request.getHeader(SECRET_HEADER);
        if (provided == null || !MessageDigest.isEqual(adminSecret, provided.getBytes(StandardCharsets.UTF_8))) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }

        chain.doFilter(request, response);
    }
}
