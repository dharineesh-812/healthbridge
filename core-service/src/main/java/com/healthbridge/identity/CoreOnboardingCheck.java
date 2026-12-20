package com.healthbridge.identity;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

class CoreOnboardingCheck extends OncePerRequestFilter {
  private final JdbcTemplate db;
  CoreOnboardingCheck(JdbcTemplate db) { this.db=db; }

  @Override protected boolean shouldNotFilter(HttpServletRequest request) {
    String path=request.getRequestURI();
    return !path.startsWith("/api/v1/") || path.startsWith("/api/v1/health")
        || path.equals("/api/v1/auth/me") || path.equals("/api/v1/auth/csrf")
        || path.matches("/api/v1/(patients|doctors|researchers)/me");
  }

  @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)
      throws ServletException,IOException {
    if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken token) {
      String role=token.getToken().getClaimAsString("role");
      if (!"ADMIN".equals(role) && !Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM "
          + IdentityService.table(role)+" WHERE user_id=?)",Boolean.class,UUID.fromString(token.getName())))) {
        response.sendError(409,"Complete your healthcare profile before continuing");
        return;
      }
    }
    chain.doFilter(request,response);
  }
}
