
package com.healthbridge.research;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.core.annotation.Order;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(org.springframework.core.Ordered.HIGHEST_PRECEDENCE+10)
class ResearchRequestCorrelation extends OncePerRequestFilter {
  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    String path = request.getServletPath();
    return !path.startsWith("/api/v1/");
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)
      throws IOException,ServletException {
    String supplied=request.getHeader("X-Correlation-ID");
    String correlation=supplied!=null && supplied.matches("[a-fA-F0-9]{8}(-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}")
        ? UUID.fromString(supplied).toString() : UUID.randomUUID().toString();
    try (var scope = MDC.putCloseable("correlationId",correlation);
         var legacy = MDC.putCloseable("researchCorrelation",correlation)) {
      response.setHeader("X-Correlation-ID",correlation);
      if (request.getServletPath().contains("/research/")) response.setHeader("X-Research-Correlation-ID",correlation);
      chain.doFilter(request,response);
    }
  }
}
