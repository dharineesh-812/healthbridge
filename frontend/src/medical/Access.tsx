import { useState, type FormEvent } from "react";
import { api, message } from "../account/client";
import { ConfirmationDialog, EmptyState, PageHeader, Pagination, StatusBadge, statusTone } from "../ui/primitives";
import { dateTime, label, root, scopeLabel, useMedicalAction, useMedicalQuery, type Audit, type Grant, type Page, type Request, type Scope } from "./client";

export function Pages({ page, next, onPage }: { page: number; next?: boolean; onPage: (page: number) => void }) {
  return <Pagination page={page} next={next} onPage={onPage} />;
}

export function AuditHistory({ recordId }: { recordId?: string }) {
  const [page, setPage] = useState(0);
  const path = root + (recordId ? "/" + recordId + "/access-history" : "/access-history/me");
  const history = useMedicalQuery<Page<Audit>>(path, { page, size: 10 });
  return <section>
    <h2>Access history</h2>
    {history.isPending && <p role="status">Loading access history…</p>}
    {history.isError && <p role="alert">{message(history.error)}</p>}
    {history.data?.items.length === 0 && <p>There are no access events on this page.</p>}
    <div className="medical-list">{history.data?.items.map(event => <article className="medical-card" key={event.id}>
      <strong>{label(event.type)}</strong>
      <p>{event.actorName ?? "System"} · {label(event.outcome)} · {dateTime(event.occurredAt)}</p>
      {!recordId && event.recordId && <a href={"/medical-records/" + event.recordId}>View record</a>}
    </article>)}</div>
    <Pages page={page} next={history.data?.hasNext} onPage={setPage} />
  </section>;
}

function RequestDecision({ item, durations }: { item: Request; durations: number[] }) {
  const [notice, setNotice] = useState("");
  type Decision = { action: "approve"; days: number; scope: Scope } | { action: "reject"; days?: undefined; scope?: undefined };
  const [queued, setQueued] = useState<Decision>();
  const decision = useMedicalAction(async ({ action, days, scope }: Decision) =>
    (await api.post(root + "/access-requests/" + item.id + "/" + action,
      action === "approve" ? { durationDays: days, scope } : undefined)).data,
  () => setNotice("Access decision saved."));
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const fields = new FormData(event.currentTarget);
    setQueued({ action: "approve", days: Number(fields.get("duration")), scope: fields.get("scope") as Scope });
  }
  return <article className="medical-card">
    <h3>{item.recordTitle ?? "Medical record"}</h3>
    <p>{item.doctorName} · {item.hospitalName} · {dateTime(item.requestedAt)}</p>
    <p>{item.purpose}</p>
    <p>{scopeLabel(item.scope)} · <StatusBadge tone={statusTone(item.status)}>{label(item.status)}</StatusBadge></p>
    <p><a href={"/medical-records/" + item.recordId}>Review requested record</a>{" · "}
      <a href={"/appointments/" + item.appointmentId}>View appointment</a></p>
    {item.status === "PENDING" && <form onSubmit={submit} aria-label={"Decide access to " + item.recordTitle}>
      <label>Access duration
        <select name="duration" aria-label="Access duration" required defaultValue={durations[0]}>
          {durations.map(days => <option key={days} value={days}>{days === 1 ? "24 hours" : days + " days"}</option>)}
        </select>
      </label>
      <label>Access scope
        <select name="scope" aria-label="Access scope" defaultValue={item.scope}>
          <option value="READ">{scopeLabel("READ")}</option>
          {item.scope === "DOWNLOAD" && <option value="DOWNLOAD">{scopeLabel("DOWNLOAD")}</option>}
        </select>
      </label>
      <div className="appointment-actions">
        <button disabled={!durations.length || decision.isPending}>Approve access</button>
        <button type="button" disabled={decision.isPending} onClick={() => setQueued({ action: "reject" })}>Reject access</button>
      </div>
    </form>}
    {queued && <ConfirmationDialog title={queued.action === "approve" ? "Share this record?" : "Reject this request?"}
      description={queued.action === "approve" ? `${item.doctorName} will have access to this version for ${queued.days === 1 ? "24 hours" : queued.days + " days"}. ${scopeLabel(queued.scope)}.` :
        `${item.doctorName} will be notified that the request was declined. This request will not grant access.`}
      action={queued.action === "approve" ? "Confirm access" : "Confirm rejection"} onClose={() => setQueued(undefined)}
      onConfirm={() => { decision.mutate(queued); setQueued(undefined); }} />}
    {decision.isError && <p role="alert">{message(decision.error)}</p>}
    {notice && <p role="status">{notice}</p>}
  </article>;
}

