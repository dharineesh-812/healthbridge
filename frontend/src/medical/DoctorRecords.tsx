import { useState, type FormEvent } from "react";
import { api, message } from "../account/client";
import { Button, PageHeader, StatusBadge, statusTone } from "../ui/primitives";
import { Pages } from "./Access";
import { ClinicalContentView, RecordCard } from "./PatientRecords";
import { label, root, scopeLabel, useMedicalAction, useMedicalQuery,
  type Card, type Clinical, type ClinicalAppointment, type Medication, type Note, type Page, type Prescription } from "./client";

const blank: Medication = { name: "", dosage: "", unit: "", frequency: "", duration: "", route: "", instructions: "" };
const medicationFields: { name: keyof Medication; title: string; max: number }[] = [
  { name: "name", title: "Medication name", max: 160 }, { name: "dosage", title: "Dosage", max: 80 },
  { name: "unit", title: "Unit", max: 60 }, { name: "frequency", title: "Frequency", max: 120 },
  { name: "duration", title: "Duration", max: 120 }, { name: "route", title: "Route", max: 80 },
  { name: "instructions", title: "Medication instructions", max: 500 },
];

function ClinicalEditor({ appointment, current, kind, saved }: {
  appointment: string; current?: Clinical; kind: "NOTE" | "PRESCRIPTION"; saved: () => void;
}) {
  const note = current?.content.kind === "NOTE" ? current.content : undefined;
  const prescription = current?.content.kind === "PRESCRIPTION" ? current.content : undefined;
  const [items, setItems] = useState<{ id: string; values: Medication }[]>(() =>
    (prescription?.items ?? [{ ...blank }]).map(values => ({ id: crypto.randomUUID(), values })));
  const collection = kind === "NOTE" ? "consultation-notes" : "prescriptions";
  const save = useMedicalAction(async (fields: FormData) => {
    const data = Object.fromEntries(fields);
    const body = {
      ...data,
      ...(current ? { expectedVersion: current.version } : {}),
      ...(kind === "PRESCRIPTION" ? { items: items.map(item => item.values) } : {}),
    };
    return current ? (await api.put<Clinical>("/" + collection + "/" + current.id, body)).data :
      (await api.post<Clinical>("/doctors/me/appointments/" + appointment + "/" + collection, body)).data;
  }, saved);
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    save.mutate(new FormData(event.currentTarget));
  }
  return <form aria-label={kind === "NOTE" ? "Consultation note editor" : "Prescription builder"} onSubmit={submit}>
    {kind === "NOTE" ? <>
      <label>Consultation summary <textarea name="summary" defaultValue={note?.summary} maxLength={4000} required /></label>
      <label>Clinical observations <textarea name="observations" defaultValue={note?.observations} maxLength={8000} /></label>
      <label>Doctor-entered diagnosis <textarea name="diagnosis" defaultValue={note?.diagnosis} maxLength={4000} /></label>
      <label>Treatment notes <textarea name="treatment" defaultValue={note?.treatment} maxLength={4000} /></label>
    </> : <>
      <label>Prescription instructions <textarea name="instructions" defaultValue={prescription?.instructions} maxLength={4000} /></label>
      {items.map((item, index) => <fieldset key={item.id} className="medical-card">
        <legend>Medication {index + 1}</legend>
        <div className="medical-filters">{medicationFields.map(field => <label key={field.name}>
          {field.title}
          <input value={item.values[field.name]} maxLength={field.max} required={field.name !== "instructions"}
            onChange={event => {
              const value = event.target.value;
              setItems(existing => existing.map(entry => entry.id === item.id ?
                { ...entry, values: { ...entry.values, [field.name]: value } } : entry));
            }} />
        </label>)}</div>
        <Button disabled={items.length === 1} onClick={() => setItems(existing => existing.filter(entry => entry.id !== item.id))}>Remove medication</Button>
      </fieldset>)}
      <button type="button" disabled={items.length >= 30}
        onClick={() => setItems(existing => [...existing, { id: crypto.randomUUID(), values: { ...blank } }])}>Add medication</button>
    </>}
    <label>Follow-up instructions <textarea name="followUp" defaultValue={note?.followUp ?? prescription?.followUp} maxLength={4000} /></label>
    {current && <label>Reason for change <input name="changeReason" maxLength={500} required /></label>}
    <Button type="submit" variant="primary" disabled={save.isPending}>{save.isPending ? "Saving…" :
      current?.status === "ACTIVE" ? "Save correction" : kind === "NOTE" ? "Save note draft" : "Save prescription draft"}</Button>
    {save.isError && <p role="alert">{message(save.error)}</p>}
  </form>;
}

