package com.healthbridge.insurance;

import java.util.*;
import org.springframework.stereotype.Component;

@Component
final class InsuranceProviderRegistry {
  private final Map<String, InsuranceProvider> adapters;

  InsuranceProviderRegistry(List<InsuranceProvider> providers) {
    var registered = new HashMap<String, InsuranceProvider>();
    for (var provider : providers) {
      if (registered.putIfAbsent(provider.code(), provider) != null) {
        throw new IllegalStateException("Duplicate insurance adapter: " + provider.code());
      }
    }
    adapters = Map.copyOf(registered);
  }

  Optional<InsuranceProvider> find(String code) { return Optional.ofNullable(adapters.get(code)); }

  InsuranceProvider require(String code, boolean active) {
    return find(code).filter(adapter -> active)
        .orElseThrow(() -> InsuranceErrors.badRequest("This simulated insurance provider is unavailable."));
  }
}
