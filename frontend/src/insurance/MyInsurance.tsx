import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState, type FormEvent } from "react";
import { Search, ShieldCheck } from "lucide-react";
import { Button, ConfirmationDialog, Dialog, EmptyState, ErrorState, LoadingState, PageHeader, Pagination as SharedPagination,
  StatusBadge, SuccessToast, statusTone } from "../ui/primitives";
import { api, message } from "../account/client";
import { CoverageFacts } from "./InsurancePanel";
import { dateTime, disclaimer, insuranceGet, label,
  type Authorization, type Check, type Page, type Plan, type Policy, type Provider } from "./client";

const examples: Record<string, string> = {
  CARESHIELD: "CS-OK-EXAMPLE01", MEDISECURE: "MS-OK-EXAMPLE01", HEALTHGUARD: "HG-OK-EXAMPLE01",
};

function PolicyForm({ current, onSaved }: { current?: Policy; onSaved: () => void }) {
  const [provider, setProvider] = useState("");
  const [plan, setPlan] = useState("");
  const providers = useQuery({
    queryKey: ["insurance", "providers"], enabled: !current,
    queryFn: ({ signal }) => insuranceGet<Provider[]>("providers", signal),
  });
  const plans = useQuery({
    queryKey: ["insurance", "plans", provider], enabled: !!provider && !current,
    queryFn: ({ signal }) => insuranceGet<Plan[]>("providers/" + provider + "/plans", signal),
  });
  const example = examples[providers.data?.find(item => item.id === provider)?.code ?? ""];
  const save = useMutation({
    mutationFn: async (data: FormData) => {
      const body = Object.fromEntries(data);
      return current ? api.put("/insurance/policies/" + current.id, body) :
        api.post("/insurance/policies", { ...body, providerId: provider, planId: plan, primaryPolicy: data.has("primaryPolicy") });
    },
    onSuccess: onSaved,
  });
  const submit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    save.mutate(new FormData(event.currentTarget));
  };
  return <form onSubmit={submit} aria-label={current ? "Edit policy" : "Add insurance policy"}>
    {!current && <>
      <label>Insurance provider
        <select aria-label="Insurance provider" value={provider} onChange={event => { setProvider(event.target.value); setPlan(""); }} required>
          <option value="">Choose a provider</option>
          {providers.data?.map(item => <option value={item.id} key={item.id}>{item.name}</option>)}
        </select>
      </label>
      <label>Plan
        <select aria-label="Plan" value={plan} onChange={event => setPlan(event.target.value)} required disabled={!provider || plans.isFetching}>
          <option value="">Choose a plan</option>
          {plans.data?.map(item => <option value={item.id} key={item.id}>{item.name}</option>)}
        </select>
      </label>
      {providers.isPending && <p role="status">Loading insurers…</p>}
      {provider && plans.isFetching && <p role="status">Loading plans…</p>}
      {provider && plans.data?.length === 0 && <p>No active plans for this provider.</p>}
      {(providers.isError || plans.isError) && <p role="alert">{message(providers.error ?? plans.error)}</p>}
      <label>Synthetic policy number
        <input name="policyNumber" autoComplete="off" spellCheck={false} placeholder={example} maxLength={45} required />
      </label>
      {example && <p>Example format <code>{example}</code>. Use synthetic details only.</p>}
    </>}
    <label>Policyholder name <input name="policyholderName" defaultValue={current?.policyholderName} maxLength={120} required /></label>
    <label>Relationship to policyholder
      <select name="relationship" defaultValue={current?.relationship ?? "SELF"}>
        {["SELF", "SPOUSE", "CHILD", "PARENT", "OTHER"].map(item => <option value={item} key={item}>{label(item)}</option>)}
      </select>
    </label>
    <label>Declared start date <input name="validFrom" type="date" defaultValue={current?.validFrom} required /></label>
    <label>Declared end date <input name="validUntil" type="date" defaultValue={current?.validUntil} required /></label>
    {!current && <label className="insurance-checkbox"><input name="primaryPolicy" type="checkbox" /> Set as primary policy</label>}
    {save.isError && <p role="alert">{message(save.error)}</p>}
    <button disabled={save.isPending || (!current && (!provider || !plan))}>{save.isPending ? "Saving…" : "Save policy"}</button>
  </form>;
}

