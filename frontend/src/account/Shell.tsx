import { useEffect, useRef, useState, type ReactNode } from "react";
import { Link } from "react-router";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowUpRight, Bell, Building2, CalendarDays, ChevronDown, ChevronRight, ClipboardList,
  Clock3, Files, FlaskConical, HeartHandshake, LayoutDashboard, LogOut, Menu, PanelLeftClose, PanelLeftOpen,
  Settings, ShieldCheck, Stethoscope, Users, type LucideIcon } from "lucide-react";
import type { User } from "./Portal";
import { api, message, splitIdentity } from "./client";
import { Brand } from "../ui/Brand";
import { Avatar, Dialog, ErrorState, IconButton } from "../ui/primitives";

type Destination = { href: string; label: string; icon: LucideIcon };
type Section = { label: string; items: Destination[] };
export type Notice = { id: string; type: string; title: string; message: string; resourceId: string; read: boolean; createdAt: string };
export function noticeDestination(notice: Notice, role: string) {
  if (notice.type === "RESEARCH_CONSENT_REQUESTED") return "/research/participation/" + notice.resourceId;
  if (notice.type === "RESEARCH_PROPOSAL_SUBMITTED") return "/admin/research/projects/" + notice.resourceId;
  if (notice.type.startsWith("RESEARCH_") && role === "RESEARCHER") return "/research/projects/" + notice.resourceId;
  if (notice.type.startsWith("WAITLIST")) return role === "PATIENT" ? "/waitlist" : "/appointments";
  if (notice.type.startsWith("RECORD_ACCESS")) return role === "PATIENT" ? "/medical-records/access" : "/medical-records/shared";
  if (["MEDICAL_RECORD_CREATED","PRESCRIPTION_ISSUED"].includes(notice.type)) return "/medical-records/" + notice.resourceId;
  if (["BOOKING","CANCELLATION","RESCHEDULING"].includes(notice.type))
    return role === "PATIENT" ? "/appointments/" + notice.resourceId : "/appointments";
  return undefined;
}

const overview: Destination = { href: "/dashboard", label: "Dashboard", icon: LayoutDashboard };
const doctors: Destination = { href: "/discovery/doctors", label: "Find doctors", icon: Stethoscope };
const hospitals: Destination = { href: "/discovery/hospitals", label: "Hospitals", icon: Building2 };
const matching: Destination = { href: "/discovery/match", label: "Match care preferences", icon: HeartHandshake };

function sections(user: User): Section[] {
  const pending = user.profile.verification_status && user.profile.verification_status !== "APPROVED";
  if (user.role === "PATIENT") return [
    { label: "Workspace", items: [overview, { href: "/appointments", label: "My appointments", icon: CalendarDays },
      { href: "/waitlist", label: "Waiting list", icon: Clock3 }, { href: "/insurance", label: "My insurance", icon: ShieldCheck },
      { href: "/medical-records", label: "Medical records", icon: Files }, { href: "/medical-records/access", label: "Record access", icon: ShieldCheck },
      { href: "/research/participation", label: "Research participation", icon: FlaskConical }] },
    { label: "Find care", items: [doctors, hospitals, matching] },
  ];
  if (user.role === "ADMIN") return [
    { label: "Administration", items: [overview, { href: "/admin/accounts", label: "Accounts & verification", icon: Users },
      { href: "/admin/providers", label: "Provider directory", icon: Building2 }, { href: "/appointments", label: "Appointments", icon: CalendarDays }] },
    { label: "Operations", items: [
      { href: "/admin/insurance", label: "Insurance administration", icon: ShieldCheck },
      { href: "/admin/medical-records", label: "Medical record operations", icon: ClipboardList },
      { href: "/admin/research", label: "Research administration", icon: FlaskConical },
      { href: "/admin/system", label: "System operations", icon: Settings }] },
  ];
  if (user.role === "DOCTOR" && !pending) return [
    { label: "Clinical workspace", items: [overview, { href: "/appointments", label: "Appointments", icon: CalendarDays },
      { href: "/doctor/schedule", label: "Schedule & affiliations", icon: Clock3 },
      { href: "/medical-records/shared", label: "Shared records", icon: Files }] },
    { label: "Find care", items: [doctors, hospitals, matching] },
  ];
  if (user.role === "RESEARCHER" && !pending) return [
    { label: "Research workspace", items: [overview,
      { href: "/research/projects", label: "Research projects", icon: FlaskConical },
      { href: "/research/projects/new", label: "Create proposal", icon: ClipboardList },
      { href: "/research/cohorts", label: "Cohort management", icon: Users },
      { href: "/research/datasets", label: "Datasets", icon: Files },
      { href: "/research/analytics", label: "Analytics", icon: LayoutDashboard },
      { href: "/notifications", label: "Notifications", icon: Bell },
      { href: "/profile", label: "Profile", icon: Settings }] },
  ];
  return [
    { label: user.role === "RESEARCHER" ? "Research workspace" : "Workspace", items: [overview,
      ...(pending ? [{ href: "/verification", label: "Verification", icon: ShieldCheck }] : [])] },
    { label: "Find care", items: [doctors, hospitals, matching] },
  ];
}

