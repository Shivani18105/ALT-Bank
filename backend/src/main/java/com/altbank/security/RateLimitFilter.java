package com.altbank.security;

import com.altbank.config.AltBankProperties;
import com.altbank.domain.ErrorCode;
import com.altbank.exception.ApiError;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/** Brute-force / abuse protection: login per client address, money movement per authenticated user. */
public class RateLimitFilter extends OncePerRequestFilter {

    private final FixedWindowRateLimiter limiter = new FixedWindowRateLimiter();
    private final AltBankProperties.RateLimit limits;
    private final ObjectMapper mapper;

    public RateLimitFilter(AltBankProperties props, ObjectMapper mapper) {
        this.limits = props.rateLimit();
        this.mapper = mapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String path = req.getRequestURI();
        boolean allowed = true;
        if ("POST".equals(req.getMethod()) && path.equals("/api/v1/auth/login")) {
            allowed = limiter.tryAcquire("login:" + req.getRemoteAddr(), limits.loginPerMinute());
        } else if ("POST".equals(req.getMethod()) && path.startsWith("/api/v1/transactions/")) {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.getPrincipal() instanceof AuthenticatedUser user) {
                allowed = limiter.tryAcquire("txn:" + user.userId(), limits.transactionsPerMinute());
            }
        }
        if (!allowed) {
            res.setStatus(429);
            res.setHeader("Retry-After", "60");
            res.setContentType(MediaType.APPLICATION_JSON_VALUE);
            mapper.writeValue(res.getOutputStream(), ApiError.of(429, ErrorCode.RATE_LIMITED.name(),
                    "Too many requests. Please slow down.", path, MDC.get("correlationId")));
            return;
        }
        chain.doFilter(req, res);
    }
}
