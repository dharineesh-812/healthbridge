import { useEffect, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Bell } from "lucide-react";
import { ActionForm, type User } from "../account/Portal";
import { api, message } from "../account/client";
import { Booking } from "./Booking";
import { get, modeLabel, modes, money, statusLabel, useAppointmentAction, useBookingAttempt, zoned,
  type Appointment, type Availability, type Mode, type Page, type Status } from "./client";
import "./appointments.css";

function Pagination({ page, next, change }: { page: number; next?: boolean; change: (page: number) => void }) {
  if (!page && !next) return null;
  return <div className="appointment-actions" aria-label="Pagination">
    <button disabled={!page} onClick={() => change(page - 1)}>Previous page</button>
    <span>Page {page + 1}</span>
    <button disabled={!next} onClick={() => change(page + 1)}>Next page</button>
  </div>;
}

function AppointmentCard({ item, base, role }: { item: Appointment; base: string; role: User["role"] }) {
  const [open, setOpen] = useState(false);
  const [cancel, setCancel] = useState(false);
  const [change, setChange] = useState(false);
  const detail = useQuery({ queryKey: ["appointment", "detail", base, item.id], enabled: open,
    queryFn: () => get<Appointment>(`${base}/${item.id}`) });
  const action = useAppointmentAction(async (operation: string) => api.post(`${base}/${item.id}/${operation}`));
  const update = useAppointmentAction(async (reason: string) => {
    await api.post(`${base}/${item.id}/cancel`, { reason });
    setCancel(false);
  });
  const doctor = role === "DOCTOR", patient = role === "PATIENT";
  const future = Date.parse(item.startsAt) > Date.now();
  const ongoing = Date.parse(item.endsAt) > Date.now();
  return <article>
    <h3>{doctor ? item.patientName : item.doctorName} · {item.hospitalName}</h3>
    {role === "ADMIN" && <p>Patient {item.patientName}</p>}
    <p>{zoned(item.startsAt, item.hospitalZone)} · {modeLabel(item.mode)} · {money(item.fee, item.currency)}</p>
    <p><strong className="appointment-status">{statusLabel(item.status)}</strong> · {item.reference}</p>
    <div className="appointment-actions">
      <button aria-expanded={open} onClick={() => setOpen(!open)}>{open ? "Hide details" : "Appointment details"}</button>
      {item.status === "CONFIRMED" && (patient ? future : ongoing) &&
        <button aria-expanded={cancel} onClick={() => setCancel(!cancel)}>Cancel appointment</button>}
      {patient && item.status === "CONFIRMED" && future &&
        <button aria-expanded={change} onClick={() => setChange(!change)}>Reschedule</button>}
      {doctor && item.status === "CONFIRMED" && ongoing && <button disabled={action.isPending} onClick={() => action.mutate("check-in")}>Check in</button>}
      {doctor && item.status === "CHECKED_IN" && !future && <button disabled={action.isPending} onClick={() => action.mutate("complete")}>Complete consultation</button>}
      {doctor && item.status === "CONFIRMED" && !ongoing && <button disabled={action.isPending} onClick={() => action.mutate("no-show")}>Mark no-show</button>}
    </div>
    {action.isError && <p role="alert">{message(action.error)}</p>}
    {open && <div>
      {detail.isPending && <p role="status">Loading appointment…</p>}
      {detail.isError && <p role="alert">{message(detail.error)}</p>}
      {detail.data && <dl>
        <dt>Hospital time zone</dt><dd>{detail.data.hospitalZone}</dd>
        <dt>Consultation reason</dt><dd>{detail.data.reason || "None provided"}</dd>
        {detail.data.cancellationReason && <><dt>Cancellation reason</dt><dd>{detail.data.cancellationReason}</dd></>}
      </dl>}
    </div>}
    {cancel && <ActionForm submit="Confirm cancellation" onSubmit={async data => { await update.mutateAsync(String(data.get("reason")).trim()); }}>
      <label>Cancellation reason<textarea name="reason" required maxLength={500} /></label>
    </ActionForm>}
    {change && <Booking affiliationId={item.affiliationId} appointment={item} />}
  </article>;
}

