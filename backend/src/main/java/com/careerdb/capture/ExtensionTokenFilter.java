package com.careerdb.capture;

import com.careerdb.auth.UserPrincipal;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;
import java.util.Optional;
import java.util.UUID;

/**
 * Authenticates scoped browser-extension bearer tokens (cdbx_...) with ROLE_EXTENSION,
 * which SecurityConfig restricts solely to POST /api/applications/ingest.
 */
@Component
public class ExtensionTokenFilter extends OncePerRequestFilter {

    private final ExtensionTokenService tokenService;

    public ExtensionTokenFilter(ExtensionTokenService tokenService) {
        this.tokenService = tokenService;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String authHeader = request.getHeader("Authorization");
        if (SecurityContextHolder.getContext().getAuthentication() == null
                && StringUtils.hasText(authHeader)
                && authHeader.startsWith("Bearer " + ExtensionTokenService.TOKEN_PREFIX)) {
            String rawToken = authHeader.substring(7).trim();
            Optional<UUID> userId = tokenService.authenticate(rawToken);
            if (userId.isPresent()) {
                UserPrincipal principal = new UserPrincipal(userId.get(), "extension", "EXTENSION");
                UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                        principal,
                        null,
                        Collections.singletonList(new SimpleGrantedAuthority("ROLE_EXTENSION"))
                );
                authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                SecurityContextHolder.getContext().setAuthentication(authentication);
            }
        }

        filterChain.doFilter(request, response);
    }
}
