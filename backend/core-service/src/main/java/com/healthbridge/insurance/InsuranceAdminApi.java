package com.healthbridge.insurance;

import static com.healthbridge.insurance.InsuranceAdministration.*;
import static com.healthbridge.insurance.InsuranceAdministration.Resource.*;
import com.healthbridge.insurance.InsuranceModels.Page;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/insurance")
@Tag(name="Insurance administration")
class InsuranceAdminApi {
  private final InsuranceAdministration administration;

  InsuranceAdminApi(InsuranceAdministration administration) { this.administration = administration; }

  @GetMapping("/providers")
  Page<Map<String,Object>> providers(@RequestParam(defaultValue="0") @Min(0) int page,
      @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) { return administration.list(PROVIDERS,page,size); }

  @GetMapping("/plans")
  Page<Map<String,Object>> plans(@RequestParam(defaultValue="0") @Min(0) int page,
      @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) { return administration.list(PLANS,page,size); }

  @GetMapping("/networks")
  Page<Map<String,Object>> networks(@RequestParam(defaultValue="0") @Min(0) int page,
      @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) { return administration.list(NETWORKS,page,size); }

  @GetMapping("/coverage-rules")
  Page<Map<String,Object>> rules(@RequestParam(defaultValue="0") @Min(0) int page,
      @RequestParam(defaultValue="20") @Min(1) @Max(100) int size) { return administration.list(RULES,page,size); }

  @PostMapping("/providers")
  @ResponseStatus(HttpStatus.CREATED)
  Map<String,UUID> createProvider(@Valid @RequestBody ProviderInput body) { return id(administration.provider(null,body)); }

  @PutMapping("/providers/{id}")
  Map<String,UUID> updateProvider(@PathVariable UUID id,@Valid @RequestBody ProviderInput body) {
    return id(administration.provider(id,body));
  }

  @PatchMapping("/providers/{id}/status")
  Map<String,UUID> providerStatus(@PathVariable UUID id,@Valid @RequestBody StatusInput body) {
    return id(administration.status(id,body));
  }

  @PostMapping("/plans")
  @ResponseStatus(HttpStatus.CREATED)
  Map<String,UUID> createPlan(@Valid @RequestBody PlanInput body) { return id(administration.plan(null,body)); }

  @PutMapping("/plans/{id}")
  Map<String,UUID> updatePlan(@PathVariable UUID id,@Valid @RequestBody PlanInput body) { return id(administration.plan(id,body)); }

  @PostMapping("/networks")
  @ResponseStatus(HttpStatus.CREATED)
  Map<String,UUID> createNetwork(@Valid @RequestBody NetworkInput body) { return id(administration.network(null,body)); }

  @PutMapping("/networks/{id}")
  Map<String,UUID> updateNetwork(@PathVariable UUID id,@Valid @RequestBody NetworkInput body) {
    return id(administration.network(id,body));
  }

  @PostMapping("/coverage-rules")
  @ResponseStatus(HttpStatus.CREATED)
  Map<String,UUID> createRule(@Valid @RequestBody RuleInput body) { return id(administration.rule(null,body)); }

  @PutMapping("/coverage-rules/{id}")
  Map<String,UUID> updateRule(@PathVariable UUID id,@Valid @RequestBody RuleInput body) { return id(administration.rule(id,body)); }

  @GetMapping("/statistics")
  Map<String,Object> statistics() { return administration.statistics(); }

  private static Map<String,UUID> id(UUID id) { return Map.of("id",id); }
}