export function Appointments({ role, dashboard = false }: { role: User["role"]; dashboard?: boolean }) {
  const [page, setPage] = useState(0);
  const [group, setGroup] = useState("UPCOMING");
  const [date, setDate] = useState("");
  const [hospital, setHospital] = useState("");
  const [status, setStatus] = useState("");
  const patient = role === "PATIENT", admin = role === "ADMIN";
  const base = patient ? "/appointments" : admin ? "/admin/appointments" : "/doctors/me/appointments";
  const endpoint = patient ? `${base}/me` : base;
  const params = { page, group: admin || (group === "TODAY" && date) ? undefined : group,
    date: date || undefined,
    hospital: hospital || undefined, status: status || undefined };
  type Dashboard = { appointments: Page<Appointment>; counts: Record<string, number> };
  const list = useQuery({ queryKey: ["appointment", "list", endpoint, params], queryFn: () => get<Page<Appointment> | Dashboard>(endpoint, params), refetchInterval: 30000 });
  const result = list.data && ("appointments" in list.data ? list.data.appointments : list.data);
  const counts = list.data && "counts" in list.data && list.data.counts;
  const hospitals = useQuery({ queryKey: ["appointment", "hospitals", role], enabled: !patient,
    queryFn: async () => admin ? get<{ id: string; name: string }[]>("/admin/discovery/hospitals", { size: 100 })
      : get<{ affiliations: { hospital_id: string; hospital_name: string }[] }>("/doctors/me/discovery")
        .then(data => data.affiliations.map(row => ({ id: row.hospital_id, name: row.hospital_name }))) });
  const tabs = patient ? [["UPCOMING", "Upcoming"], ["COMPLETED", "Completed"], ["CANCELLED", "Cancelled"]]
    : [["TODAY", "Today"], ["UPCOMING", "Upcoming"], ["PAST", "Past"]];
  return <section>
    {dashboard ? <h2>Appointments</h2> : <h1>{patient ? "My appointments" : "Appointments"}</h1>}
    {counts && <dl className="appointment-counts">{Object.entries(counts).map(([key, count]) => <div key={key}>
      <dt>{statusLabel(key)}</dt><dd>{count}</dd>
    </div>)}</dl>}
    {!admin && <div className="appointment-actions" aria-label="Appointment views">{tabs.map(([value, label]) =>
      <button key={value} aria-pressed={group === value} onClick={() => { setGroup(value); setPage(0); setDate(""); }}>{label}</button>)}</div>}
    {!patient && <div className="appointment-filters">
      <label>Appointment date<input type="date" value={date}
        onChange={event => { setDate(event.target.value); setPage(0); }} /></label>
      <label>Filter appointments by hospital<select value={hospital} onChange={event => { setHospital(event.target.value); setPage(0); }}>
        <option value="">All hospitals</option>
        {hospitals.data?.map(option => <option key={option.id} value={option.id}>{option.name}</option>)}
      </select></label>
      {admin && <label>Status<select value={status} onChange={event => { setStatus(event.target.value); setPage(0); }}>
        <option value="">All statuses</option>
        {(["CONFIRMED", "CHECKED_IN", "COMPLETED", "CANCELLED", "NO_SHOW"] satisfies Status[])
          .map(value => <option key={value} value={value}>{statusLabel(value)}</option>)}
      </select></label>}
      {hospitals.isError && <p role="alert">Hospital filters could not be loaded.</p>}
    </div>}
    {list.isPending && <p role="status">Loading appointments…</p>}
    {list.isError && <p role="alert">{message(list.error)}</p>}
    {result && result.items.length === 0 && <p>No appointments in this view.</p>}
    {admin && result && result.items.length > 0 && <div className="appointment-table"><table>
      <caption>Appointment records</caption>
      <thead><tr>{["Reference", "Patient", "Doctor", "Hospital", "Consultation time", "Status"].map(title => <th key={title} scope="col">{title}</th>)}</tr></thead>
      <tbody>{result.items.map(item => <tr key={item.id}><td><a href={`#appointment-${item.id}`}>{item.reference}</a></td>
        <td>{item.patientName}</td><td>{item.doctorName}</td><td>{item.hospitalName}</td>
        <td>{zoned(item.startsAt, item.hospitalZone)}</td><td>{statusLabel(item.status)}</td></tr>)}</tbody>
    </table></div>}
    {result?.items.map(item => <div key={item.id} id={`appointment-${item.id}`}><AppointmentCard item={item} base={base} role={role} /></div>)}
    <Pagination page={page} next={result?.hasNext} change={setPage} />
  </section>;
}

type Entry = { id: string; slotId: string; status: string; offerExpiresAt?: string; startsAt: string;
  doctorName: string; hospitalName: string; hospitalZone: string; mode: Availability["mode"] };

