import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState, type FormEvent } from "react";
import { api, message } from "../account/client";
import { dateTime, label, type Page } from "./client";

type Row = Record<string, string | number | boolean | null>;
type Resource = "providers" | "plans" | "networks" | "coverage-rules";
type Option = { value: string; title: string };
type Field = {
  name: string; column: string; title: string; kind?: "date" | "number" | "boolean" | "text";
  choices?: Option[] | "providers" | "plans" | "hospitals" | "specializations"; optional?: boolean; initial?: string;
  locked?: boolean; max?: number;
};
type Statistics = { providers: Row[]; failures: Row[]; latestResults: Row[]; pendingPreauthorizations: number };

const options = (...choices: string[]): Option[] => choices.map(value => ({ value, title: label(value) }));
const fields: Record<Resource, Field[]> = {
  providers: [
    { name: "code", column: "provider_code", title: "Adapter code", locked: true, max: 32 },
    { name: "name", column: "provider_name", title: "Provider name", max: 120 },
    { name: "description", column: "description", title: "Description", optional: true, max: 500 },
    { name: "simulation", column: "simulation", title: "Simulated availability",
      choices: options("NORMAL", "TIMEOUT", "UNAVAILABLE", "MALFORMED", "RATE_LIMITED") },
    { name: "active", column: "active", title: "Active", kind: "boolean", initial: "false" },
  ],
  plans: [
    { name: "providerId", column: "provider_id", title: "Provider", choices: "providers", locked: true },
    { name: "code", column: "plan_code", title: "Plan code", max: 32 },
    { name: "name", column: "plan_name", title: "Plan name", max: 120 },
    { name: "description", column: "description", title: "Description", optional: true, max: 500 },
    { name: "coverageType", column: "coverage_type", title: "Simulated preauthorization outcome",
      choices: options("STANDARD", "PREAUTH_APPROVE", "PREAUTH_REJECT", "PREAUTH_EXPIRE") },
    { name: "active", column: "active", title: "Active", kind: "boolean", initial: "true" },
  ],
  networks: [
    { name: "providerId", column: "provider_id", title: "Provider", choices: "providers" },
    { name: "planId", column: "plan_id", title: "Plan override", choices: "plans", optional: true },
    { name: "hospitalId", column: "hospital_id", title: "Hospital", choices: "hospitals" },
    { name: "reference", column: "provider_hospital_reference", title: "Simulated hospital reference", max: 80 },
    { name: "status", column: "network_status", title: "Network status", choices: options("IN_NETWORK", "OUT_OF_NETWORK") },
    { name: "effectiveFrom", column: "effective_from", title: "Effective from", kind: "date" },
    { name: "effectiveUntil", column: "effective_until", title: "Effective through", kind: "date", optional: true },
  ],
  "coverage-rules": [
    { name: "planId", column: "plan_id", title: "Plan", choices: "plans" },
    { name: "specializationId", column: "specialization_id", title: "Specialization", choices: "specializations", optional: true },
    { name: "mode", column: "consultation_mode", title: "Consultation mode", choices: options("BOTH", "IN_PERSON", "VIDEO") },
    { name: "percentage", column: "coverage_percentage", title: "Coverage percentage", kind: "number", max: 100, initial: "80" },
    { name: "deductible", column: "deductible_amount", title: "Deductible (INR)", kind: "number", initial: "0" },
    { name: "copayment", column: "copayment_percentage", title: "Co-payment percentage", kind: "number", max: 100, initial: "0" },
    { name: "maximum", column: "maximum_coverage_amount", title: "Coverage limit (INR)", kind: "number", initial: "1000" },
    { name: "remaining", column: "remaining_benefit", title: "Remaining benefit (INR)", kind: "number", initial: "1000" },
    { name: "preauthorization", column: "preauthorization_required", title: "Require preauthorization", kind: "boolean" },
    { name: "effectiveFrom", column: "effective_from", title: "Effective from", kind: "date" },
    { name: "effectiveUntil", column: "effective_until", title: "Effective through", kind: "date", optional: true },
    { name: "active", column: "active", title: "Active", kind: "boolean", initial: "true" },
  ],
};
const titles: Record<Resource, string> = {
  providers: "Providers", plans: "Plans", networks: "Hospital networks", "coverage-rules": "Coverage rules",
};
const adminRoot = "/admin/insurance/";
const list = async (resource: Resource, signal?: AbortSignal, page = 0, size = 20) =>
  (await api.get<Page<Row>>(adminRoot + resource, { signal, params: { page, size } })).data;
