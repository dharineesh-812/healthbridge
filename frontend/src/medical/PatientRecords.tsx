import { useEffect, useState, type FormEvent } from "react";
import { api, message } from "../account/client";
import { ActionForm } from "../ui/ActionForm";
import { ArrowRight, FileHeart, Files, FlaskConical, Pill, Stethoscope, Syringe } from "lucide-react";
import { Button, EmptyState, ErrorState, LoadingState, PageHeader, StatusBadge, statusTone } from "../ui/primitives";
import { Pages, AuditHistory } from "./Access";
import { DocumentUpload } from "./DocumentUpload";
import { dateTime, downloadDocument, fileSize, label, root, scopeLabel, useMedicalAction, useMedicalQuery,
  type Card, type Category, type ClinicalContent, type Detail, type Document, type Grant, type Page, type Version } from "./client";

type Filters = { title?: string; categoryId?: string; from?: string; until?: string; appointmentId?: string; archived?: boolean };
type Summary = { records: number; consultations: number; prescriptions: number; shared: number; pending_requests: number };
const today = () => {
  const date = new Date();
  return new Date(date.getTime() - date.getTimezoneOffset() * 60_000).toISOString().slice(0, 10);
};

export function RecordCard({ record }: { record: Card }) {
  const Icon = record.categoryCode === "PRESCRIPTION" ? Pill : record.categoryCode === "CONSULTATION_NOTE" ? Stethoscope :
    record.categoryCode === "LAB_REPORT" ? FlaskConical : record.categoryCode === "VACCINATION_RECORD" ? Syringe : FileHeart;
  return <article className="medical-card record-row">
    <span className="metric-icon"><Icon size={19} aria-hidden="true" /></span>
    <div><h3><a href={root + "/" + record.id}>{record.title}</a></h3>
      <p>{record.categoryName} · {record.recordDate} · {record.source === "DOCTOR_CREATED" ? "Doctor-authored" : "Patient record"}</p>
      <p>{[record.doctorName, record.appointmentReference, `${record.documentCount} documents`].filter(Boolean).join(" · ")}</p></div>
    <StatusBadge tone={statusTone(record.status)}>{label(record.status)}</StatusBadge>
    <a className="button button-outline" href={root + "/" + record.id} aria-label={"View " + record.title}>View <ArrowRight size={14} aria-hidden="true" /></a>
  </article>;
}

function RecordForm({ categories, supplementTo }: { categories: Category[]; supplementTo?: string }) {
  return <ActionForm submit="Create record" onSubmit={async data => {
    const record = (await api.post<Detail>(root, Object.fromEntries(data))).data;
    location.assign(root + "/" + record.record.id + "?upload=1");
  }}>
    {supplementTo && <input type="hidden" name="supplementTo" value={supplementTo} />}
    <label>Record title <input name="title" required maxLength={180} /></label>
    <label>Record category <select name="categoryId" aria-label="Record category" required>
      <option value="">Choose a category</option>
      {categories.map(category => <option key={category.id} value={category.id}>{category.name}</option>)}
    </select></label>
    <label>Record date <input name="recordDate" type="date" max={today()} defaultValue={today()} required /></label>
    <label>Description <textarea name="description" maxLength={2000} /></label>
  </ActionForm>;
}