function WaitlistCard({ item, now }: { item: Entry; now: number }) {
  const [selected, select] = useState<Mode>();
  const booking = useBookingAttempt();
  const accept = useAppointmentAction((mode: Mode) => booking.submit(`/waitlist/${item.id}/accept`, { mode }));
  const leave = useAppointmentAction(async () => api.delete(`/waitlist/${item.id}`));
  const expiry = item.offerExpiresAt ? Math.max(0, Math.ceil((Date.parse(item.offerExpiresAt) - now) / 1000)) : 0;
  const options = modes(item.mode);
  const mode = selected && options.includes(selected) ? selected : options[0];
  return <article>
    <h2>{item.doctorName} · {item.hospitalName}</h2>
    <p>{zoned(item.startsAt, item.hospitalZone)} · <strong className="appointment-status">{statusLabel(item.status)}</strong></p>
    {item.status === "OFFERED" && <p>Offer expires in {Math.floor(expiry / 60)}m {expiry % 60}s</p>}
    {item.status === "OFFERED" && expiry > 0 && <>
      <label>Consultation mode<select value={mode} onChange={event => select(event.target.value as Mode)}>
        {options.map(option => <option key={option} value={option}>{modeLabel(option)}</option>)}
      </select></label>
      <button disabled={accept.isPending || leave.isPending} onClick={() => accept.mutate(mode)}>Accept offer</button>
    </>}
    {["WAITING", "OFFERED"].includes(item.status) && <button disabled={leave.isPending || accept.isPending} onClick={() => leave.mutate()}>Leave waiting list</button>}
    {accept.data && <p role="status">Appointment confirmed. Reference {accept.data.reference}.</p>}
    {(accept.isError || leave.isError) && <p role="alert">{message(accept.error ?? leave.error)}</p>}
  </article>;
}

function WaitingList() {
  const [page, setPage] = useState(0);
  const [now, setNow] = useState(Date.now);
  useEffect(() => { const timer = window.setInterval(() => setNow(Date.now()), 1000); return () => window.clearInterval(timer); }, []);
  const query = useQuery({ queryKey: ["appointment", "waiting", page], queryFn: () => get<Page<Entry>>("/waitlist/me", { page }), refetchInterval: 10000 });
  return <section><h1>Waiting list</h1>
    {query.isPending && <p role="status">Loading waiting list…</p>}
    {query.isError && <p role="alert">{message(query.error)}</p>}
    {query.data?.items.length === 0 && <p>Your waiting list is empty.</p>}
    {query.data?.items.map(item => <WaitlistCard key={item.id} item={item} now={now} />)}
    <Pagination page={page} next={query.data?.hasNext} change={setPage} />
  </section>;
}

type Notice = { id: string; title: string; message: string; read: boolean; createdAt: string };
function NoticeList() {
  const [page, setPage] = useState(0);
  const query = useQuery({ queryKey: ["appointment", "notifications", page], queryFn: () => get<Page<Notice>>("/notifications", { page }), refetchInterval: 15000 });
  const mark = useAppointmentAction(async (id: string) => api.patch(`/notifications/${id}/read`));
  return <section><h1>Notifications</h1>
    {query.isPending && <p role="status">Loading notifications…</p>}
    {query.isError && <p role="alert">{message(query.error)}</p>}
    {query.data?.items.length === 0 && <p>You have no notifications.</p>}
    {query.data?.items.map(item => <article key={item.id}>
      <h2>{item.title}</h2><p>{item.message}</p><p>{new Date(item.createdAt).toLocaleString()}</p>
      {item.read ? <p>Read</p> : <button disabled={mark.isPending} onClick={() => mark.mutate(item.id)}>Mark as read</button>}
    </article>)}
    {mark.isError && <p role="alert">{message(mark.error)}</p>}
    <Pagination page={page} next={query.data?.hasNext} change={setPage} />
  </section>;
}

export function AppointmentNavigation({ user }: { user: User }) {
  const query = useQuery({ queryKey: ["appointment", "unread", user.id], queryFn: () => get<{ count: number }>("/notifications/unread-count"), refetchInterval: 15000 });
  return <>
    {user.role !== "RESEARCHER" && <a href="/appointments">{user.role === "PATIENT" ? "My appointments" : "Appointments"}</a>}
    {user.role === "PATIENT" && <a href="/waitlist">Waiting list</a>}
    <a className="appointment-bell" href="/notifications" aria-label={`Notifications${query.data ? `, ${query.data.count} unread` : ""}`}>
      <Bell size={18} aria-hidden="true" />{query.data && query.data.count > 0 && <span>{query.data.count}</span>}
    </a>
  </>;
}

export function AppointmentPage({ user, path }: { user: User; path: string }) {
  if (path === "/appointments" && user.role !== "RESEARCHER") return <Appointments role={user.role} />;
  if (path === "/notifications") return <NoticeList />;
  if (path === "/waitlist" && user.role === "PATIENT") return <WaitingList />;
  const affiliation = /^\/booking\/([\da-f-]{36})$/i.exec(path)?.[1];
  if (affiliation && user.role === "PATIENT") return <Booking affiliationId={affiliation} />;
  if (affiliation || path === "/waitlist" || path === "/appointments") return <h1>This page is unavailable for your account</h1>;
  return <h1>Page not found</h1>;
}