const catalogOptions = (rows: Row[] | undefined, display: string): Option[] =>
  (rows ?? []).map(row => ({ value: String(row.id), title: String(row[display] ?? row.id) }));

function ConfigurationForm({ type, row, catalogs, onSaved }: {
  type: Resource; row?: Row; catalogs: Record<"providers" | "plans" | "hospitals" | "specializations", Option[]>;
  onSaved: () => void;
}) {
  const action = useMutation({
    mutationFn: (body: Record<string, unknown>) => row?.id
      ? api.put(adminRoot + type + "/" + row.id, body) : api.post(adminRoot + type, body),
    onSuccess: onSaved,
  });
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    const body = Object.fromEntries(fields[type].map(field => {
      const value = field.locked && row ? row[field.column] : form.get(field.name);
      if (field.kind === "boolean") return [field.name, form.has(field.name)];
      if (field.kind === "number") return [field.name, Number(value)];
      if (value === "" && field.optional && (field.kind === "date" || field.choices)) return [field.name, null];
      return [field.name, value];
    }));
    action.mutate(body);
  }

  return <form onSubmit={submit} aria-label={row ? "Edit insurance configuration" : "Add insurance configuration"}>
    {fields[type].map(field => {
      const value = String(row?.[field.column] ?? field.initial ?? "");
      const choices = typeof field.choices === "string" ? catalogs[field.choices] : field.choices;
      return <label key={field.name} className={field.kind === "boolean" ? "insurance-checkbox" : undefined}>
        {field.kind === "boolean" ? <><input type="checkbox" name={field.name} defaultChecked={value === "true"} /> {field.title}</> :
          <>{field.title}
            {choices ? <select name={field.name} defaultValue={value} required={!field.optional} disabled={field.locked && !!row}>
              <option value="">{field.optional ? "Any" : "Select"}</option>
              {value && !choices.some(choice => choice.value === value) && <option value={value}>{value}</option>}
              {choices.map(option => <option key={option.value} value={option.value}>{option.title}</option>)}
            </select> : <input type={field.kind ?? "text"} name={field.name} defaultValue={value}
              required={!field.optional} readOnly={field.locked && !!row} maxLength={field.kind === "number" ? undefined : field.max}
              min={field.kind === "number" ? 0 : undefined} max={field.kind === "number" ? field.max : undefined}
              step={field.kind === "number" ? ".01" : undefined} />}
          </>}
      </label>;
    })}
    {action.isError && <p role="alert">{message(action.error)}</p>}
    <button disabled={action.isPending}>{action.isPending ? "Saving…" : "Save configuration"}</button>
  </form>;
}

