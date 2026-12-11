package com.liveops.modules.shared;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;

@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private final RateLimiter rateLimiter;
    private final RateLimitProperties properties;

    public RateLimitFilter(RateLimiter rateLimiter, RateLimitProperties properties) {
        this.rateLimiter = rateLimiter;
        this.properties = properties;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        if (!properties.enabled() || !isRateLimitedPath(request.getRequestURI())) {
            filterChain.doFilter(request, response);
            return;
        }

        String clientKey = resolveClientBucket(request);
        int limit = Math.max(1, properties.requestsPerMinute());
        RateLimiter.RateLimitDecision decision = rateLimiter.tryConsume(clientKey, limit);
        response.setHeader("X-RateLimit-Remaining", String.valueOf(decision.remaining()));

        if (!decision.allowed()) {
            response.setStatus(429);
            response.setHeader("Retry-After", String.valueOf(decision.retryAfterSeconds()));
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            String corrId = MDC.get(CorrelationIdFilter.MDC_KEY);
            response.getWriter().write("{\"timestamp\":\"" + Instant.now()
                    + "\",\"status\":429,\"error\":\"Too Many Requests\",\"message\":\"Rate limit exceeded\",\"correlationId\":\""
                    + (corrId != null ? corrId : "") + "\"}");
            return;
        }

        filterChain.doFilter(request, response);
    }

    private boolean isRateLimitedPath(String uri) {
        return uri.startsWith("/api/auth/login")
                || uri.startsWith("/api/auth/register")
                || uri.startsWith("/api/auth/refresh")
                || uri.startsWith("/api/v1/auth/login")
                || uri.startsWith("/api/v1/auth/register")
                || uri.startsWith("/api/v1/auth/refresh")
                || uri.startsWith("/api/webhooks/")
                || uri.startsWith("/api/v1/webhooks/")
                || uri.startsWith("/api/v1/telemetry/");
    }

    private String resolveClientBucket(HttpServletRequest request) {
        String apiKey = request.getHeader("X-LiveOps-Key");
        if (apiKey != null && apiKey.length() >= 12) {
            return "key:" + apiKey.substring(0, 12);
        }
        String ip = request.getRemoteAddr();
        return "ip:" + (ip != null ? ip : "unknown");
    }
}
