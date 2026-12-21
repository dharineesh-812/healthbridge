package com.healthbridge.insurance;

import static com.healthbridge.insurance.InsuranceModels.*;
import jakarta.annotation.PreDestroy;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class EligibilityService {
  private record RequestKey(UUID patient, UUID affiliation, UUID hospital, Mode mode) {}
  private record Task(Candidate candidate, Check cached, ProviderInput input) {}
  private record Prepared(Context context, long revision, String specialties, List<Task> tasks) {}
  private record Outcome(ProviderResult result, String failure) {}
  private final InsurancePolicies policies;
  private final InsuranceSnapshots snapshots;
  private final InsuranceProviderRegistry adapters;
  private final Duration validity;
  private final Duration deadline;
  private final TransactionTemplate read;
  private final TransactionTemplate write;
  private final MeterRegistry metrics;
  private final ExecutorService workers = new ThreadPoolExecutor(8,8,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(32));
  private final ConcurrentMap<RequestKey,CompletableFuture<Comparison>> inFlight = new ConcurrentHashMap<>();
  private final Semaphore comparisonCapacity = new Semaphore(24);

  EligibilityService(InsurancePolicies policies, InsuranceSnapshots snapshots, InsuranceProviderRegistry adapters,
      PlatformTransactionManager manager,MeterRegistry metrics,
      @Value("${healthbridge.insurance.validity:PT15M}") Duration validity,
      @Value("${healthbridge.insurance.overall-deadline:PT2S}") Duration deadline) {
    if (validity.toMillis()<1 || deadline.toMillis()<1) throw new IllegalArgumentException("Invalid insurance durations");
    this.policies = policies;
    this.snapshots = snapshots;
    this.adapters = adapters;
    this.validity = validity;
    this.deadline = deadline;
    this.metrics = metrics;
    read = new TransactionTemplate(manager);
    read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    read.setReadOnly(true);
    write = new TransactionTemplate(manager);
  }

  Comparison compare(UUID patient, CheckInput request) {
    var key = new RequestKey(patient,request.affiliationId(),request.hospitalId(),request.mode());
    var response = new CompletableFuture<Comparison>();
    var existing = inFlight.putIfAbsent(key,response);
    if (existing != null) {
      try { return existing.join(); }
      catch (CompletionException e) {
        if (e.getCause() instanceof RuntimeException runtime) throw runtime;
        throw e;
      }
    }
    boolean acquired = comparisonCapacity.tryAcquire();
    try {
      if (!acquired) throw InsuranceErrors.conflict("Insurance verification is busy. You can retry or continue as self-pay.");
      var result = run(patient,request);
      response.complete(result);
      return result;
    } catch (RuntimeException e) {
      response.completeExceptionally(e);
      throw e;
    } finally {
      if (acquired) comparisonCapacity.release();
      inFlight.remove(key,response);
    }
  }

  private Comparison run(UUID patient, CheckInput request) {
    var prepared = read.execute(tx -> prepare(patient,request));
    var end = System.nanoTime() + deadline.toNanos();
    var calls = prepared.tasks().stream().map(task -> invoke(task,end)).toList();
    CompletableFuture.allOf(calls.toArray(CompletableFuture[]::new)).join();
    return write.execute(tx -> {
      var results = new ArrayList<Check>();
      for (int index=0; index<prepared.tasks().size(); index++) {
        var task = prepared.tasks().get(index);
        if (task.cached()!=null) {
          results.add(task.cached());
        } else {
          var result = normalize(task.candidate(),prepared.context(),calls.get(index).join());
          results.add(snapshots.insert(patient,task.candidate(),prepared.context(),prepared.revision(),prepared.specialties(),result));
        }
      }
      return new Comparison(List.copyOf(results),recommend(results,now()),results.isEmpty(),true);
    });
  }

  private Prepared prepare(UUID patient, CheckInput request) {
    var context = snapshots.context(request);
    var time = now();
    var day = time.toLocalDate();
    long revision = snapshots.revision();
    var specialties = snapshots.specialtyVersion(context.doctorId());
    var tasks = policies.candidates(patient).stream().map(candidate -> {
      var cached = request.refresh() ? null :
          snapshots.reusable(patient,candidate,context,revision,specialties,time).orElse(null);
      var scenario = candidate.providerScenario()==Scenario.NORMAL ? candidate.scenario() : candidate.providerScenario();
      var input = cached!=null ? null : new ProviderInput(scenario,snapshots.network(candidate,context,day),
          snapshots.rule(candidate.policy().planId(),context,day),context.service());
      return new Task(candidate,cached,input);
    }).toList();
    return new Prepared(context,revision,specialties,tasks);
  }

  private CompletableFuture<Outcome> invoke(Task task, long end) {
    if (task.cached()!=null) return CompletableFuture.completedFuture(null);
    var adapter = adapters.find(task.candidate().policy().providerCode());
    if (!task.candidate().available() || adapter.isEmpty())
      return CompletableFuture.completedFuture(new Outcome(null,"PROVIDER_DISABLED"));
    var timeout = new Outcome(null,"VERIFICATION_DEADLINE");
    Timer.Sample timer=Timer.start(metrics);
    try {
      return CompletableFuture.supplyAsync(() -> {
        if (System.nanoTime()>=end) return timeout;
        try { return new Outcome(adapter.get().verify(task.input()),null); }
        catch (SimulatedTransport.Unavailable e) { return new Outcome(null,e.failure.code()); }
      },workers).completeOnTimeout(timeout,Math.max(0,end-System.nanoTime()),TimeUnit.NANOSECONDS)
          .whenComplete((outcome,error) -> {
            String status=error!=null || outcome==null ? "error" : outcome.failure()==null ? "success" :
                outcome.failure().contains("TIMEOUT") || outcome.failure().equals("VERIFICATION_DEADLINE") ? "timeout" : "error";
            timer.stop(metrics.timer("healthbridge.insurance.provider","outcome",status));
          });
    } catch (RejectedExecutionException e) {
      timer.stop(metrics.timer("healthbridge.insurance.provider","outcome","busy"));
      return CompletableFuture.completedFuture(new Outcome(null,"VERIFICATION_BUSY"));
    }
  }

  private Check normalize(Candidate candidate, Context context, Outcome outcome) {
    var received = outcome.result();
    var policy = candidate.policy();
    var validityStatus = received==null ? PolicyVerification.UNKNOWN : received.policy();
    var network = received==null ? Network.UNKNOWN : received.network();
    var authorization = Authorization.UNKNOWN;
    var eligibility = Eligibility.UNKNOWN;
    Estimate estimate = null;
    if (received!=null && (validityStatus!=PolicyVerification.VALID || network==Network.OUT_OF_NETWORK)) {
      eligibility = Eligibility.INELIGIBLE;
      authorization = Authorization.NOT_REQUIRED;
      if (context.fee()!=null) estimate = new Estimate(BigDecimal.ZERO.setScale(2),context.fee(),null);
    } else if (received!=null && context.fee()!=null && network==Network.IN_NETWORK) {
      var rule = received.rule();
      authorization = Authorization.NOT_REQUIRED;
      if (rule==null) {
        eligibility = Eligibility.INELIGIBLE;
        estimate = new Estimate(BigDecimal.ZERO.setScale(2),context.fee(),null);
      } else {
        estimate = adapters.require(policy.providerCode(),true).estimate(context.fee(),rule);
        if (estimate.covered().signum()==0) {
          eligibility = Eligibility.INELIGIBLE;
        } else if (rule.preauthorization()) {
          eligibility = Eligibility.PRE_AUTH_REQUIRED;
          authorization = Authorization.REQUIRED;
        } else {
          eligibility = estimate.patient().signum()==0 ? Eligibility.ELIGIBLE : Eligibility.PARTIALLY_COVERED;
        }
      }
    }
    var timestamp = now();
    var expiry = timestamp.plus(outcome.failure()==null ? validity : min(validity,Duration.ofSeconds(30)));
    var tomorrow = timestamp.toLocalDate().plusDays(1).atStartOfDay().atOffset(ZoneOffset.UTC);
    if (expiry.isAfter(tomorrow)) expiry = tomorrow;
    return new Check(UUID.randomUUID(),policy.id(),policy.providerId(),null,context.affiliationId(),context.doctorName(),
        context.hospitalName(),policy.providerName(),policy.planName(),policy.maskedPolicyNumber(),context.service(),
        context.mode(),context.fee(),eligibility,network,validityStatus,authorization,
        estimate==null ? null : estimate.covered(),estimate==null ? null : estimate.patient(),"INR",
        received==null ? null : received.reference(),timestamp,expiry,outcome.failure(),estimate==null ? null : estimate.breakdown());
  }

  static UUID recommend(List<Check> results, OffsetDateTime now) {
    var comparable = results.stream().filter(result -> result.expiresAt().isAfter(now)
        && result.policyVerificationStatus()==PolicyVerification.VALID && result.networkStatus()==Network.IN_NETWORK
        && result.estimatedPatientAmount()!=null && (result.eligibilityStatus()==Eligibility.ELIGIBLE
          || result.eligibilityStatus()==Eligibility.PARTIALLY_COVERED
          || result.preauthorizationStatus()==Authorization.APPROVED)).toList();
    if (comparable.size()<2) return null;
    return comparable.stream().min(Comparator.comparing(Check::estimatedPatientAmount)).orElseThrow().id();
  }

  static OffsetDateTime now() { return OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(java.time.temporal.ChronoUnit.MICROS); }

  private static Duration min(Duration first, Duration second) { return first.compareTo(second)<0 ? first : second; }

  @PreDestroy
  void close() { workers.shutdownNow(); }
}