function activePath(path: string, links: Destination[]) {
  return links.filter(item => path === item.href || path.startsWith(item.href + "/")).sort((a,b) => b.href.length-a.href.length)[0];
}

export function NotificationItem({ notice, role, onRead }: { notice: Notice; role: string; onRead?: () => void }) {
  const href = noticeDestination(notice, role);
  return <article className="notification-item" data-unread={!notice.read}>
    <span className="notification-icon"><Bell size={15} aria-hidden="true" /></span>
    <div><h2>{notice.title}</h2><p>{notice.message}</p>
      <time dateTime={notice.createdAt}>{new Date(notice.createdAt).toLocaleDateString()}</time>
      <div className="notification-links">{href && <a href={href}>View update</a>}{notice.read ? <small>Read</small> :
        onRead && <button type="button" onClick={onRead}>Mark as read</button>}</div>
    </div>
  </article>;
}

function NotificationMenu({ user }: { user: User }) {
  const [open, setOpen] = useState(false);
  const [error, setError] = useState("");
  const cache = useQueryClient();
  const unread = useQuery({ queryKey: ["appointment", "unread", user.id], refetchInterval: 15000, retry: false,
    queryFn: async () => (await api.get<{ count: number }>("/notifications/unread-count")).data });
  const recent = useQuery({ queryKey: ["appointment", "notification-preview", user.id], enabled: open, retry: false,
    refetchInterval: open ? 5000 : false,
    queryFn: async () => (await api.get<{ items: Notice[] }>("/notifications", { params: { size: 4 } })).data });
  async function mark(id: string) {
    try {
      await api.patch("/notifications/" + id + "/read");
      setError("");
      void cache.invalidateQueries({ queryKey: ["appointment"] });
    } catch (e) { setError(message(e)); }
  }
  const count = unread.data?.count ?? 0;
  return <div className="notification-menu">
    <IconButton icon={Bell} label={count ? `Notifications, ${count} unread` : "Notifications"} variant="quiet"
      aria-expanded={open} onClick={() => { setError(""); setOpen(!open); }} />
    {count > 0 && <span className="unread-dot" aria-hidden="true">{count > 99 ? "99+" : count}</span>}
    {open && <Dialog title="Notifications" close={() => setOpen(false)}>
      {recent.isPending && <p role="status">Loading notifications…</p>}
      {(recent.isError || error) && <ErrorState message={error || message(recent.error)} />}
      {recent.data?.items.length === 0 && <p>No notifications yet.</p>}
      {recent.data?.items.map(notice => <NotificationItem key={notice.id} notice={notice} role={user.role} onRead={() => void mark(notice.id)} />)}
      <a className="button button-outline" href="/notifications">View notification history</a>
    </Dialog>}
  </div>;
}

