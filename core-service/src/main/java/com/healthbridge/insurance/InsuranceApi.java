package com.healthbridge.insurance;

import static com.healthbridge.insurance.InsuranceModels.*;
import static com.healthbridge.infrastructure.cache.ReferenceCache.Region.*;
import com.fasterxml.jackson.core.type.TypeReference;
import com.healthbridge.infrastructure.cache.ReferenceCache;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.security.Principal;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/insurance")
@Tag(name="Simulated insurance")
class InsuranceApi {
  private final InsurancePolicies policies;
  private final EligibilityService eligibility;
  private final InsuranceSnapshots snapshots;
  private final InsurancePreauthorization preauthorization;
  private final ReferenceCache cache;

  InsuranceApi(InsurancePolicies policies, EligibilityService eligibility, InsuranceSnapshots snapshots,
      InsurancePreauthorization preauthorization,ReferenceCache cache) {
    this.policies = policies;
    this.eligibility = eligibility;
    this.snapshots = snapshots;
    this.preauthorization = preauthorization;
    this.cache = cache;
  }

  @GetMapping("/providers")
  List<CatalogProvider> providers() { return cache.get(INSURERS,"active",new TypeReference<>() {},policies::providers); }

  @GetMapping("/providers/{id}/plans")
  List<Plan> plans(@PathVariable UUID id) { return cache.get(PLANS,id,new TypeReference<>() {},() -> policies.plans(id)); }

  @PostMapping("/policies")
  @ResponseStatus(HttpStatus.CREATED)
  Policy register(Principal principal,@Valid @RequestBody PolicyInput body) { return policies.register(user(principal),body); }

  @GetMapping("/policies/me")
  Page<Policy> policies(Principal principal,@RequestParam(defaultValue="0") @Min(0) int page,
      @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) { return policies.list(user(principal),page,size); }

  @GetMapping("/policies/{id}")
  Policy policy(Principal principal,@PathVariable UUID id) { return policies.own(user(principal),id); }

  @PutMapping("/policies/{id}")
  Policy update(Principal principal,@PathVariable UUID id,@Valid @RequestBody PolicyUpdate body) {
    return policies.update(user(principal),id,body);
  }

  @PatchMapping("/policies/{id}/primary")
  Policy primary(Principal principal,@PathVariable UUID id) { return policies.primary(user(principal),id); }

  @PatchMapping("/policies/{id}/deactivate")
  Policy deactivate(Principal principal,@PathVariable UUID id) { return policies.deactivate(user(principal),id); }

  @PostMapping("/eligibility/check")
  Comparison verify(Principal principal,@Valid @RequestBody CheckInput body) { return eligibility.compare(user(principal),body); }

  @GetMapping("/eligibility/{id}")
  Check check(Principal principal,@PathVariable UUID id) { return snapshots.own(user(principal),id); }

  @GetMapping("/eligibility/me")
  Page<Check> history(Principal principal,@RequestParam(defaultValue="0") @Min(0) int page,
      @RequestParam(defaultValue="20") @Min(1) @Max(100) int size,
      @RequestParam(defaultValue="") @Size(max=120) String search) {
    return snapshots.history(user(principal),search.strip(),page,size);
  }

  @PostMapping("/preauthorizations")
  @ResponseStatus(HttpStatus.CREATED)
  AuthorizationView request(Principal principal,@Valid @RequestBody AuthorizationInput body,
      @RequestHeader("Idempotency-Key") @Pattern(regexp="[A-Za-z0-9._:-]{1,128}") String key) {
    return preauthorization.request(user(principal),body.eligibilityCheckId(),key);
  }

  @GetMapping("/preauthorizations/{id}")
  AuthorizationView request(Principal principal,@PathVariable UUID id) { return preauthorization.detail(user(principal),id); }

  @GetMapping("/preauthorizations/me")
  Page<AuthorizationView> requests(Principal principal,@RequestParam(defaultValue="0") @Min(0) int page,
      @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) { return preauthorization.list(user(principal),page,size); }

  private static UUID user(Principal principal) { return UUID.fromString(principal.getName()); }
}