export function RecordAccess() {
  const [requestPage, setRequestPage] = useState(0);
  const [grantPage, setGrantPage] = useState(0);
  const [revoking, setRevoking] = useState<Grant>();
  const requests = useMedicalQuery<Page<Request>>(root + "/access-requests/me", { page: requestPage, size: 10 });
  const grants = useMedicalQuery<Page<Grant>>(root + "/access-grants/me", { page: grantPage, size: 10 });
  const durations = useMedicalQuery<number[]>(root + "/access-grants/durations");
  const revoke = useMedicalAction(async (id: string) => (await api.post(root + "/access-grants/" + id + "/revoke")).data);
  return <section>
    <PageHeader title="Record access" description="Review requests and control who can access your medical records."
      actions={<a href="/medical-records" className="button button-outline">Back to medical records</a>} />
    <p>Revocation prevents future access in HealthBridge. A recipient may still have copies they already downloaded.</p>
    <h2>Access requests</h2>
    {(requests.isPending || durations.isPending) && <p role="status">Loading requests…</p>}
    {(requests.isError || durations.isError) && <p role="alert">{message(requests.error ?? durations.error)}</p>}
    {requests.data?.items.length === 0 && <EmptyState title="No requests on this page" detail="Requests from your doctors will appear here." />}
    <div className="medical-grid">{requests.data?.items.map(item => <RequestDecision key={item.id} item={item} durations={durations.data ?? []} />)}</div>
    <Pages page={requestPage} next={requests.data?.hasNext} onPage={setRequestPage} />
    <h2>Access grants</h2>
    {grants.isPending && <p role="status">Loading access grants…</p>}
    {(grants.isError || revoke.isError) && <p role="alert">{message(grants.error ?? revoke.error)}</p>}
    {revoke.isSuccess && <p role="status">Access revoked.</p>}
    {grants.data?.items.length === 0 && <EmptyState title="No grants on this page" />}
    <div className="medical-grid">{grants.data?.items.map(item => <article key={item.id} className="medical-card">
      <h3>{item.recordTitle}</h3>
      <p>{item.doctorName} · <StatusBadge tone={statusTone(item.status)}>{label(item.status)}</StatusBadge> · Version {item.approvedVersion}</p>
      <p>{scopeLabel(item.scope)} · Expires {dateTime(item.expiresAt)}</p>
      {item.revokedAt && <p>Revoked {dateTime(item.revokedAt)}</p>}
      {item.status === "ACTIVE" && <button disabled={revoke.isPending} onClick={() => setRevoking(item)}>Revoke access</button>}
    </article>)}</div>
    <Pages page={grantPage} next={grants.data?.hasNext} onPage={setGrantPage} />
    {revoking && <ConfirmationDialog title="Revoke record access?"
      description={`${revoking.doctorName} will lose future access through this grant. Copies already downloaded may remain with the recipient.`}
      action="Confirm revocation" danger onClose={() => setRevoking(undefined)}
      onConfirm={() => { revoke.mutate(revoking.id); setRevoking(undefined); }} />}
    <AuditHistory />
  </section>;
}