function ClinicalSection({ appointment, current, kind, allowed, complete }: {
  appointment: string; current?: Clinical; kind: "NOTE" | "PRESCRIPTION"; allowed: boolean; complete: boolean;
}) {
  const [editing, setEditing] = useState(false);
  const [publishing, setPublishing] = useState(false);
  const [notice, setNotice] = useState("");
  const collection = kind === "NOTE" ? "consultation-notes" : "prescriptions";
  const publish = useMedicalAction(async (reason: string) => {
    if (!current) return;
    return (await api.post<Clinical>("/" + collection + "/" + current.id + (kind === "NOTE" ? "/finalize" : "/issue"), {
      expectedVersion: current.version, changeReason: reason,
    })).data;
  }, () => { setPublishing(false); setNotice(kind === "NOTE" ? "Consultation note finalized." : "Prescription issued."); });

  return <section className="medical-section">
    <h2>{kind === "NOTE" ? "Consultation notes" : "Prescriptions"}</h2>
    {!current && !editing && <p>{kind === "NOTE" ? "No consultation note yet." : "No prescription yet."}</p>}
    {current && <article className="medical-card">
      <p><StatusBadge tone={statusTone(current.status)}>{label(current.status)}</StatusBadge> · Version {current.version}</p>
      <ClinicalContentView content={current.content as Note | Prescription} />
      <a href={root + "/" + current.recordId}>{current.status === "DRAFT" ? "Attach documents or view draft history" : "View record and version history"}</a>
    </article>}
    {!allowed && <p>Clinical documentation opens after the patient checks in.</p>}
    {allowed && <div className="appointment-actions">
      <button type="button" onClick={() => setEditing(value => !value)}>
        {editing ? "Close editor" : current?.status === "ACTIVE" ? "Correct " + (kind === "NOTE" ? "note" : "prescription") :
          current ? "Edit draft" : kind === "NOTE" ? "Draft consultation note" : "Draft prescription"}
      </button>
      {current?.status === "DRAFT" && complete && <button type="button" onClick={() => setPublishing(value => !value)}>
        {kind === "NOTE" ? "Review and finalize note" : "Review and issue prescription"}
      </button>}
    </div>}
    {editing && <ClinicalEditor key={current?.version ?? kind} appointment={appointment} current={current} kind={kind}
      saved={() => { setEditing(false); setNotice(current?.status === "ACTIVE" ? "Correction saved as a new version." : "Draft saved."); }} />}
    {publishing && <form aria-label="Publish clinical record" onSubmit={event => {
      event.preventDefault();
      publish.mutate(String(new FormData(event.currentTarget).get("reason")));
    }}>
      <label>Publication reason <input name="reason" maxLength={500} required /></label>
      <Button type="submit" variant="primary" disabled={publish.isPending}>{publish.isPending ? "Publishing…" :
        kind === "NOTE" ? "Finalize note" : "Issue prescription"}</Button>
    </form>}
    {publish.isError && <p role="alert">{message(publish.error)}</p>}
    {notice && <p role="status">{notice}</p>}
  </section>;
}

