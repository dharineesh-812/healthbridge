package com.healthbridge.insurance;

import static com.healthbridge.insurance.InsuranceModels.*;
import static com.healthbridge.insurance.CoverageCalculator.percentage;
import java.math.BigDecimal;
import org.springframework.stereotype.Component;

@Component
final class CareShieldInsuranceAdapter extends SimulatedAdapter {
  CareShieldInsuranceAdapter(SimulatedTransport transport) { super(transport, "CARESHIELD", "CS"); }

  private record Request(Scenario demo, NetworkInput network, Rule benefit) {}

  @Override
  public ProviderResult verify(ProviderInput request) {
    var response = http.read("/careshield", new Request(request.scenario(), request.network(), request.rule()));
    var policy = flag(response, "eligible") ? PolicyVerification.VALID :
        flag(response, "expired") ? PolicyVerification.EXPIRED : PolicyVerification.INVALID;
    var data = response.path("data");
    return normalized(policy, data.path("network"), data.path("coverage"), response.path("confirmation"));
  }

  @Override
  public Estimate estimate(BigDecimal fee, Rule rule) {
    return CoverageCalculator.estimate(fee, rule, percentage(fee, rule.percentage()),
        "Coverage percentage applied to the consultation fee, subject to benefit limits.");
  }
}