export function AdminInsurance() {
  const [resource, setResource] = useState<Resource>("providers");
  const [page, setPage] = useState(0);
  const [editing, setEditing] = useState<Row>();
  const [notice, setNotice] = useState("");
  const client = useQueryClient();
  const results = useQuery({
    queryKey: ["insurance", "admin", resource, page],
    queryFn: ({ signal }) => list(resource, signal, page),
  });
  const statistics = useQuery({
    queryKey: ["insurance", "admin", "statistics"],
    queryFn: async ({ signal }) => (await api.get<Statistics>(adminRoot + "statistics", { signal })).data,
    refetchInterval: 30_000,
  });
  const catalog = useQuery({
    queryKey: ["insurance", "admin", "options"], enabled: editing !== undefined,
    queryFn: async ({ signal }) => {
      const [providers, plans, hospitals, specializations] = await Promise.all([
        list("providers", signal, 0, 100), list("plans", signal, 0, 100),
        api.get<Row[]>("/admin/discovery/hospitals", { signal }),
        api.get<Row[]>("/admin/discovery/specializations", { signal }),
      ]);
      return {
        providers: catalogOptions(providers.items, "provider_name"),
        plans: plans.items.map(plan => ({
          value: String(plan.id),
          title: String(plan.plan_name) + " · " + (providers.items.find(provider => provider.id === plan.provider_id)?.provider_name ?? plan.provider_id),
        })),
        hospitals: catalogOptions(hospitals.data, "name"),
        specializations: catalogOptions(specializations.data, "name"),
      };
    },
  });
  const saved = () => {
    setNotice("Insurance configuration saved.");
    setEditing(undefined);
    void client.invalidateQueries({ queryKey: ["insurance", "admin"] });
  };
  const activate = useMutation({
    mutationFn: (row: Row) => api.patch(adminRoot + "providers/" + row.id + "/status", { active: !row.active }),
    onSuccess: saved,
  });
  return <section>
    <h1>Insurance administration</h1>
    <h2>Verification activity</h2>
    {statistics.isPending && <p role="status">Loading insurance statistics…</p>}
    {statistics.isError && <p role="alert">{message(statistics.error)}</p>}
    {statistics.data && <>
      <p>Pending simulated preauthorizations {statistics.data.pendingPreauthorizations}</p>
      <div className="insurance-grid">{statistics.data.providers.map(provider => {
        const latest = statistics.data.latestResults.find(result => result.provider_id === provider.id);
        return <article key={String(provider.id)} className="insurance-card">
          <h3>{provider.provider_name}</h3>
          <p>{provider.active ? "Active" : "Inactive"} · {label(String(provider.simulation))} simulation</p>
          <p>{provider.checks} checks · {provider.successful} successful responses · {provider.failed} failures</p>
          {latest && <p>Latest check {dateTime(String(latest.checked_at))} · {latest.failure_code ? label(String(latest.failure_code)) : "Provider responded"}</p>}
          {statistics.data.failures.filter(item => item.provider_id === provider.id).map(item =>
            <p key={String(item.failure_code)}>{label(String(item.failure_code))} · {item.checks}</p>)}
        </article>;
      })}</div>
    </>}
    <h2>Simulated insurance configuration</h2>
    <label>Manage
      <select aria-label="Manage" value={resource} onChange={event => {
        setResource(event.target.value as Resource); setEditing(undefined); setPage(0); setNotice("");
      }}>
        {Object.entries(titles).map(([key, title]) => <option value={key} key={key}>{title}</option>)}
      </select>
    </label>
    <button type="button" onClick={() => { setNotice(""); setEditing({}); }}>Add configuration</button>
    {notice && <p role="status">{notice}</p>}
    {results.isPending && <p role="status">Loading configuration…</p>}
    {(results.isError || activate.isError) && <p role="alert">{message(results.error ?? activate.error)}</p>}
    {editing && <article>
      <h3>{editing.id ? "Edit configuration" : "Add configuration"}</h3>
      {catalog.isPending && <p role="status">Loading options…</p>}
      {catalog.isError && <p role="alert">{message(catalog.error)}</p>}
      {catalog.data && <ConfigurationForm key={resource + String(editing.id)} type={resource} row={editing.id ? editing : undefined}
        catalogs={catalog.data} onSaved={saved} />}
      <button onClick={() => setEditing(undefined)}>Close form</button>
    </article>}
    {results.data?.items.length === 0 && <p>No configuration on this page.</p>}
    <div className="insurance-grid">{results.data?.items.map(row => <article key={String(row.id)} className="insurance-card">
      <h3>{row.provider_name || row.plan_name || row.provider_hospital_reference || label(String(row.consultation_mode)) + " consultation"}</h3>
      <dl className="insurance-facts">{fields[resource].filter(field => row[field.column] != null).map(field => {
        const value = row[field.column];
        const related = typeof field.choices === "string" ? catalog.data?.[field.choices].find(option => option.value === value) : undefined;
        return <div key={field.name}><dt>{field.title}</dt><dd>{related?.title ?? (typeof value === "boolean" ? (value ? "Yes" : "No") : value)}</dd></div>;
      })}</dl>
      <div className="appointment-actions">
        <button type="button" onClick={() => { setNotice(""); setEditing(row); }}>Edit configuration</button>
        {resource === "providers" && <button disabled={activate.isPending} onClick={() => activate.mutate(row)}>
          {row.active ? "Deactivate provider" : "Activate provider"}
        </button>}
      </div>
    </article>)}</div>
    <div className="appointment-actions">
      <button disabled={!page} onClick={() => setPage(page - 1)}>Previous page</button>
      <button disabled={!results.data?.hasNext} onClick={() => setPage(page + 1)}>Next page</button>
    </div>
  </section>;
}
