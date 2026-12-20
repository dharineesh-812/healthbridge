package com.healthbridge.identity;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.time.*;
import java.util.*;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;

@Service
@org.springframework.context.annotation.Profile("!split-core")
class TokenService {
  private final JwtEncoder encoder;
  private final JwtDecoder decoder;

  TokenService(@Value("${HEALTHBRIDGE_JWT_SECRET}") String secret) {
    byte[] bytes = Base64.getDecoder().decode(secret);
    if (bytes.length < 32)
      throw new IllegalArgumentException("JWT signing key requires at least 256 bits");
    var key = new SecretKeySpec(bytes, "HmacSHA256");
    encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
    var validator = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
    validator.setJwtValidator(JwtValidators.createDefaultWithIssuer("healthbridge"));
    decoder = validator;
  }

  String issue(Account account, String purpose, Duration ttl) {
    Instant now = Instant.now();
    var claims =
        JwtClaimsSet.builder()
            .issuer("healthbridge")
            .subject(account.id.toString())
            .id(UUID.randomUUID().toString())
            .issuedAt(now)
            .expiresAt(now.plus(ttl))
            .claim("purpose", purpose)
            .build();
    return encoder
        .encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
        .getTokenValue();
  }

  Jwt decode(String value, String purpose) {
    Jwt jwt = decoder.decode(value);
    if (!purpose.equals(jwt.getClaimAsString("purpose")))
      throw new BadJwtException("Invalid token purpose");
    return jwt;
  }
}
