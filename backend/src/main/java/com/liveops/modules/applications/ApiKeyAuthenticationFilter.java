package com.liveops.modules.applications;

import com.liveops.modules.shared.CorrelationIdFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Component
public class ApiKeyAuthenticationFilter extends OncePerRequestFilter {

    public static final String API_KEY_HEADER = "X-LiveOps-Key";

    private final IngestionApiKeyService apiKeyService;

    public ApiKeyAuthenticationFilter(IngestionApiKeyService apiKeyService) {
        this.apiKeyService = apiKeyService;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String rawKey = request.getHeader(API_KEY_HEADER);
        if (rawKey != null && !rawKey.isBlank()) {
            Optional<ApiKeyPrincipal> principalOpt = apiKeyService.authenticateRawKey(rawKey);
            if (principalOpt.isEmpty()) {
                SecurityContextHolder.clearContext();
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                String corrId = MDC.get(CorrelationIdFilter.MDC_KEY);
                response.getWriter().write("{\"timestamp\":\"" + Instant.now()
                        + "\",\"status\":401,\"error\":\"Unauthorized\",\"message\":\"Invalid or revoked API key\",\"correlationId\":\""
                        + (corrId != null ? corrId : "") + "\"}");
                return;
            }
            var auth = new UsernamePasswordAuthenticationToken(
                    principalOpt.get(),
                    null,
                    List.of(new SimpleGrantedAuthority("ROLE_INGESTION"))
            );
            SecurityContextHolder.getContext().setAuthentication(auth);
        }
        filterChain.doFilter(request, response);
    }
}
