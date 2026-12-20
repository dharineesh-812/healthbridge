package com.healthbridge.identity;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.security.Principal;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@org.springframework.context.annotation.Profile("!split-core")
@RequestMapping("/api/v1")
class IdentityApi {
  record Registration(
      @NotBlank @Email @Size(max = 254) String email,
      @NotNull @Size(min = 12, max = 72) String password,
      @NotNull @Valid IdentityService.Profile profile) {}

  record Login(
      @NotBlank @Email @Size(max = 254) String email, @NotNull @Size(max = 72) String password) {}

  record Decision(@NotBlank String status) {}

  private final IdentityService service;
  private final boolean secure;

  IdentityApi(
      IdentityService service, @Value("${HEALTHBRIDGE_SECURE_COOKIES:true}") boolean secure) {
    this.service = service;
    this.secure = secure;
  }

  @GetMapping("/auth/csrf")
  Map<String, String> csrf(CsrfToken token) {
    return Map.of("token", token.getToken());
  }

  @PostMapping("/auth/register/{role}")
  @ResponseStatus(HttpStatus.CREATED)
  void register(@PathVariable String role, @Valid @RequestBody Registration r) {
    service.register(role.toUpperCase(Locale.ROOT), r.email(), r.password(), r.profile());
  }

  private String cookie(String token, Duration age) {
    return ResponseCookie.from("hb_refresh", token)
        .httpOnly(true)
        .secure(secure)
        .sameSite("Strict")
        .path("/api/v1/auth")
        .maxAge(age)
        .build()
        .toString();
  }

  private ResponseEntity<?> session(IdentityService.Session s) {
    return ResponseEntity.ok()
        .header(HttpHeaders.SET_COOKIE, cookie(s.refreshToken(), Duration.ofDays(7)))
        .cacheControl(CacheControl.noStore())
        .body(Map.of("accessToken", s.accessToken()));
  }

  @PostMapping("/auth/login")
  ResponseEntity<?> login(@Valid @RequestBody Login r) {
    return session(service.login(r.email(), r.password()));
  }

  @PostMapping("/auth/refresh")
  ResponseEntity<?> refresh(@CookieValue(name = "hb_refresh", required = false) String value) {
    return session(service.rotate(value));
  }

  @PostMapping("/auth/logout")
  ResponseEntity<?> logout(@CookieValue(name = "hb_refresh", required = false) String value) {
    service.logout(value);
    return ResponseEntity.noContent()
        .header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO))
        .build();
  }

  @GetMapping("/auth/me")
  Map<String, Object> me(Principal p) {
    return service.me(UUID.fromString(p.getName()));
  }

  @GetMapping("/{role:patients|doctors|researchers}/me")
  Object profile(Principal p, @PathVariable String role) {
    var me = me(p);
    if (!role.equals(me.get("role").toString().toLowerCase(Locale.ROOT) + "s"))
      throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    return me.get("profile");
  }

  @PutMapping("/{role:patients|doctors|researchers}/me")
  void edit(
      Principal p, @PathVariable String role, @Valid @RequestBody IdentityService.Profile profile) {
    service.edit(
        UUID.fromString(p.getName()),
        role.substring(0, role.length() - 1).toUpperCase(Locale.ROOT),
        profile);
  }

  @GetMapping("/admin/{list:users|verifications}")
  Object list(
      @PathVariable String list,
      @RequestParam(defaultValue = "0") @Min(0) int page,
      @RequestParam(defaultValue = "25") @Min(1) @Max(100) int size,
      @RequestParam(defaultValue = "") @Size(max = 120) String search) {
    return service.list(list.equals("verifications"), page, size, search.strip());
  }

  @PatchMapping({
    "/admin/{collection:doctors|researchers}/{id}/verification",
    "/admin/{collection:users}/{id}/status"
  })
  void moderate(
      Principal p,
      @PathVariable String collection,
      @PathVariable UUID id,
      @Valid @RequestBody Decision d) {
    service.moderate(UUID.fromString(p.getName()), collection, id, d.status());
  }
}