export function PatientRecords({ timeline = false }: { timeline?: boolean }) {
  const appointmentId = new URLSearchParams(location.search).get("appointmentId") || undefined;
  const supplementTo = new URLSearchParams(location.search).get("supplementTo") || undefined;
  const [page, setPage] = useState(0);
  const [filters, setFilters] = useState<Filters>({ appointmentId });
  const [creating, setCreating] = useState(!!supplementTo || new URLSearchParams(location.search).has("create"));
  const categories = useMedicalQuery<Category[]>(root + "/categories");
  const summary = useMedicalQuery<Summary>(root + "/summary", undefined, !timeline);
  const list = useMedicalQuery<Page<Card>>(root + "/me", { ...filters, page, size: 10 });
  function search(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    const text = (name: string) => String(form.get(name) || "").trim() || undefined;
    setPage(0);
    setFilters({ title: text("title"), categoryId: text("categoryId"), from: text("from"), until: text("until"),
      archived: form.has("archived"), appointmentId });
  }

  return <section>
    <PageHeader title={timeline ? "Medical history" : "Medical records"}
      description={timeline ? "Browse consultations and documents by record date." : "Find, add, and organize documents and clinician-authored records."}
      actions={<div className="page-actions">
        {timeline ? <a className="button button-outline" href={root}>Medical records</a> :
          <a className="button button-outline" href={root + "/history"}>Medical history timeline</a>}
        <a className="button button-outline" href={root + "/access"}>Manage record access</a>
        {!timeline && <Button variant="primary" onClick={() => setCreating(value => !value)}>{creating ? "Close form" : "New medical record"}</Button>}
      </div>} />
    {appointmentId && <p>Records for this appointment. <a href={root}>Show all medical records</a></p>}
    {!timeline && summary.isError && <p role="alert">{message(summary.error)}</p>}
    {!timeline && summary.data && <dl className="medical-stats">
      <div><dt>Active records</dt><dd>{summary.data.records}</dd></div>
      <div><dt>Consultation notes</dt><dd>{summary.data.consultations}</dd></div>
      <div><dt>Issued prescriptions</dt><dd>{summary.data.prescriptions}</dd></div>
      <div><dt>Shared records</dt><dd>{summary.data.shared}</dd></div>
      <div><dt>Pending access requests</dt><dd>{summary.data.pending_requests}</dd></div>
    </dl>}
    {creating && <article className="medical-card">
      <h2>{supplementTo ? "Add supplementary record" : "New medical record"}</h2>
      <p>Save the record details, then attach a document.</p>
      {categories.data && <RecordForm categories={categories.data} supplementTo={supplementTo} />}
    </article>}
    {categories.isError && <p role="alert">{message(categories.error)}</p>}
    <form className="surface record-filters" onSubmit={search} aria-label="Filter records">
      <div className="medical-filters">
        <label>Search by title <input name="title" maxLength={180} type="search" /></label>
        <label>Category filter <select name="categoryId" aria-label="Category filter">
          <option value="">All categories</option>
          {categories.data?.map(category => <option key={category.id} value={category.id}>{category.name}</option>)}
        </select></label>
        <label>From date <input name="from" type="date" /></label>
        <label>Through date <input name="until" type="date" /></label>
      </div>
      <label className="medical-checkbox"><input name="archived" type="checkbox" /> Include archived records</label>
      <Button type="submit">Apply filters</Button>
    </form>
    {list.isPending && <LoadingState label="Loading medical records…" />}
    {list.isError && <ErrorState message={message(list.error)} retry={() => void list.refetch()} />}
    {list.data?.items.length === 0 && <EmptyState icon={Files} title="No records match these filters"
      detail="Change the filters or create a record to get started." />}
    {timeline ? <ol className="medical-timeline">{list.data?.items.map((item,index,items) => <li key={item.id} data-date-start={index === 0 || items[index-1].recordDate !== item.recordDate}>
      {(index === 0 || items[index-1].recordDate !== item.recordDate) && <time dateTime={item.recordDate}>{item.recordDate}</time>}
      <RecordCard record={item} /></li>)}</ol> :
      <div className="medical-list">{list.data?.items.map(item => <RecordCard key={item.id} record={item} />)}</div>}
    <Pages page={page} next={list.data?.hasNext} onPage={setPage} />
  </section>;
}

