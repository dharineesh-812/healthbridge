package com.healthbridge.insurance;

import static com.healthbridge.insurance.InsuranceModels.*;
import static com.healthbridge.insurance.CoverageCalculator.percentage;
import java.math.BigDecimal;
import org.springframework.stereotype.Component;

@Component
final class MediSecureInsuranceAdapter extends SimulatedAdapter {
  MediSecureInsuranceAdapter(SimulatedTransport transport) { super(transport, "MEDISECURE", "MS"); }

  private record Request(Scenario testCase, NetworkInput facility, Rule terms) {}

  @Override
  public ProviderResult verify(ProviderInput request) {
    var response = http.read("/medisecure", new Request(request.scenario(), request.network(), request.rule()));
    var policy = switch (response.path("code").asText()) {
      case "00" -> PolicyVerification.VALID;
      case "41" -> PolicyVerification.EXPIRED;
      case "14" -> PolicyVerification.INVALID;
      default -> throw malformed();
    };
    return normalized(policy, response.path("facility"), response.path("terms"), response.path("traceId"));
  }

  @Override
  public Estimate estimate(BigDecimal fee, Rule rule) {
    var eligibleFee = fee.subtract(rule.deductible()).max(BigDecimal.ZERO);
    var share = percentage(eligibleFee, rule.percentage());
    return CoverageCalculator.estimate(fee, rule, share.subtract(percentage(share, rule.copayment())),
        "Deductible applied first, then the coverage percentage and co-payment, subject to benefit limits.");
  }
}
