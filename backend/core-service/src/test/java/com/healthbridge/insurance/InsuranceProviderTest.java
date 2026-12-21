package com.healthbridge.insurance;

import static com.healthbridge.insurance.InsuranceModels.*;
import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.*;

class InsuranceProviderTest {
  SimulatedTransport transport;
  InsuranceProvider care;
  InsuranceProvider medi;
  InsuranceProvider health;
  private final Rule rule = new Rule(amount("80"),amount("100"),amount("10"),amount("950"),amount("750"),true);

  @BeforeEach void start() throws Exception {
    transport = new SimulatedTransport(new ObjectMapper(),Duration.ofMillis(500),Duration.ofMillis(300),2,Duration.ofMillis(20));
    care = new CareShieldInsuranceAdapter(transport);
    medi = new MediSecureInsuranceAdapter(transport);
    health = new HealthGuardInsuranceAdapter(transport);
  }

  @AfterEach void stop() { transport.close(); }

  @Test void registrySelectsByCodeAndRejectsDuplicatesOrDisabledProviders() {
    var registry = new InsuranceProviderRegistry(List.of(care,medi,health));
    assertSame(medi,registry.require("MEDISECURE",true));
    assertEquals(4,registry.require("CARESHIELD",true).capabilities().size());
    assertThrows(RuntimeException.class,() -> registry.require("REAL",true));
    assertThrows(RuntimeException.class,() -> registry.require("MEDISECURE",false));
    assertThrows(IllegalStateException.class,() -> new InsuranceProviderRegistry(List.of(care,care)));
    assertTrue(care.acceptsNumber("CS-OK-SYNTH0001"));
    assertFalse(care.acceptsNumber("MS-OK-SYNTH0001"));
    assertFalse(medi.acceptsNumber("real-number"));
  }

  @Test void distinctHttpContractsNormalizePolicyNetworkAndBenefits() {
    for (var adapter : List.of(care,medi,health)) {
      var response = adapter.verify(input(Scenario.NORMAL,Network.IN_NETWORK));
      assertEquals(PolicyVerification.VALID,response.policy());
      assertEquals(Network.IN_NETWORK,response.network());
      assertEquals(rule,response.rule());
      assertTrue(response.reference().startsWith("SIM-"));
      assertEquals(PolicyVerification.INVALID,adapter.verify(input(Scenario.INVALID,Network.IN_NETWORK)).policy());
      assertEquals(PolicyVerification.EXPIRED,adapter.verify(input(Scenario.EXPIRED,Network.IN_NETWORK)).policy());
      assertEquals(Network.OUT_OF_NETWORK,adapter.verify(input(Scenario.NORMAL,Network.OUT_OF_NETWORK)).network());
      assertNull(adapter.verify(new ProviderInput(Scenario.NORMAL,new NetworkInput(Network.IN_NETWORK,"EXAMPLE"),null,"HOSPITAL")).rule());
    }
  }

  @Test void coverageStrategiesUseLimitsDeductibleCopaymentAndDeterministicRounding() {
    assertEquals(amount("750.00"),care.estimate(amount("1000.00"),rule).covered());
    assertEquals(amount("648.00"),medi.estimate(amount("1000.00"),rule).covered());
    assertEquals(amount("565.00"),health.estimate(amount("1000.00"),rule).covered());
    assertEquals(amount("352.00"),medi.estimate(amount("1000.00"),rule).patient());
    assertEquals(amount("0.00"),medi.estimate(amount("50.00"),rule).covered());
    var limited = new Rule(amount("50"),amount("0"),amount("0"),amount("500"),amount("500"),false);
    assertEquals(amount("0.01"),care.estimate(amount("0.01"),limited).covered());
    var maximum = new Rule(amount("100"),amount("0"),amount("0"),amount("30"),amount("500"),false);
    assertEquals(amount("30.00"),care.estimate(amount("100.00"),maximum).covered());
  }

  @Test void transportClassifiesTimeoutUnavailableMalformedAndRateLimited() {
    assertFailure(Scenario.TIMEOUT,"PROVIDER_TIMEOUT",true);
    assertFailure(Scenario.UNAVAILABLE,"PROVIDER_UNAVAILABLE",true);
    assertFailure(Scenario.MALFORMED,"MALFORMED_RESPONSE",false);
    assertFailure(Scenario.RATE_LIMITED,"PROVIDER_RATE_LIMITED",true);
  }

  private void assertFailure(Scenario scenario,String code,boolean retryable) {
    var error = assertThrows(SimulatedTransport.Unavailable.class,() -> health.verify(input(scenario,Network.IN_NETWORK)));
    assertEquals(new SimulatedTransport.Failure(code,retryable),error.failure);
  }

  private ProviderInput input(Scenario fixture,Network network) {
    return new ProviderInput(fixture,new NetworkInput(network,"EXAMPLE"),rule,"CONSULTATION");
  }

  private static BigDecimal amount(String number) { return new BigDecimal(number); }
}
