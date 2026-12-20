package com.healthbridge.insurance;

import static com.healthbridge.insurance.InsuranceModels.*;
import java.math.BigDecimal;
import java.math.RoundingMode;

final class CoverageCalculator {
  private CoverageCalculator() {}

  static BigDecimal percentage(BigDecimal amount, BigDecimal percent) {
    return amount.multiply(percent).movePointLeft(2);
  }

  static Estimate estimate(BigDecimal fee, Rule rule, BigDecimal calculated, String calculation) {
    var covered = calculated.max(BigDecimal.ZERO).min(fee).min(rule.maximum()).min(rule.remaining())
        .setScale(2, RoundingMode.HALF_UP);
    var breakdown = new Breakdown(rule.percentage(), rule.deductible(), rule.copayment(),
        rule.maximum(), rule.remaining(), calculation);
    return new Estimate(covered, fee.subtract(covered), breakdown);
  }
}
