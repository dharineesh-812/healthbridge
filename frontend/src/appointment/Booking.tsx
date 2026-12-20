import { useState, type FormEvent } from "react";
import { useQuery } from "@tanstack/react-query";
import { CalendarDays, CheckCircle2 } from "lucide-react";
import { EmptyState, ErrorState, LoadingState, PageHeader, StepIndicator } from "../ui/primitives";
import { api, message } from "../account/client";
import { AppointmentCoverage } from "../insurance/AppointmentCoverage";
import { InsurancePanel, estimate } from "../insurance/InsurancePanel";
import type { Check, Selection } from "../insurance/client";
import { get, modes, modeLabel, money, statusLabel, time, today, useAppointmentAction, useBookingAttempt, zoned,
  type Appointment, type Availability, type Mode, type Slot } from "./client";

export function Booking({ affiliationId, appointment, onDone }: {
  affiliationId: string; appointment?: Appointment; onDone?: () => void;
}) {
  const [date, setDate] = useState("");
  const [page, setPage] = useState(0);
  const [selected, select] = useState<Slot>();
  const [requestedMode, setMode] = useState<Mode>();
  const [joined, setJoined] = useState("");
  const [confirmation, confirm] = useState<Appointment>();
  const [review, setReview] = useState(false);
  const [insurance, selectInsurance] = useState<Selection>();
  const [coverage, setCoverage] = useState<Check>();
  const booking = useBookingAttempt();
  const calendar = useQuery({
    queryKey: ["appointment", "slot-dates", affiliationId],
    queryFn: () => get<{ hospitalZone: string; dates: { date: string; available: number; occupied: number }[] }>(`/affiliations/${affiliationId}/slot-dates`),
    refetchInterval: 15000,
  });
  const dateOptions = calendar.data?.dates;
  const zone = calendar.data?.hospitalZone ?? appointment?.hospitalZone;
  const day = date || today(zone);
  const availability = useQuery({
    queryKey: ["appointment", "slots", affiliationId, day, page],
    queryFn: () => get<Availability>(`/affiliations/${affiliationId}/slots`, { date: day, page }),
    refetchInterval: 15000,
  });
  const data = availability.data;
  const action = useAppointmentAction(async ({ slotId, mode, reason }: { slotId: string; mode: Mode; reason?: string }) => {
    const result = appointment
      ? (await api.post<Appointment>(`/appointments/${appointment.id}/reschedule`, { slotId })).data
      : await booking.submit("/appointments", { slotId, mode, reason, ...insurance });
    confirm(result);
    onDone?.();
    return result;
  });
  const queue = useAppointmentAction(async (slotId: string) => {
    await api.post(`/slots/${slotId}/waitlist`);
    setJoined(slotId);
  });
  const current = data?.slots.find(slot => slot.id === selected?.id);
  const mode = appointment?.mode ?? (data && requestedMode && modes(data.mode).includes(requestedMode) ? requestedMode : data && modes(data.mode)[0]);
  const canBook = current?.status === "AVAILABLE" && mode && data && modes(data.mode).includes(mode);

  function chooseDate(next: string) {
    setDate(next);
    setPage(0);
    select(undefined);
    setReview(false);
    action.reset();
    queue.reset();
  }

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!current || !canBook || !mode || action.isPending) return;
    const reason = String(new FormData(event.currentTarget).get("reason") || "").trim() || undefined;
    action.mutate({ slotId: current.id, mode, reason });
  }

  if (confirmation) return <section className="surface booking-confirmation" role="status">
    <span className="metric-icon"><CheckCircle2 size={21} aria-hidden="true" /></span>
    <h2>{appointment ? "Appointment rescheduled" : "Appointment confirmed"}</h2>
    <p>Reference <strong>{confirmation.reference}</strong></p>
    <p>{confirmation.doctorName} · {data?.specialties} · {confirmation.hospitalName}</p>
    <p>{zoned(confirmation.startsAt, confirmation.hospitalZone)} · {modeLabel(confirmation.mode)} · {money(confirmation.fee, confirmation.currency)}</p>
    <AppointmentCoverage appointmentId={confirmation.id} />
    <a href="/appointments">My appointments</a>
  </section>;

  return <section aria-label={appointment ? "Reschedule appointment" : "Book appointment"}>
    <PageHeader title={appointment ? "Reschedule appointment" : "Book appointment"}
      description={appointment ? "Choose a replacement time for your consultation." : "Choose a time, review your payment preference, and confirm your visit."} />
    <StepIndicator steps={["Provider", "Date and time", "Consultation details", "Review"]} current={review ? 3 : current ? 2 : data ? 1 : 0} />
    <div className="booking-layout">
    <div className="surface booking-fields">
    {data && <div className="booking-provider">
      <h2>{data.doctorName}</h2>
      <p>{data.specialties} · {data.hospitalName}</p>
      <p>{money(data.fee, data.currency)} · {data.hospitalZone}</p>
    </div>}
    <div className="booking-dates">
    <label>Consultation date
      <input type="date" min={today(data?.hospitalZone ?? appointment?.hospitalZone)} value={day}
        onChange={event => chooseDate(event.target.value)} />
    </label>
    {calendar.isPending && <p role="status">Loading consultation dates…</p>}
    {calendar.isError && <p role="alert">Consultation dates could not be loaded. You can still select a date above.</p>}
    {dateOptions && dateOptions.length > 0 && <label>Published consultation dates
      <select value={dateOptions.some(option => option.date === day) ? day : ""} onChange={event => chooseDate(event.target.value)}>
        <option value="">Choose a published date</option>
        {dateOptions.map(option => <option value={option.date} key={option.date}>
          {option.date} · {option.available ? `${option.available} available` : "all times occupied"}
        </option>)}
      </select>
    </label>}
    </div>
    {availability.isPending && <LoadingState label="Loading consultation slots…" />}
    {availability.isError && <ErrorState message={message(availability.error)} retry={() => void availability.refetch()} />}
    {data && <>
      <h2>Consultation times</h2>
      {data.slots.length === 0 && <EmptyState icon={CalendarDays} title="No slots for this date" detail="Choose another day to see consultation times." />}
      <div className="appointment-slots" role="group" aria-label="Consultation times">
        {data.slots.map(slot => <button type="button" key={slot.id} aria-pressed={slot.id === selected?.id}
          disabled={slot.status === "BLOCKED" || slot.id === appointment?.slotId || action.isPending}
          onClick={() => { select(slot); setReview(false); action.reset(); queue.reset(); }}>
          <strong>{time(slot.startsAt, data.hospitalZone)}–{time(slot.endsAt, data.hospitalZone)}</strong>
            <span>{slot.status === "BLOCKED" ? "Unavailable" : ["BOOKED","RESERVED_FOR_WAITLIST"].includes(slot.status) && !appointment
              ? slot.status === "BOOKED" ? "Booked · Waiting list" : "Waiting list available" : statusLabel(slot.status)}</span>
        </button>)}
      </div>
      {(page > 0 || data.slots.length === 100) && <div className="appointment-actions">
        <button disabled={!page} onClick={() => { setPage(page - 1); select(undefined); setReview(false); }}>Previous times</button>
        <button disabled={data.slots.length < 100} onClick={() => { setPage(page + 1); select(undefined); setReview(false); }}>More times</button>
      </div>}
      {selected && !canBook && !appointment && <div>
        <p>{joined === selected.id ? "You joined the waiting list." : "This time is unavailable. Choose another slot or join its waiting list when offered below."}</p>
        {current && ["BOOKED", "RESERVED_FOR_WAITLIST"].includes(current.status) && joined !== current.id &&
          <button type="button" disabled={queue.isPending} onClick={() => queue.mutate(current.id)}>Join waiting list</button>}
        {queue.isError && <p role="alert">{message(queue.error)}</p>}
      </div>}
      {selected && appointment && !canBook && <p role="status">Choose an available replacement that supports your consultation mode.</p>}
      {!appointment && mode && <div className="booking-coverage">
        {modes(data.mode).length > 1 && <label>Consultation mode
          <select aria-label="Consultation mode" value={mode} disabled={action.isPending} onChange={event => {
            setMode(event.target.value as Mode);
            selectInsurance(undefined);
            setCoverage(undefined);
            setReview(false);
          }}>
            {modes(data.mode).map(option => <option key={option} value={option}>{modeLabel(option)}</option>)}
          </select>
        </label>}
        <InsurancePanel key={affiliationId + mode} context={{ affiliationId, mode }}
          selection={insurance} onSelect={selectInsurance} onEstimate={setCoverage} />
      </div>}
      {current && canBook && mode && <>
        {!review ? <button className="button button-primary" type="button" onClick={() => setReview(true)}>Review appointment</button> :
          <form className="booking-review" onSubmit={submit}>
            <h2>Review consultation</h2>
            <p>{data.doctorName} · {data.hospitalName}</p>
            <p>{zoned(current.startsAt, data.hospitalZone)} · {modeLabel(mode)} · {money(data.fee, data.currency)}</p>
            {!appointment && <p>{insurance ? "Selected simulated insurance policy" : "Self-pay"}</p>}
            {!appointment && <label>Consultation reason (optional)<textarea name="reason" maxLength={500} /></label>}
            <button className="button button-primary" disabled={action.isPending}>{action.isPending ? "Confirming…" : appointment ? "Confirm reschedule" : "Confirm appointment"}</button>
          </form>}
      </>}
      {action.isError && <ErrorState message={message(action.error)} retry={() => void availability.refetch()} />}
    </>}
    </div>
    <aside className="surface booking-summary" aria-label="Appointment summary">
      <h2>Appointment summary</h2>
      <dl>
        <div><dt>Doctor</dt><dd>{data?.doctorName ?? appointment?.doctorName ?? "—"}</dd></div>
        <div><dt>Hospital</dt><dd>{data?.hospitalName ?? appointment?.hospitalName ?? "—"}</dd></div>
        <div><dt>Mode</dt><dd>{mode ? modeLabel(mode) : "—"}</dd></div>
        <div><dt>Consultation</dt><dd>{current && data ? zoned(current.startsAt,data.hospitalZone) : "Choose a time"}</dd></div>
        <div><dt>Consultation fee</dt><dd>{data ? money(data.fee,data.currency) : "—"}</dd></div>
        {!appointment && <><div><dt>Payment preference</dt><dd>{coverage ? coverage.providerName + " · " + coverage.maskedPolicyNumber : "Self-pay"}</dd></div>
          <div><dt>Estimated patient expense</dt><dd>{coverage ? estimate(coverage.estimatedPatientAmount,coverage.currency) :
            data ? money(data.fee,data.currency) : "—"}</dd></div></>}
      </dl>
    </aside>
    </div>
  </section>;
}