export function ClinicalContentView({ content }: { content: ClinicalContent }) {
  if (content.kind === "NOTE") return <dl className="medical-content">
    {(["summary", "observations", "diagnosis", "treatment", "followUp"] as const).filter(key => content[key]).map(key =>
      <div key={key}><dt>{key === "followUp" ? "Follow-up instructions" : label(key)}</dt><dd>{content[key]}</dd></div>)}
  </dl>;
  return <>
    {content.issuedAt && <p>Issued {dateTime(content.issuedAt)}</p>}
    <dl className="medical-content">
      {content.instructions && <div><dt>Instructions</dt><dd>{content.instructions}</dd></div>}
      {content.followUp && <div><dt>Follow-up instructions</dt><dd>{content.followUp}</dd></div>}
    </dl>
    {content.items.length > 0 && <div className="medical-table"><table>
      <caption>Medication items</caption>
      <thead><tr><th>Medication</th><th>Dosage</th><th>Frequency</th><th>Duration</th><th>Route</th><th>Instructions</th></tr></thead>
      <tbody>{content.items.map((item, index) => <tr key={index}>
        <td>{item.name}</td><td>{item.dosage} {item.unit}</td><td>{item.frequency}</td><td>{item.duration}</td>
        <td>{item.route}</td><td>{item.instructions || "—"}</td>
      </tr>)}</tbody>
    </table></div>}
  </>;
}

function DocumentCard({ record, document, mayDownload }: { record: string; document: Document; mayDownload: boolean }) {
  const [preview, setPreview] = useState("");
  const transfer = useMedicalAction(async (intent: "download" | "preview") => {
    const blob = await downloadDocument(record, document);
    return { intent, url: URL.createObjectURL(blob) };
  }, result => {
    if (result.intent === "preview") {
      setPreview(result.url);
    } else {
      const link = window.document.createElement("a");
      link.href = result.url;
      link.download = document.filename;
      window.document.body.append(link);
      link.click();
      link.remove();
      const revoke = URL.revokeObjectURL.bind(URL);
      window.setTimeout(() => revoke(result.url), 1000);
    }
  });
  useEffect(() => () => { if (preview) URL.revokeObjectURL(preview); }, [preview]);
  return <article className="medical-card">
    <h3>{document.filename}</h3>
    <p>{fileSize(document.fileSize)} · {label(document.status)}</p>
    {document.scanStatus === "DEVELOPMENT_BYPASS" && <p>Development validation only.</p>}
    {document.status === "QUARANTINED" && <p>This document will remain private until safety checks complete.</p>}
    {document.status === "AVAILABLE" && mayDownload && <div className="appointment-actions">
      <button disabled={transfer.isPending} onClick={() => transfer.mutate("download")}>Download document</button>
      {["image/png", "image/jpeg"].includes(document.contentType) && <button disabled={transfer.isPending}
        onClick={() => preview ? setPreview("") : transfer.mutate("preview")}>{preview ? "Close preview" : "Preview image"}</button>}
    </div>}
    {preview && <img className="medical-preview" alt={document.filename} src={preview} />}
    {transfer.isError && <p role="alert">{message(transfer.error)}</p>}
  </article>;
}

function EditRecord({ detail, saved }: { detail: Detail; saved: () => void }) {
  const { record } = detail;
  const mutation = useMedicalAction(async (data: FormData) =>
    (await api.put(root + "/" + record.id, { ...Object.fromEntries(data), expectedVersion: record.versionNumber })).data, saved);
  return <form aria-label="Edit record" onSubmit={event => {
    event.preventDefault();
    mutation.mutate(new FormData(event.currentTarget));
  }}>
    <label>Title <input name="title" defaultValue={record.title} maxLength={180} required /></label>
    <label>Description <textarea name="description" defaultValue={record.description} maxLength={2000} /></label>
    <label>Record date <input name="recordDate" type="date" max={today()} defaultValue={record.recordDate} required /></label>
    <label>Reason for change <input name="changeReason" maxLength={500} required /></label>
    <button disabled={mutation.isPending}>Save new version</button>
    {mutation.isError && <p role="alert">{message(mutation.error)}</p>}
  </form>;
}

function RecordVersions({ id }: { id: string }) {
  const [page, setPage] = useState(0);
  const versions = useMedicalQuery<Page<Version>>(root + "/" + id + "/versions", { page, size: 10 });
  return <section>
    <h2>Version history</h2>
    {versions.isPending && <p role="status">Loading record versions…</p>}
    {versions.isError && <p role="alert">{message(versions.error)}</p>}
    {versions.data?.items.map(version => <details className="medical-card" key={version.id}>
      <summary>Version {version.number} · {label(version.status)} · {dateTime(version.createdAt)}</summary>
      <p>{version.title} · {version.recordDate}</p>
      {version.description && <p>{version.description}</p>}
      <p>Reason {version.changeReason}</p>
      {version.clinicalContent && <ClinicalContentView content={version.clinicalContent} />}
    </details>)}
    <Pages page={page} next={versions.data?.hasNext} onPage={setPage} />
  </section>;
}

