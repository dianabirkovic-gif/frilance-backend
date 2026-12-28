package com.frilanceos.backend.common.security;

import com.frilanceos.backend.auth.UserAccountRepository;
import com.frilanceos.backend.auth.UserStatus;
import com.frilanceos.backend.common.tenant.TenantContext;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.lang.NonNull;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Extracts the bearer token (if any), authenticates the request, and — this
 * is the load-bearing part for NFR-04 — binds {@link TenantContext} for the
 * duration of the request so every repository call downstream is scoped
 * without each service having to thread a tenant id through manually.
 */
@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    private final JwtService jwtService;
    private final UserAccountRepository userAccountRepository;

    public JwtAuthenticationFilter(JwtService jwtService, UserAccountRepository userAccountRepository) {
        this.jwtService = jwtService;
        this.userAccountRepository = userAccountRepository;
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                     @NonNull HttpServletResponse response,
                                     @NonNull FilterChain filterChain) throws ServletException, IOException {
        try {
            String header = request.getHeader("Authorization");
            if (header != null && header.startsWith(BEARER_PREFIX)) {
                String token = header.substring(BEARER_PREFIX.length());
                JwtService.ParsedToken parsed = jwtService.parse(token);
                // Tokens live 24h, but who someone is changes sooner: a member the
                // owner removed must lose access now, and someone made an agency
                // owner must see their team without signing in again. So the role
                // and the agency come from the account as it is now, not the token.
                var account = userAccountRepository.findById(parsed.userId()).orElse(null);
                if (account == null || account.getStatus() == UserStatus.DEACTIVATED
                        || account.getStatus() == UserStatus.DELETED) {
                    SecurityContextHolder.clearContext();
                    response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Access closed");
                    return;
                }

                SecurityUser principal = new SecurityUser(account.getId(), account.tenantId(), account.getRole());
                var authentication = new UsernamePasswordAuthenticationToken(
                        principal, null, principal.getAuthorities());
                authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                SecurityContextHolder.getContext().setAuthentication(authentication);

                TenantContext.set(account.tenantId(), account.getId());
            }
            filterChain.doFilter(request, response);
        } catch (JwtException | IllegalArgumentException invalidToken) {
            SecurityContextHolder.clearContext();
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Invalid or expired token");
        } finally {
            TenantContext.clear();
        }
    }
}