package com.healthbridge.insurance;

import static com.healthbridge.insurance.InsuranceModels.*;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Locale;

abstract class SimulatedAdapter implements InsuranceProvider {
  final SimulatedTransport http;
  private final String code;
  private final String prefix;

  SimulatedAdapter(SimulatedTransport http, String code, String prefix) {
    this.http = http;
    this.code = code;
    this.prefix = prefix;
  }

  @Override
  public String code() { return code; }

  @Override
  public boolean acceptsNumber(String number) {
    return number.toUpperCase(Locale.ROOT).matches(prefix + "-(OK|INVALID|EXPIRED|TIMEOUT|UNAVAILABLE|MALFORMED|RATE_LIMITED)-[A-Z0-9]{8,16}");
  }

  ProviderResult normalized(PolicyVerification policy, JsonNode facility, JsonNode terms, JsonNode reference) {
    try {
      var network = Network.valueOf(facility.required("status").textValue());
      Rule rule = null;
      if (!terms.isNull()) {
        rule = new Rule(decimal(terms, "percentage"), decimal(terms, "deductible"), decimal(terms, "copayment"),
            decimal(terms, "maximum"), decimal(terms, "remaining"), flag(terms, "preauthorization"));
      }
      String value = reference.textValue();
      if (value == null || !value.matches("SIM-[a-f0-9-]{36}")) throw malformed();
      return new ProviderResult(policy, network, rule, value);
    } catch (IllegalArgumentException | NullPointerException e) {
      throw malformed();
    }
  }

  static boolean flag(JsonNode node, String field) {
    var value = node.path(field);
    if (!value.isBoolean()) throw malformed();
    return value.booleanValue();
  }

  private static java.math.BigDecimal decimal(JsonNode node, String field) {
    var value = node.path(field);
    if (!value.isNumber() || value.decimalValue().signum() < 0) throw malformed();
    return value.decimalValue();
  }

  static SimulatedTransport.Unavailable malformed() {
    return new SimulatedTransport.Unavailable("MALFORMED_RESPONSE", false);
  }
}