export function MyInsurance() {
  const [editing, setEditing] = useState<Policy | "new">();
  const [notice, setNotice] = useState("");
  const [page, setPage] = useState(0);
  const [deactivate, setDeactivate] = useState<Policy>();
  const client = useQueryClient();
  const policies = useQuery({
    queryKey: ["insurance", "policies", page],
    queryFn: ({ signal }) => insuranceGet<Page<Policy>>("policies/me", signal, { page }),
  });
  function saved(text: string) {
    setNotice(text);
    setEditing(undefined);
    void client.invalidateQueries({ queryKey: ["insurance"] });
  }
  const manage = useMutation({
    mutationFn: ({ id, action }: { id: string; action: "primary" | "deactivate" }) => api.patch("/insurance/policies/" + id + "/" + action),
    onSuccess: (_, input) => saved(input.action === "primary" ? "Primary policy updated." : "Policy deactivated."),
  });
  return <section>
    <PageHeader title="My insurance" description="Manage your registered policies and review eligibility checks." actions={
      <div className="page-actions"><a className="button button-outline" href="/insurance/history">Insurance history</a>
        <Button variant="primary" onClick={() => { setNotice(""); setEditing("new"); }}>Add insurance policy</Button></div>} />
    <p className="insurance-disclaimer">{disclaimer}</p>
    <SuccessToast text={notice} />
    {policies.isPending && <LoadingState label="Loading policies…" />}
    {(policies.isError || manage.isError) && <ErrorState message={message(policies.error ?? manage.error)} />}
    {editing && <Dialog title={editing === "new" ? "Add insurance policy" : "Edit insurance policy"} close={() => setEditing(undefined)}>
      <PolicyForm key={editing === "new" ? editing : editing.id} current={editing === "new" ? undefined : editing}
        onSaved={() => { if (editing === "new") setPage(0); saved("Policy saved."); }} />
    </Dialog>}
    {deactivate && <ConfirmationDialog title="Deactivate this policy?" description="The policy will be unavailable for new estimates. Past appointment and verification history remains available."
      action="Confirm deactivation" danger onClose={() => setDeactivate(undefined)} onConfirm={() => {
        manage.mutate({ id: deactivate.id, action: "deactivate" }); setDeactivate(undefined);
      }} />}
    {policies.data?.items.length === 0 && <EmptyState icon={ShieldCheck} title="No insurance policies on this page"
      detail="Add a simulated policy to compare coverage when booking." />}
    <div className="insurance-grid">{policies.data?.items.map(policy => <article key={policy.id} className="insurance-card">
      <h2>{policy.providerName}</h2>
      <p>{policy.planName} · {policy.maskedPolicyNumber}</p>
      {policy.primaryPolicy && <StatusBadge tone="info">Primary policy</StatusBadge>}
      <p>{policy.policyholderName} · {label(policy.relationship)}</p>
      <p>Declared validity {policy.validFrom} to {policy.validUntil}</p>
      <p><StatusBadge tone={statusTone(policy.policyStatus)}>{policy.policyStatus === "INACTIVE" ? "Inactive" : "Registered"}</StatusBadge>
        {" · Latest verification "}{label(policy.policyVerificationStatus)}</p>
      {policy.policyStatus !== "INACTIVE" && <div className="appointment-actions">
        <button type="button" onClick={() => setEditing(policy)}>Edit policy</button>
        {!policy.primaryPolicy && <button type="button" disabled={manage.isPending}
          onClick={() => manage.mutate({ id: policy.id, action: "primary" })}>Set primary</button>}
        <button type="button" disabled={manage.isPending}
          onClick={() => setDeactivate(policy)}>Deactivate policy</button>
      </div>}
    </article>)}</div>
    <Pagination page={page} hasNext={policies.data?.hasNext} onPage={setPage} />
  </section>;
}

export function Pagination({ page, hasNext, onPage }: { page: number; hasNext?: boolean; onPage: (page: number) => void }) {
  return <SharedPagination page={page} next={hasNext} onPage={onPage} />;
}

export function InsuranceHistory() {
  const [page, setPage] = useState(0);
  const [search, setSearch] = useState("");
  const [authPage, setAuthPage] = useState(0);
  const history = useQuery({
    queryKey: ["insurance", "history", page, search],
    queryFn: ({ signal }) => insuranceGet<Page<Check>>("eligibility/me", signal, { page, size: 10, search }),
  });
  const requests = useQuery({
    queryKey: ["insurance", "preauthorizations", authPage],
    queryFn: ({ signal }) => insuranceGet<Page<Authorization>>("preauthorizations/me", signal, { page: authPage, size: 10 }),
  });
  return <section>
    <PageHeader title="Insurance history" description="Review previous eligibility checks and simulated preauthorization requests."
      actions={<a href="/insurance" className="button button-outline">Back to my insurance</a>} />
    <p className="insurance-disclaimer">{disclaimer}</p>
    <h2>Eligibility checks</h2>
    <form className="history-search" onSubmit={event => {
      event.preventDefault(); setSearch(String(new FormData(event.currentTarget).get("search") ?? "").trim()); setPage(0);
    }}>
      <label><span>Search eligibility history</span><input name="search" type="search" maxLength={120} placeholder="Doctor, hospital, insurer, or plan" /></label>
      <Button type="submit"><Search size={16} aria-hidden="true" /> Search</Button>
    </form>
    {history.isPending && <p role="status">Loading verification history…</p>}
    {history.isError && <p role="alert">{message(history.error)}</p>}
    {history.data?.items.length === 0 && <EmptyState title={search ? "No matching eligibility checks" : "No eligibility checks on this page"} />}
    <div className="insurance-grid">{history.data?.items.map(result => <article key={result.id} className="insurance-card">
      <h3>{result.doctorName ? result.doctorName + " · " : ""}{result.hospitalName}</h3>
      <p>{result.providerName} · {result.planName} · {result.maskedPolicyNumber}</p>
      <CoverageFacts result={result} />
      {result.appointmentId && <a href={"/appointments/" + result.appointmentId}>View appointment</a>}
    </article>)}</div>
    <Pagination page={page} hasNext={history.data?.hasNext} onPage={setPage} />
    <h2>Simulated preauthorization requests</h2>
    {requests.isPending && <p role="status">Loading preauthorization requests…</p>}
    {requests.isError && <p role="alert">{message(requests.error)}</p>}
    {requests.data?.items.length === 0 && <p>No preauthorization requests on this page.</p>}
    {requests.data?.items.map(request => <article key={request.id}>
      <p>{label(request.status)} · {dateTime(request.requestedAt)}</p><p>{request.providerReference}</p>
      {request.appointmentId && <a href={"/appointments/" + request.appointmentId}>View appointment</a>}
    </article>)}
    <Pagination page={authPage} hasNext={requests.data?.hasNext} onPage={setAuthPage} />
  </section>;
}
