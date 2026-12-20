import { useQuery } from "@tanstack/react-query";
import { ArrowRight, CalendarDays, ClipboardList, Clock3, Files, FileUp, FlaskConical, Settings, ShieldCheck, Stethoscope, Users, type LucideIcon } from "lucide-react";
import { api, message } from "./client";
import type { User } from "./Portal";
import type { Notice } from "./Shell";
import { noticeDestination } from "./Shell";
import { Avatar, EmptyState, ErrorState, LoadingState, MetricCard, SectionHeader, StatusBadge, statusTone } from "../ui/primitives";
import { modeLabel, statusLabel, zoned, type Appointment, type Page } from "../appointment/client";
import type { Check, Policy } from "../insurance/client";
import type { Card } from "../medical/client";

const read = async <T,>(path: string, params?: object, signal?: AbortSignal) => (await api.get<T>(path, { params, signal })).data;
function useOverview<T>(user: User, path: string, params?: object) {
  return useQuery({ queryKey: ["overview", user.id, path, params], retry: false, staleTime: 20_000,
    queryFn: ({ signal }) => read<T>(path, params, signal) });
}
function dateLabel() {
  return new Intl.DateTimeFormat(undefined, { weekday: "long", month: "long", day: "numeric" }).format(new Date());
}
const count = <T,>(page?: Page<T>) => page ? `${page.items.length}${page.hasNext ? "+" : ""}` : "—";

function Shortcut({ href, title, description, icon: Icon }: { href: string; title: string; description: string; icon: LucideIcon }) {
  return <a href={href} className="shortcut"><span className="metric-icon"><Icon size={19} aria-hidden="true" /></span>
    <span><strong>{title}</strong><small>{description}</small></span><ArrowRight size={17} aria-hidden="true" /></a>;
}

export function PatientDashboard({ user }: { user: User }) {
  const upcoming = useOverview<Page<Appointment>>(user, "/appointments/me", { group: "UPCOMING", size: 100 });
  const policy = useOverview<Page<Policy>>(user, "/insurance/policies/me", { size: 100 });
  const summary = useOverview<{ records: number; pending_requests: number }>(user, "/medical-records/summary");
  const records = useOverview<Page<Card>>(user, "/medical-records/me", { size: 3 });
  const notices = useOverview<Page<Notice>>(user, "/notifications", { size: 4 });
  const checks = useOverview<Page<Check>>(user, "/insurance/eligibility/me", { size: 1 });
  const next = upcoming.data?.items[0];
  const firstName = String(user.profile.full_name ?? "").trim().split(/\s+/)[0];
  const activePolicies = policy.data?.items.filter(item => item.policyStatus === "ACTIVE").length;
  const activity = [...(notices.data?.items ?? []).map(notice => ({
    id: notice.id, text: notice.title, date: notice.createdAt, href: noticeDestination(notice, user.role),
  })), ...(checks.data?.items ?? []).map(check => ({
    id: check.id, text: "Insurance check at " + check.hospitalName, date: check.checkedAt, href: "/insurance/history",
  }))].sort((left,right) => Date.parse(right.date) - Date.parse(left.date)).slice(0,4);

  return <>
    <section className="dashboard-welcome" aria-label="Welcome">
      <div><p><Clock3 size={15} aria-hidden="true" />{dateLabel()}</p>
        <h2>{firstName ? "Welcome, " + firstName : "Welcome back"}</h2>
        <p>Manage your appointments, coverage, and medical records.</p>
      </div>
      <a className="button button-primary" href="/discovery/doctors"><CalendarDays size={18} aria-hidden="true" /> Book appointment <ArrowRight size={16} aria-hidden="true" /></a>
    </section>
    <div className="metrics-grid" aria-label="Care overview">
      <MetricCard href="/appointments" icon={CalendarDays} label="Upcoming appointments" value={count(upcoming.data)} />
      <MetricCard href="/insurance" icon={ShieldCheck} label="Active policies" value={activePolicies === undefined ? "—" : activePolicies + (policy.data?.hasNext ? "+" : "")} />
      <MetricCard href="/medical-records" icon={Files} label="Medical records" value={summary.data?.records ?? "—"} />
      <MetricCard href="/medical-records/access" icon={Users} label="Pending record requests" value={summary.data?.pending_requests ?? "—"} />
    </div>
    {(summary.isError || policy.isError) && <p className="inline-note" role="status">Some overview totals are temporarily unavailable.</p>}
    <div className="dashboard-grid">
      <section className="surface dashboard-panel">
        <SectionHeader title="Next appointment" action={<a href="/appointments">View all <ArrowRight size={15} aria-hidden="true" /></a>} />
        {upcoming.isPending && <LoadingState label="Loading upcoming appointments…" />}
        {upcoming.isError && <ErrorState message={message(upcoming.error)} retry={() => void upcoming.refetch()} />}
        {upcoming.isSuccess && !next && <EmptyState icon={CalendarDays} title="No upcoming appointments"
          detail="Your next consultation will appear here." action={<a href="/discovery/doctors">Find a doctor</a>} />}
        {next && <div className="next-appointment"><Avatar name={next.doctorName} />
          <div><h3>{next.doctorName}</h3><p>{next.hospitalName}</p>
            <p>{zoned(next.startsAt,next.hospitalZone)} · {modeLabel(next.mode)}</p>
            <a href={"/appointments/" + next.id}>View appointment</a></div>
          <StatusBadge tone={statusTone(next.status)}>{statusLabel(next.status)}</StatusBadge>
        </div>}
      </section>
      <section className="surface dashboard-panel">
        <SectionHeader title="Quick actions" />
        <Shortcut href="/discovery/doctors" title="Find a doctor" description="Search verified providers" icon={Stethoscope} />
        <Shortcut href="/insurance" title="Check insurance" description="Manage and compare policies" icon={ShieldCheck} />
        <Shortcut href="/medical-records?create=1" title="Upload a medical record" description="Add a document to your history" icon={FileUp} />
        <Shortcut href="/research/participation" title="Manage research participation" description="Review invitations and consent" icon={FlaskConical} />
      </section>
      <section className="surface dashboard-panel">
        <SectionHeader title="Recent medical records" action={<a href="/medical-records/history">History <ArrowRight size={15} aria-hidden="true" /></a>} />
        {records.isPending && <LoadingState label="Loading recent records…" />}
        {records.isError && <ErrorState message={message(records.error)} />}
        {records.data?.items.length === 0 && <EmptyState icon={Files} title="Your history is ready" detail="Add your first document to get started." />}
        {records.data?.items.map(record => <a key={record.id} className="activity-row" href={"/medical-records/" + record.id}>
          <Files size={17} aria-hidden="true" /><span><strong>{record.title}</strong><small>{record.categoryName} · {record.recordDate}</small></span>
        </a>)}
      </section>
      <section className="surface dashboard-panel">
        <SectionHeader title="Recent activity" action={<a href="/notifications">Notifications <ArrowRight size={15} aria-hidden="true" /></a>} />
        {(notices.isPending || checks.isPending) && !activity.length && <LoadingState label="Loading recent activity…" />}
        {(notices.isError || checks.isError) && <p className="inline-note" role="status">Some recent activity is temporarily unavailable.</p>}
        {notices.isSuccess && checks.isSuccess && !activity.length &&
          <EmptyState icon={Clock3} title="You’re all caught up" detail="Care updates and eligibility checks will appear here." />}
        {activity.map(item => <div key={item.id} className="activity-row"><Clock3 size={17} aria-hidden="true" />
          <span>{item.href ? <a href={item.href}>{item.text}</a> : <strong>{item.text}</strong>}
            <small>{new Date(item.date).toLocaleDateString()}</small></span></div>)}
      </section>
    </div>
  </>;
}