function RequestAccess({ appointment }: { appointment: string }) {
  const request = useMedicalAction(async ({ record, data }: { record: string; data: FormData }) =>
    (await api.post(root + "/" + record + "/access-requests", { appointmentId: appointment, ...Object.fromEntries(data) })).data);
  return <form aria-label="Request record access" onSubmit={event => {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    const record = String(data.get("record")).trim();
    data.delete("record");
    request.mutate({ record, data });
  }}>
    <label>Patient-provided record reference
      <input name="record" required pattern="[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}" />
    </label>
    <label>Access purpose <textarea name="purpose" maxLength={400} required /></label>
    <label>Requested scope <select aria-label="Requested scope" name="scope">
      <option value="READ">{scopeLabel("READ")}</option><option value="DOWNLOAD">{scopeLabel("DOWNLOAD")}</option>
    </select></label>
    <button disabled={request.isPending}>Send access request</button>
    {request.isSuccess && <p role="status">Access request sent to the patient.</p>}
    {request.isError && <p role="alert">{message(request.error)}</p>}
  </form>;
}

export function DoctorWorkspace({ id }: { id: string }) {
  const [requesting, setRequesting] = useState(false);
  const workspace = useMedicalQuery<ClinicalAppointment>("/doctors/me/appointments/" + id + "/medical-records");
  const transition = useMedicalAction(async (command: string) => (await api.post("/doctors/me/appointments/" + id + "/" + command)).data);
  if (workspace.isPending) return <p role="status">Loading consultation records…</p>;
  if (workspace.isError) return <section><h1>Consultation records unavailable</h1><p role="alert">{message(workspace.error)}</p>
    <a href="/appointments">Back to appointments</a></section>;
  const { appointment, authored, shared } = workspace.data;
  const allowed = ["CHECKED_IN", "COMPLETED"].includes(appointment.status);
  const complete = appointment.status === "COMPLETED";
  return <section>
    <PageHeader title="Consultation records" description="Review authorized records and prepare consultation documentation."
      actions={<a href="/appointments" className="button button-outline">Back to appointments</a>} />
    <p className="clinical-visit surface"><strong>{appointment.patientName}</strong> · {appointment.reference} · {appointment.date} ·{" "}
      <StatusBadge tone={statusTone(appointment.status)}>{label(appointment.status)}</StatusBadge></p>
    {appointment.status === "CONFIRMED" && <button disabled={transition.isPending} onClick={() => transition.mutate("check-in")}>Check in patient</button>}
    {appointment.status === "CHECKED_IN" && <button disabled={transition.isPending} onClick={() => transition.mutate("complete")}>Complete consultation</button>}
    {transition.isError && <p role="alert">{message(transition.error)}</p>}
    <h2>Patient-shared records</h2>
    <p>Access to other records requires patient authorization. Ask the patient for the record reference.</p>
    {shared.length === 0 && <p>No records are currently shared for this patient.</p>}
    <div className="medical-grid">{shared.map(record => <RecordCard key={record.id} record={record} />)}</div>
    {["CONFIRMED", "CHECKED_IN", "COMPLETED"].includes(appointment.status) &&
      <button type="button" onClick={() => setRequesting(value => !value)}>Request record access</button>}
    {requesting && <RequestAccess appointment={id} />}
    <ClinicalSection kind="NOTE" appointment={id} current={authored.find(item => item.content.kind === "NOTE")} allowed={allowed} complete={complete} />
    <ClinicalSection kind="PRESCRIPTION" appointment={id} current={authored.find(item => item.content.kind === "PRESCRIPTION")} allowed={allowed} complete={complete} />
  </section>;
}

export function SharedRecords() {
  const [page, setPage] = useState(0);
  const shared = useMedicalQuery<Page<Card>>("/doctors/me/shared-medical-records", { page, size: 10 });
  return <section>
    <h1>Shared medical records</h1>
    <p>Patients authorize access to specific versions for a limited time.</p>
    {shared.isPending && <p role="status">Loading shared records…</p>}
    {shared.isError && <p role="alert">{message(shared.error)}</p>}
    {shared.data?.items.length === 0 && <p>No records are currently shared with you.</p>}
    <div className="medical-grid">{shared.data?.items.map(record => <RecordCard key={record.id} record={record} />)}</div>
    <Pages page={page} next={shared.data?.hasNext} onPage={setPage} />
  </section>;
}
