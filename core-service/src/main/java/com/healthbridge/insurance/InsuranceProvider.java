package com.healthbridge.insurance;

import static com.healthbridge.insurance.InsuranceModels.*;
import java.math.BigDecimal;
import java.util.List;

interface InsuranceProvider {
  String code();
  boolean acceptsNumber(String number);
  ProviderResult verify(ProviderInput request);
  Estimate estimate(BigDecimal fee, Rule rule);

  default List<String> capabilities() {
    return List.of("POLICY_VERIFICATION", "HOSPITAL_NETWORK", "CONSULTATION_ESTIMATE", "SIMULATED_PREAUTHORIZATION");
  }
}
