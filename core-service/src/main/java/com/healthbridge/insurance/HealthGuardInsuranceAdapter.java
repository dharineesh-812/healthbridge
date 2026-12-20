package com.healthbridge.insurance;

import static com.healthbridge.insurance.InsuranceModels.*;
import static com.healthbridge.insurance.CoverageCalculator.percentage;
import java.math.BigDecimal;
import org.springframework.stereotype.Component;

@Component
final class HealthGuardInsuranceAdapter extends SimulatedAdapter {
  HealthGuardInsuranceAdapter(SimulatedTransport transport) { super(transport, "HEALTHGUARD", "HG"); }

  private record Member(Scenario fixture) {}
  private record Service(String type, NetworkInput network, Rule limits) {}
  private record Request(Member member, Service service) {}

  @Override
  public ProviderResult verify(ProviderInput request) {
    var response = http.read("/healthguard",
        new Request(new Member(request.scenario()), new Service(request.service(), request.network(), request.rule())))
        .path("eligibility");
    try {
      var policy = PolicyVerification.valueOf(response.path("memberStatus").asText());
      return normalized(policy, response.path("network"), response.path("serviceLimits"), response.path("reference"));
    } catch (IllegalArgumentException e) {
      throw malformed();
    }
  }

  @Override
  public Estimate estimate(BigDecimal fee, Rule rule) {
    var serviceAmount = fee.min(rule.maximum());
    var covered = percentage(serviceAmount, rule.percentage()).subtract(rule.deductible());
    return CoverageCalculator.estimate(fee, rule, covered.subtract(percentage(serviceAmount, rule.copayment())),
        "Service limit applied first, followed by coverage percentage, deductible and co-payment.");
  }
}
