package com.n33miaz.stats.filter;

import jakarta.servlet.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import com.n33miaz.stats.limit.AllowedUsers;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Locale;

@Component
public class UserRestrictionFilter implements Filter {

    public static final String DEFAULT_ALLOWED_USER = AllowedUsers.DEFAULT_USER;

    private final AllowedUsers allowedUsers;

    public UserRestrictionFilter(AllowedUsers allowedUsers) {
        this.allowedUsers = allowedUsers;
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

        // the container hides the body of a non form-data multipart request from this filter while
        // the MVC layer still binds its parts; the API takes no uploads, so refuse every multipart body
        // the controllers receive repeated values joined together ("a,a"), which names no user
        boolean isRestricted = isMultipart(req) || AllowedUsers.USER_PARAMS.stream()
                .map(param -> AllowedUsers.requestValues(req, param))
                .anyMatch(values -> values.size() > 1
                        || values.stream().anyMatch(value -> !allowedUsers.isAllowed(value)));

        if (isRestricted) {
            writeAccessDeniedSvg(res);
            return;
        }

        chain.doFilter(request, response);
    }

    private static boolean isMultipart(HttpServletRequest request) {
        String contentType = request.getContentType();
        return contentType != null
                && contentType.strip().toLowerCase(Locale.ROOT).startsWith("multipart/");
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