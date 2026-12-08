package com.n33miaz.stats.filter;

import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Component
public class UserRestrictionFilter implements Filter {

    public static final String DEFAULT_ALLOWED_USER = "n33miaz";

    private static final List<String> USER_PARAMS = List.of("username", "user", "login", "waka_user");

    /** WakaTime alias for the owner of the API key, never accepted from a caller. */
    private static final String RESERVED_USER = "current";

    private final Set<String> allowedUsers;

    /**
     * @param allowedUsers comma-separated usernames from {@code stats.allowed-users};
     *                     a value with no usernames keeps the default.
     */
    public UserRestrictionFilter(
            @Value("${stats.allowed-users:" + DEFAULT_ALLOWED_USER + "}") String allowedUsers) {
        this.allowedUsers = parseAllowedUsers(allowedUsers);
    }

    /** Lower-cased names of a comma-separated list; a list with no names gives the default. */
    public static Set<String> parseAllowedUsers(String allowedUsers) {
        Set<String> configured = Arrays.stream(allowedUsers.split(","))
                .map(String::strip)
                .filter(user -> !user.isEmpty())
                .map(user -> user.toLowerCase(Locale.ROOT))
                .filter(user -> !user.equals(RESERVED_USER))
                .collect(Collectors.toUnmodifiableSet());
        return configured.isEmpty() ? Set.of(DEFAULT_ALLOWED_USER) : configured;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {

        HttpServletRequest req = (HttpServletRequest) request;
        HttpServletResponse res = (HttpServletResponse) response;
        String path = req.getRequestURI();

        if (path.startsWith("/swagger") || path.startsWith("/v3/api-docs") || path.startsWith("/webjars")) {
            chain.doFilter(request, response);
            return;
        }

        // every value counts: the controllers receive repeated parameters joined together
        boolean isRestricted = USER_PARAMS.stream()
                .map(req::getParameterValues)
                .filter(Objects::nonNull)
                .flatMap(Arrays::stream)
                .anyMatch(value -> !allowedUsers.contains(value.toLowerCase(Locale.ROOT)));

        if (isRestricted) {
            writeAccessDeniedSvg(res);
            return;
        }

        chain.doFilter(request, response);
    }

    private void writeAccessDeniedSvg(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_OK);
        response.setContentType("image/svg+xml");
        response.setCharacterEncoding("UTF-8");

        response.setHeader("Cache-Control", "no-cache, no-store, must-revalidate");

        String svg = """
                <svg width="600" height="200" viewBox="0 0 600 200" fill="none" xmlns="http://www.w3.org/2000/svg">
                    <style>
                        .bg { fill: #0d1117; stroke: #30363d; }
                        .title { font: 700 20px 'Segoe UI', Ubuntu, Sans-Serif; fill: #ff6b6b; }
                        .text { font: 400 14px 'Segoe UI', Ubuntu, Sans-Serif; fill: #c9d1d9; }
                        .sub { font: 400 12px 'Segoe UI', Ubuntu, Sans-Serif; fill: #8b949e; }
                    </style>
                    <rect x="0.5" y="0.5" width="599" height="199" rx="10" class="bg" stroke-width="1"/>

                    <g transform="translate(300, 50)">
                        <text x="0" y="0" text-anchor="middle" class="title">Acesso Limitado / Access Restricted</text>
                    </g>

                    <g transform="translate(300, 90)">
                        <text x="0" y="0" text-anchor="middle" class="text">
                            Desculpe! Como utilizo o plano gratuito de hospedagem,
                        </text>
                        <text x="0" y="20" text-anchor="middle" class="text">
                            precisei limitar o uso desta API apenas para o meu perfil (@n33miaz)
                        </text>
                        <text x="0" y="40" text-anchor="middle" class="text">
                            para evitar sobrecarga e garantir a disponibilidade.
                        </text>
                    </g>

                    <g transform="translate(300, 160)">
                        <text x="0" y="0" text-anchor="middle" class="sub">
                            Sorry! To save resources on the free tier, this API is currently limited to the owner.
                        </text>
                    </g>
                </svg>
                """;

        response.getWriter().write(svg);
    }
}