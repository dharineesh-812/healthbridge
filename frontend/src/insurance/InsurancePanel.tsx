import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useRef, useState } from "react";
import { api, message } from "../account/client";
import { money } from "../appointment/client";
import { EmptyState, ErrorState, LoadingState, StatusBadge, statusTone } from "../ui/primitives";
import { comparison, dateTime, disclaimer, insuranceGet, label, selectable,
  type Authorization, type Check, type Context, type Selection } from "./client";

const failureMessages: Record<string, string> = {
  PROVIDER_TIMEOUT: "The provider timed out.",
  PROVIDER_UNAVAILABLE: "The provider is temporarily unavailable.",
  PROVIDER_RATE_LIMITED: "The provider is limiting requests.",
  PROVIDER_DISABLED: "The provider is currently disabled.",
  MALFORMED_RESPONSE: "The provider returned a response that could not be verified.",
  VERIFICATION_DEADLINE: "Verification took longer than expected.",
  VERIFICATION_BUSY: "Verification is busy. Try again in a moment.",
};

export const estimate = (amount: number | null, currency: string) => amount == null ? "Unknown" : money(amount, currency);

export function CoverageFacts({ result, showExpiry = true }: { result: Check; showExpiry?: boolean }) {
  return <>
    <dl className="insurance-facts">
      <div><dt>Policy verification</dt><dd>{label(result.policyVerificationStatus)}</dd></div>
      <div><dt>Hospital network</dt><dd><StatusBadge tone={statusTone(result.networkStatus)}>{label(result.networkStatus)}</StatusBadge></dd></div>
      <div><dt>{result.serviceType === "HOSPITAL" ? "Preliminary status" : "Consultation coverage"}</dt>
        <dd><StatusBadge tone={statusTone(result.eligibilityStatus)}>{label(result.eligibilityStatus)}</StatusBadge></dd></div>
      {result.serviceType === "CONSULTATION" && <>
        <div><dt>Consultation fee</dt><dd>{estimate(result.consultationFee, result.currency)}</dd></div>
        <div><dt>Estimated insurer contribution</dt><dd>{estimate(result.estimatedCoveredAmount, result.currency)}</dd></div>
        <div><dt>Estimated patient expense</dt><dd>{estimate(result.estimatedPatientAmount, result.currency)}</dd></div>
        <div><dt>Preauthorization</dt><dd>{label(result.preauthorizationStatus)}</dd></div>
      </>}
      <div><dt>Verified</dt><dd>{dateTime(result.checkedAt)}</dd></div>
      {showExpiry && <div><dt>Expires</dt><dd>{dateTime(result.expiresAt)}</dd></div>}
    </dl>
    {result.failureCode && <p role="status">{failureMessages[result.failureCode] ?? "The provider could not verify this policy."}</p>}
    {result.breakdown && <details>
      <summary>View estimate breakdown</summary>
      <p>{result.breakdown.calculation}</p>
      <p>Coverage {result.breakdown.coveragePercentage}% · Deductible {money(result.breakdown.deductibleAmount, result.currency)}
        {" · "}Co-payment {result.breakdown.copaymentPercentage}%</p>
      <p>Coverage limit {money(result.breakdown.maximumCoverageAmount, result.currency)}
        {" · "}Remaining benefit {money(result.breakdown.remainingBenefit, result.currency)}</p>
    </details>}
  </>;
}

function RequestAuthorization({ result, onUpdate }: { result: Check; onUpdate: (check: Check) => void }) {
  const key = useRef<string | undefined>(undefined);
  const request = useMutation({
    mutationFn: async () => (await api.post<Authorization>("/insurance/preauthorizations",
      { eligibilityCheckId: result.id }, { headers: { "Idempotency-Key": key.current ??= crypto.randomUUID() } })).data,
    onSuccess: data => onUpdate({ ...result, preauthorizationStatus: data.status }),
  });
  const pending = result.preauthorizationStatus === "REQUESTED";
  const update = useQuery({
    queryKey: ["insurance", "authorize", result.id], enabled: pending,
    queryFn: ({ signal }) => insuranceGet<Check>("eligibility/" + result.id, signal),
    refetchInterval: query => query.state.data?.preauthorizationStatus === "REQUESTED" ? 3000 : false,
    staleTime: 1000,
  });
  useEffect(() => {
    if (pending && update.data && !["REQUIRED", "REQUESTED"].includes(update.data.preauthorizationStatus)) onUpdate(update.data);
  }, [pending, update.data, onUpdate]);
  return <>
    {result.preauthorizationStatus === "REQUIRED" && <>
      <p>Estimated coverage depends on simulated preauthorization.</p>
      <button type="button" disabled={request.isPending} onClick={() => request.mutate()}>Request preauthorization</button>
    </>}
    {pending && <p role="status">Waiting for simulated preauthorization.</p>}
    {(request.isError || update.isError) && <p role="alert">{message(request.error ?? update.error)}</p>}
  </>;
}

