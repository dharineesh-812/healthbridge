package com.healthbridge.identity;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

@Configuration(proxyBeanMethods = false)
@Profile("production")
class ReleaseConfiguration {
  ReleaseConfiguration(Environment env) {
    origin(env.getRequiredProperty("HEALTHBRIDGE_PUBLIC_URL"));
    if (env.acceptsProfiles(Profiles.of("dev"))
        || env.getProperty("HEALTHBRIDGE_MEDICAL_DEV_ALLOW_UNSCANNED", boolean.class, false)
        || !env.getProperty("HEALTHBRIDGE_SECURE_COOKIES", boolean.class, true)) {
      throw new IllegalStateException("The production profile requires secure cookies and disallows development fixtures and scanner bypass.");
    }
    for (String key : List.of("POSTGRES_PASSWORD", "REDIS_PASSWORD", "RABBITMQ_PASSWORD", "MINIO_SECRET_KEY")) {
      if (env.getProperty(key, "").length() < 16) {
        throw new IllegalStateException(key + " requires a deployment secret of at least 16 characters.");
      }
    }
  }

  static List<String> origins(String value) {
    return Arrays.stream(value.split(",")).map(String::trim).filter(part -> !part.isEmpty())
        .map(ReleaseConfiguration::origin).distinct().toList();
  }

  private static String origin(String value) {
    try {
      URI uri = URI.create(value);
      if ("https".equals(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null
          && uri.getRawQuery() == null && uri.getRawFragment() == null && uri.getRawPath().isEmpty()
          && uri.getPort() != 0 && uri.getPort() <= 65535) return value;
    } catch (IllegalArgumentException invalid) {
      // Keep configuration secrets and malformed input out of startup logs.
    }
    throw new IllegalArgumentException("Configure exact HTTPS origins without paths, credentials, wildcards or query parameters.");
  }
}