export function DoctorOverview({ user }: { user: User }) {
  const today = useOverview<Page<Appointment>>(user, "/doctors/me/appointments", { group: "TODAY", size: 100 });
  const upcoming = useOverview<Page<Appointment>>(user, "/doctors/me/appointments", { group: "UPCOMING", size: 100 });
  const completed = useOverview<Page<Appointment>>(user, "/doctors/me/appointments", { group: "COMPLETED", size: 100 });
  const checkedIn = today.data?.items.filter(item => item.status === "CHECKED_IN").length;
  return <>
    <div className="metrics-grid">
      <MetricCard href="/appointments?view=TODAY" label="Today's appointments" value={count(today.data)} icon={CalendarDays} />
      <MetricCard href="/appointments" label="Upcoming consultations" value={count(upcoming.data)} icon={Clock3} />
      <MetricCard href="/appointments?view=TODAY" label="Checked in today" value={checkedIn === undefined ? "—" : checkedIn + (today.data?.hasNext ? "+" : "")} icon={Stethoscope} />
      <MetricCard href="/appointments?view=PAST" label="Completed consultations" value={count(completed.data)} icon={ClipboardList} />
    </div>
    {(today.isError || upcoming.isError || completed.isError) && <p className="inline-note" role="status">Some appointment totals are temporarily unavailable.</p>}
    <div className="dashboard-shortcuts">
      <Shortcut href="/doctor/schedule" title="Manage schedule" description="Consultation windows, affiliations, and leave" icon={CalendarDays} />
      <Shortcut href="/medical-records/shared" title="Shared records" description="Patient-authorized access" icon={Files} />
    </div>
  </>;
}
export function AdminOverview({ user }: { user: User }) {
  const appointments = useOverview<{ counts: Record<string, number> }>(user, "/admin/appointments", { size: 1 });
  const storage = useOverview<{ status: string }>(user, "/admin/storage/health");
  return <>
    <div className="metrics-grid admin-metrics">
      <MetricCard href="/appointments" label="Confirmed appointments" value={appointments.data?.counts.CONFIRMED ?? (appointments.data ? 0 : "—")} icon={CalendarDays} />
      <MetricCard href="/appointments" label="Completed consultations" value={appointments.data?.counts.COMPLETED ?? (appointments.data ? 0 : "—")} icon={ClipboardList} />
      <MetricCard href="/admin/medical-records" label="Private storage" value={storage.data?.status === "UP" ? "Healthy" : storage.data?.status === "DOWN" ? "Unavailable" : "—"} icon={Files} />
    </div>
    {(appointments.isError || storage.isError) && <p className="inline-note" role="status">Some operational metrics are temporarily unavailable.</p>}
    <section className="surface dashboard-panel"><SectionHeader title="Manage HealthBridge" /><div className="dashboard-shortcuts">
      <Shortcut href="/admin/accounts" title="Accounts and verification" description="Review credentials and user access" icon={Users} />
      <Shortcut href="/admin/providers" title="Manage providers" description="Hospitals, specialties, and affiliations" icon={Stethoscope} />
      <Shortcut href="/admin/insurance" title="Insurance administration" description="Provider configuration and eligibility activity" icon={ShieldCheck} />
      <Shortcut href="/admin/medical-records" title="Medical record operations" description="Storage, categories, and audit totals" icon={Files} />
      <Shortcut href="/admin/research" title="Research oversight" description="Review proposals, releases, and audit events" icon={FlaskConical} />
      <Shortcut href="/admin/system" title="Infrastructure health" description="Monitor services and event delivery" icon={Settings} />
    </div></section>
  </>;
}