export function InsurancePanel({ context, selection, onSelect, onEstimate }: {
  context: Context; selection?: Selection; onSelect?: (selection?: Selection) => void;
  onEstimate?: (check?: Check) => void;
}) {
  const client = useQueryClient();
  const key = ["insurance", "comparison", context] as const;
  const results = useQuery({
    queryKey: key,
    queryFn: ({ signal }) => comparison(context, false, signal),
    staleTime: 60_000,
    refetchOnWindowFocus: false,
    retry: false,
  });
  const refresh = useMutation({
    mutationFn: async () => {
      await client.cancelQueries({ queryKey: key, exact: true });
      return comparison(context, true);
    },
    onMutate: () => { onSelect?.(); onEstimate?.(); },
    onSuccess: data => client.setQueryData(key, data),
  });
  const [now, setNow] = useState(Date.now);
  useEffect(() => {
    const timer = window.setInterval(() => setNow(Date.now()), 2000);
    return () => window.clearInterval(timer);
  }, []);
  const choices = results.data?.results ?? [];
  const selected = choices.find(result => result.id === selection?.eligibilityCheckId);
  const comparable = choices.filter(result => selectable(result, now) && result.estimatedPatientAmount != null);
  const cheapest = comparable.length > 1
    ? comparable.reduce((best, result) => result.estimatedPatientAmount! < best.estimatedPatientAmount! ? result : best)
    : undefined;

  return <section aria-label="Insurance eligibility" className="insurance-panel">
    <h2>Insurance eligibility</h2>
    <p className="insurance-disclaimer">{disclaimer}</p>
    {"hospitalId" in context && <p>This preliminary check covers policy validity and hospital network participation. Choose a consultation to get a coverage estimate.</p>}
    {(results.isPending || refresh.isPending) && <LoadingState label="Checking insurance eligibility…" />}
    {(results.isError || refresh.isError) && <ErrorState message={message(refresh.error ?? results.error)} />}
    {results.data?.noPolicy && <EmptyState title="No registered policies" detail="You can continue as self-pay."
      action={<a href="/insurance">Manage your insurance</a>} />}
    <div className="insurance-grid">
      {choices.map(result => {
        const expired = new Date(result.expiresAt).getTime() <= now;
        return <article key={result.id} className="insurance-card">
          <h3>{result.providerName}</h3>
          <p>{result.planName} · {result.maskedPolicyNumber}</p>
          {cheapest?.id === result.id && <p><strong>Lowest estimated patient expense</strong></p>}
          {expired && <p role="status">Verification expired. Refresh eligibility for a current estimate.</p>}
          <CoverageFacts result={result} />
          {!expired && ["REQUIRED", "REQUESTED"].includes(result.preauthorizationStatus) &&
            <RequestAuthorization result={result} onUpdate={next => client.setQueryData(key, {
              ...results.data!, results: choices.map(item => item.id === next.id ? next : item),
            })} />}
          {onSelect && selectable(result, now) && <button type="button" aria-pressed={selected?.id === result.id}
            disabled={refresh.isPending} onClick={() => {
              onSelect({ policyId: result.policyId, eligibilityCheckId: result.id }); onEstimate?.(result);
            }}>
            {selected?.id === result.id ? "Insurance selected" : "Select insurance"}
          </button>}
        </article>;
      })}
    </div>
    <div className="appointment-actions">
      <button type="button" disabled={results.isFetching || refresh.isPending} onClick={() => refresh.mutate()}>Refresh eligibility</button>
      {onSelect && <button type="button" aria-pressed={!selection} onClick={() => { onSelect(); onEstimate?.(); }}>Continue as self-pay</button>}
    </div>
  </section>;
}
