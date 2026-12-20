package com.healthbridge.oauth.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.ArrayList;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class SigningKeys {
  @Bean
  JWKSource<SecurityContext> signingKeySource(
      @Value("${healthbridge.oauth.key-store}") Path path,
      @Value("${healthbridge.oauth.key-store-password}") String password,
      @Value("${healthbridge.oauth.active-key}") String active) throws Exception {
    var store = KeyStore.getInstance("PKCS12");
    char[] secret = password.toCharArray();
    try (var input = Files.newInputStream(path)) { store.load(input, secret); }
    var keys = new ArrayList<com.nimbusds.jose.jwk.JWK>();
    boolean activeFound = false;
    var aliases = store.aliases();
    while (aliases.hasMoreElements()) {
      String alias = aliases.nextElement();
      var certificate = store.getCertificate(alias);
      if (certificate == null || !(certificate.getPublicKey() instanceof RSAPublicKey publicKey)) continue;
      if (publicKey.getModulus().bitLength() < 2048) throw new IllegalArgumentException("Signing key is too small");
      var builder = new RSAKey.Builder(publicKey).keyID(alias).algorithm(JWSAlgorithm.RS256);
      if (alias.equals(active)) {
        if (!(store.getKey(alias, secret) instanceof RSAPrivateKey privateKey))
          throw new IllegalArgumentException("Active signing key must contain a private RSA key");
        builder.privateKey(privateKey);
        activeFound = true;
      }
      keys.add(builder.build());
    }
    java.util.Arrays.fill(secret, '\0');
    if (!activeFound) throw new IllegalArgumentException("Configured signing key is absent");
    var set = new JWKSet(keys);
    return (selector, context) -> selector.select(set);
  }
}