function RecordPermissions({ id }: { id: string }) {
  const grants = useMedicalQuery<Page<Grant>>(root + "/access-grants/me", { recordId: id, size: 10 });
  return <section>
    <h2>Access permissions</h2>
    <p><a href={root + "/access"}>Manage record access</a></p>
    {grants.isError && <p role="alert">{message(grants.error)}</p>}
    {grants.data?.items.length === 0 && <p>No doctor access grants for this record.</p>}
    {grants.data?.items.map(grant => <p key={grant.id}>{grant.doctorName} · {label(grant.status)} · {scopeLabel(grant.scope)} · Version {grant.approvedVersion}</p>)}
  </section>;
}

export function MedicalRecordDetail({ id, patient }: { id: string; patient: boolean }) {
  const query = useMedicalQuery<Detail>(root + "/" + id);
  const [editing, setEditing] = useState(false);
  const [archiving, setArchiving] = useState(false);
  const archive = useMedicalAction(async ({ reason, version }: { reason: string; version: number }) =>
    (await api.patch(root + "/" + id + "/archive", { expectedVersion: version, changeReason: reason })).data,
  () => setArchiving(false));
  if (query.isPending) return <p role="status">Loading medical record…</p>;
  if (query.isError) return <section><h1>Medical record unavailable</h1><p role="alert">{message(query.error)}</p>
    <a href={patient ? root : root + "/shared"}>Back to records</a></section>;
  const detail = query.data;
  const { record, version, documents } = detail;
  return <section>
    <a href={patient ? root : root + "/shared"}>Back to records</a>
    <h1>{record.title}</h1>
    <p>{record.categoryName} · {record.recordDate} · {label(record.status)} · Version {record.versionNumber}</p>
    {record.description && <p>{record.description}</p>}
    {record.doctorName && <p>Author {record.doctorName}</p>}
    {record.supplementedRecordId && patient && <p><a href={root + "/" + record.supplementedRecordId}>View original clinical record</a></p>}
    {patient && record.source === "DOCTOR_CREATED" && record.status === "ACTIVE" &&
      <p><a href={root + "?supplementTo=" + record.id}>Add supplementary information</a></p>}
    {record.appointmentId && <p>{patient ? <a href={"/appointments/" + record.appointmentId}>Appointment {record.appointmentReference}</a> :
      <a href={"/doctor/appointments/" + record.appointmentId + "/records"}>Appointment {record.appointmentReference}</a>}</p>}
    {patient && <p>Record reference <code>{record.id}</code></p>}
    {version.clinicalContent && <ClinicalContentView content={version.clinicalContent} />}
    {detail.canEdit && <div className="appointment-actions">
      <button type="button" onClick={() => setEditing(value => !value)}>Edit record</button>
      <button type="button" onClick={() => setArchiving(value => !value)}>Archive record</button>
    </div>}
    {editing && <EditRecord key={record.versionNumber} detail={detail} saved={() => setEditing(false)} />}
    {archiving && <ActionForm submit="Confirm archive" onSubmit={async data => {
      await archive.mutateAsync({ reason: String(data.get("reason")), version: record.versionNumber });
    }}><label>Reason for archival <input name="reason" maxLength={500} required /></label></ActionForm>}
    <h2>Attached documents</h2>
    {documents.length === 0 && <p>No documents are available on this record.</p>}
    <div className="medical-grid">{documents.map(document => <DocumentCard key={document.id} document={document}
      record={record.id} mayDownload={detail.canDownload && document.canDownload} />)}</div>
    {detail.canUpload && <DocumentUpload recordId={record.id} />}
    <RecordVersions id={record.id} />
    {patient && <><RecordPermissions id={record.id} /><AuditHistory recordId={record.id} /></>}
  </section>;
}