export function WorkspaceShell({ user, path, children, signOut }: {
  user: User; path: string; children: ReactNode; signOut: () => Promise<void>;
}) {
  const [drawer, setDrawer] = useState(false);
  const [collapsed, setCollapsed] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const main = useRef<HTMLElement>(null);
  const previousPath = useRef(path);
  const nav = sections(user);
  const active = activePath(path, nav.flatMap(group => group.items));
  const name = String(user.profile.full_name || user.email);
  const role = user.role === "ADMIN" ? "Administrator" : user.role.charAt(0) + user.role.slice(1).toLowerCase();

  useEffect(() => {
    if (previousPath.current === path) return;
    previousPath.current = path;
    window.scrollTo(0, 0);
    main.current?.focus({ preventScroll: true });
  }, [path]);

  function links() {
    return <nav className="workspace-nav" aria-label="Workspace navigation">{nav.map(group => <div key={group.label} className="nav-group">
      <p>{group.label}</p>
      {group.items.map(({ href, label, icon: Icon }) => <Link to={href} key={href} aria-label={label} title={label} onClick={() => setDrawer(false)}
        aria-current={href === active?.href ? (path === href ? "page" : "location") : undefined}>
        <Icon size={18} aria-hidden="true" /><span>{label}</span>
      </Link>)}</div>)}</nav>;
  }

  async function logout() {
    setBusy(true);
    try { await signOut(); }
    catch (e) { setError(message(e)); setBusy(false); }
  }

  return <div className="portal workspace" data-collapsed={collapsed}>
    <a className="skip-link" href="#main">Skip to content</a>
    <aside className="workspace-rail" aria-label="Sidebar">
      <div className="rail-brand"><Brand /></div>
      {links()}
      <div className="rail-footer">
        <a href="/" title="Public homepage"><ArrowUpRight size={18} aria-hidden="true" /><span>Public homepage</span></a>
      </div>
    </aside>
    <div className="workspace-column">
      <header className="workspace-header">
        <div className="workspace-top-left">
          <IconButton className="rail-toggle" icon={collapsed ? PanelLeftOpen : PanelLeftClose} variant="quiet"
            label={collapsed ? "Expand sidebar" : "Collapse sidebar"} aria-pressed={collapsed} onClick={() => setCollapsed(!collapsed)} />
          <IconButton className="mobile-nav-trigger" icon={Menu} variant="quiet" label="Open navigation"
            aria-expanded={drawer} onClick={() => setDrawer(true)} />
          <nav className="breadcrumbs" aria-label="Breadcrumb">
            <Link to="/dashboard">{role} workspace</Link><ChevronRight size={14} aria-hidden="true" />
            <span aria-current="page">{path === "/profile" ? "Profile" : path === "/notifications" ? "Notifications" : active?.label ??
              (path.startsWith("/booking/") ? "Book appointment" : path.startsWith("/doctor/appointments/") ? "Consultation records" : "Account")}</span>
          </nav>
        </div>
        <div className="workspace-top-right">
          <NotificationMenu user={user} />
          <details className="account-menu">
            <summary><Avatar name={name} /><span><strong>{name}</strong><small>{role}</small></span>
              <span className="sr-only">Account menu</span><ChevronDown size={15} aria-hidden="true" /></summary>
            <div className="account-popover">
              <p>{user.email}</p>
              {user.role !== "ADMIN" && <a href="/profile"><Settings size={16} aria-hidden="true" /> Profile and settings</a>}
              {splitIdentity && <a href="/account-security"><ShieldCheck size={16} aria-hidden="true" /> Account security</a>}
              <button type="button" disabled={busy} onClick={() => void logout()}><LogOut size={16} aria-hidden="true" /> Sign out</button>
            </div>
          </details>
        </div>
      </header>
      <main ref={main} id="main" className="workspace-main" tabIndex={-1}>
        {error && <ErrorState message={error} />}
        {children}
      </main>
    </div>
    {drawer && <Dialog title="Navigation" drawer close={() => setDrawer(false)}>
      <Brand />{links()}
    </Dialog>}
  </div>;
}

export function VerificationPanel({ status }: { status: string }) {
  return <div className="surface verification-panel">
    <span className="feature-icon"><ShieldCheck size={21} aria-hidden="true" /></span>
    <div><h2>Professional verification</h2>
      <p>Your verification status is {status}. Professional features require approval.</p>
      <a href="/profile">Review your profile</a>
    </div>
  </div>;
}
export function ResearchPreview() {
  return <div className="surface verification-panel"><span className="feature-icon"><FlaskConical size={21} aria-hidden="true" /></span>
    <div><h2>Research workspace</h2><p>Proposal and dataset tools open after researcher verification.</p></div>
  </div>;
}
