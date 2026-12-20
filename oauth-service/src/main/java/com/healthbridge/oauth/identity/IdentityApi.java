package com.healthbridge.oauth.identity;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.security.Principal;
import java.util.Locale;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
class IdentityApi {
  record Registration(@NotBlank @Email @Size(max=254) String email,
                      @NotNull @Size(min=12,max=72) String password) {}
  record StatusChange(@NotBlank String status) {}
  record PasswordChange(@NotBlank @Size(max=72) String currentPassword,
                        @NotBlank @Size(min=12,max=72) String newPassword) {}
  private final IdentityService identities;

  IdentityApi(IdentityService identities) { this.identities = identities; }

  @GetMapping("/api/v1/auth/csrf")
  Map<String,String> csrf(CsrfToken token) { return Map.of("token", token.getToken()); }

  @PostMapping("/api/v1/auth/register/{role}")
  @ResponseStatus(HttpStatus.CREATED)
  IdentityService.Identity register(@PathVariable String role, @Valid @RequestBody Registration registration) {
    try {
      return identities.register(registration.email(), registration.password(), role.toUpperCase(Locale.ROOT));
    } catch (DataIntegrityViolationException duplicate) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "Account already registered");
    }
  }

  @GetMapping("/api/v1/auth/identity")
  IdentityService.Identity identity(Principal principal) { return identities.identity(principal.getName()); }

  @PostMapping("/api/v1/auth/password")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void password(org.springframework.security.core.Authentication principal,
      @Valid @RequestBody PasswordChange change, jakarta.servlet.http.HttpServletRequest request,
      jakarta.servlet.http.HttpServletResponse response) {
    identities.changePassword(principal.getName(), change.currentPassword(), change.newPassword());
    new org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler().logout(request,response,principal);
  }

  @PatchMapping("/api/v1/auth/admin/users/{id}/status")
  IdentityService.Identity status(Principal principal, @PathVariable java.util.UUID id,
                                  @Valid @RequestBody StatusChange change) {
    return identities.changeStatus(principal.getName(), id.toString(), change.status());
  }

  @GetMapping("/api/v1/auth/admin/users")
  Object users(Principal principal,@RequestParam(defaultValue="0") @Min(0) int page,
      @RequestParam(defaultValue="25") @Min(1) @Max(100) int size,
      @RequestParam(defaultValue="") @Size(max=120) String search) {
    return identities.list(principal.getName(),page,size,search.strip());
  }

  @GetMapping(value="/oauth/sign-in", produces=MediaType.TEXT_HTML_VALUE)
  ResponseEntity<String> signIn(CsrfToken csrf, @RequestParam(required=false) String error) {
    String token = org.springframework.web.util.HtmlUtils.htmlEscape(csrf.getToken());
    String status = error == null ? "" : "<p role='alert'>Sign in failed. Check your credentials.</p>";
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body("""
        <!doctype html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><link rel="icon" type="image/svg+xml" href="/favicon.svg">
        <title>Sign in to HealthBridge</title><style>body{font:16px system-ui;background:#f8fafc;color:#0f172a;margin:0;padding:24px}main{max-width:420px;margin:8vh auto;background:white;padding:24px;border:1px solid #e2e8f0;border-radius:10px}label{display:block;margin:16px 0 4px}input:not([type=hidden]){box-sizing:border-box;width:100%%;padding:10px;border:1px solid #64748b;border-radius:6px}button{margin-top:20px;padding:12px 20px;background:#0f766e;color:white;border:0;border-radius:6px;font-weight:bold}a{color:#0f766e}</style></head>
        <body><main><h1>HealthBridge</h1><h2>Sign in</h2>%s
        <form action="/oauth/sign-in" method="post"><input type="hidden" name="_csrf" value="%s">
        <label for="email">Email</label><input id="email" name="username" type="email" autocomplete="username" required>
        <label for="password">Password</label><input id="password" name="password" type="password" autocomplete="current-password" required>
        <button type="submit">Sign in</button></form><p><a href="/register">Create an account</a></p></main></body></html>
        """.formatted(status, token));
  }
}
