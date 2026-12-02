import { useState, type FormEvent } from "react";
import { useQuery } from "@tanstack/react-query";
import { api, message } from "../account/client";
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
      : await booking.submit("/appointments", { slotId, mode, reason });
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

  if (confirmation) return <section role="status">
    <h2>{appointment ? "Appointment rescheduled" : "Appointment confirmed"}</h2>
    <p>Reference <strong>{confirmation.reference}</strong></p>
    <p>{confirmation.doctorName} · {data?.specialties} · {confirmation.hospitalName}</p>
    <p>{zoned(confirmation.startsAt, confirmation.hospitalZone)} · {modeLabel(confirmation.mode)} · {money(confirmation.fee, confirmation.currency)}</p>
    <a href="/appointments">My appointments</a>
  </section>;

  return <section aria-label={appointment ? "Reschedule appointment" : "Book appointment"}>
    <h1>{appointment ? "Reschedule appointment" : "Book appointment"}</h1>
    {data && <>
      <h2>{data.doctorName}</h2>
      <p>{data.specialties} · {data.hospitalName}</p>
      <p>{money(data.fee, data.currency)} · {data.hospitalZone}</p>
    </>}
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
    {availability.isPending && <p role="status">Loading consultation slots…</p>}
    {availability.isError && <p role="alert">{message(availability.error)}</p>}
    {data && <>
      <h2>Consultation times</h2>
      {data.slots.length === 0 && <p>No slots for this date. Choose another day.</p>}
      <div className="appointment-slots" role="group" aria-label="Consultation times">
        {data.slots.map(slot => <button type="button" key={slot.id} aria-pressed={slot.id === selected?.id}
          disabled={slot.status === "BLOCKED" || slot.id === appointment?.slotId || action.isPending}
          onClick={() => { select(slot); setReview(false); action.reset(); queue.reset(); }}>
          <strong>{time(slot.startsAt, data.hospitalZone)}–{time(slot.endsAt, data.hospitalZone)}</strong>
          <span>{slot.status === "BLOCKED" || slot.status === "RESERVED_FOR_WAITLIST" ? "Unavailable" : statusLabel(slot.status)}</span>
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
      {current && canBook && mode && <>
        {!appointment && <label>Consultation mode
          <select value={mode} onChange={event => { setMode(event.target.value as Mode); setReview(false); }}>
            {modes(data.mode).map(option => <option key={option} value={option}>{modeLabel(option)}</option>)}
          </select>
        </label>}
        {!review ? <button type="button" onClick={() => setReview(true)}>Review appointment</button> :
          <form onSubmit={submit}>
            <h2>Review consultation</h2>
            <p>{data.doctorName} · {data.hospitalName}</p>
            <p>{zoned(current.startsAt, data.hospitalZone)} · {modeLabel(mode)} · {money(data.fee, data.currency)}</p>
            {!appointment && <label>Consultation reason (optional)<textarea name="reason" maxLength={500} /></label>}
            <button disabled={action.isPending}>{action.isPending ? "Confirming…" : appointment ? "Confirm reschedule" : "Confirm appointment"}</button>
          </form>}
      </>}
      {action.isError && <p role="alert">{message(action.error)}</p>}
    </>}
  </section>;
}
