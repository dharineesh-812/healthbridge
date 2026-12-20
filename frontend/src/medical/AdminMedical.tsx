import { useState, type FormEvent } from "react";
import { api, message } from "../account/client";
import { dateTime, fileSize, label, useMedicalAction, useMedicalQuery, type Category, type Page } from "./client";
import { Pages } from "./Access";
import { PageHeader, StatusBadge, statusTone } from "../ui/primitives";

type Counts = { available: number; quarantined: number; uploading: number; failures: number; bytes: number; cleanup_pending: number };
type Stats = { records: number; storage: Counts; auditTotals: { outcome: string; total: number }[];
  accessRequests: { status: string; total: number }[] };
type Daily = { day: string; type: string; outcome: string; total: number };
const base = "/admin";

export function AdminMedicalRecords() {
  const [editing, setEditing] = useState<Category | "new">();
  const [page, setPage] = useState(0);
  const stats = useMedicalQuery<Stats>(base + "/medical-records/statistics");
  const health = useMedicalQuery<{ status: string }>(base + "/storage/health");
  const audit = useMedicalQuery<Page<Daily>>(base + "/medical-records/audit-events", { page, size: 15 });
  const categories = useMedicalQuery<Category[]>(base + "/medical-record-categories");
  const save = useMedicalAction(async ({ category, data }: { category: Category | "new"; data: FormData }) => {
    const body = { ...Object.fromEntries(data), active: data.has("active") };
    const path = base + "/medical-record-categories";
    return category === "new" ? (await api.post(path, body)).data : (await api.put(path + "/" + category.id, body)).data;
  }, () => setEditing(undefined));
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (editing) save.mutate({ category: editing, data: new FormData(event.currentTarget) });
  }
  const current = editing === "new" ? undefined : editing;
  return <section>
    <PageHeader title="Medical records operations" description="Monitor private storage, record activity, and document categories." />
    <nav className="page-actions" aria-label="Medical operations sections"><a className="button button-outline" href="#storage-overview">Storage monitoring</a>
      <a className="button button-outline" href="#audit-events">Audit events</a><a className="button button-outline" href="#document-categories">Categories</a></nav>
    {(health.isPending || stats.isPending) && <p role="status">Loading storage monitoring…</p>}
    {(health.isError || stats.isError) && <p role="alert">{message(health.error ?? stats.error)}</p>}
    {health.data && <p id="storage-overview">Object storage <StatusBadge tone={health.data.status === "UP" ? "success" : "danger"}>{health.data.status}</StatusBadge></p>}
    {stats.data && <>
      <dl className="medical-stats">
        <div><dt>Medical records</dt><dd>{stats.data.records}</dd></div>
        <div><dt>Available documents</dt><dd>{stats.data.storage.available}</dd></div>
        <div><dt>Quarantined documents</dt><dd>{stats.data.storage.quarantined}</dd></div>
        <div><dt>Uploads in progress</dt><dd>{stats.data.storage.uploading}</dd></div>
        <div><dt>Upload failures</dt><dd>{stats.data.storage.failures}</dd></div>
        <div><dt>Referenced storage</dt><dd>{stats.data.storage.bytes ? fileSize(stats.data.storage.bytes) : "0 B"}</dd></div>
        <div><dt>Cleanup queued</dt><dd>{stats.data.storage.cleanup_pending}</dd></div>
      </dl>
      <h2>Access requests</h2>
      <ul>{stats.data.accessRequests.map(item => <li key={item.status}>{label(item.status)} · {item.total}</li>)}</ul>
      {stats.data.accessRequests.length === 0 && <p>No access requests recorded.</p>}
      <h2>Audit event totals</h2>
      <ul>{stats.data.auditTotals.map(item => <li key={item.outcome}>{label(item.outcome)} · {item.total}</li>)}</ul>
      {stats.data.auditTotals.length === 0 && <p>No audit events recorded.</p>}
    </>}
    <h2 id="audit-events">Daily audit activity</h2>
    {audit.isError && <p role="alert">{message(audit.error)}</p>}
    {audit.data?.items.map(item => <p key={item.day + item.type + item.outcome}>
      {dateTime(item.day)} · {label(item.type)} · {label(item.outcome)} · {item.total}
    </p>)}
    <Pages page={page} next={audit.data?.hasNext} onPage={setPage} />
    <h2 id="document-categories">Document categories</h2>
    {categories.isError && <p role="alert">{message(categories.error)}</p>}
    <button type="button" onClick={() => setEditing("new")}>Add category</button>
    {save.isSuccess && <p role="status">Category saved.</p>}
    {editing && <form key={current?.id ?? "new"} onSubmit={submit} aria-label="Category configuration">
      <label>Category code <input name="code" pattern="[A-Z][A-Z0-9_]{1,39}" defaultValue={current?.code} readOnly={!!current} required /></label>
      <label>Category name <input name="name" defaultValue={current?.name} maxLength={120} required /></label>
      <label>Description <textarea name="description" defaultValue={current?.description} maxLength={500} /></label>
      <label className="medical-checkbox"><input type="checkbox" name="active" defaultChecked={current?.active ?? true} /> Active category</label>
      <button disabled={save.isPending}>Save category</button>
      <button type="button" onClick={() => setEditing(undefined)}>Close form</button>
      {save.isError && <p role="alert">{message(save.error)}</p>}
    </form>}
    <div className="medical-grid">{categories.data?.map(category => <article key={category.id} className="medical-card">
      <h3>{category.name}</h3>
      <p><StatusBadge tone={statusTone(category.active ? "ACTIVE" : "INACTIVE")}>{category.active ? "Active" : "Inactive"}</StatusBadge>
        {category.description ? " · " + category.description : ""}</p>
      <button type="button" onClick={() => setEditing(category)}>Edit category</button>
    </article>)}</div>
  </section>;
}
