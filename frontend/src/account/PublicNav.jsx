import { useEffect, useRef, useState } from "react";
import { Link } from "react-router";
import {
  Building2, CalendarDays, ChevronDown, Clock3, Files, FlaskConical,
  LayoutDashboard, LogOut, Settings, ShieldCheck, Users,
} from "lucide-react";
import { dashboardRoute, roleLabel, useAuth, userDisplayName } from "./AuthContext";
import { message, splitIdentity } from "./client";
import { Avatar, Button } from "../ui/primitives";

/**
 * Builds role-specific account dropdown links.
 * @param {import("./AuthContext").User} user
 */
function roleMenuLinks(user) {
  const dashboard = { href: dashboardRoute(user.role), label: "Dashboard", icon: LayoutDashboard };
  const profile = { href: "/profile", label: "My Profile", icon: Settings };
  const pending = Boolean(user.profile?.verification_status && user.profile.verification_status !== "APPROVED");

  if (user.role === "PATIENT") {
    return [
      dashboard,
      profile,
      { href: "/appointments", label: "My appointments", icon: CalendarDays },
      { href: "/insurance", label: "My insurance", icon: ShieldCheck },
      { href: "/medical-records", label: "Medical records", icon: Files },
    ];
  }
  if (user.role === "DOCTOR") {
    return pending
      ? [dashboard, profile, { href: "/verification", label: "Verification", icon: ShieldCheck }]
      : [
          dashboard,
          profile,
          { href: "/appointments", label: "Appointments", icon: CalendarDays },
          { href: "/doctor/schedule", label: "Schedule & affiliations", icon: Clock3 },
          { href: "/medical-records/shared", label: "Shared records", icon: Files },
        ];
  }
  if (user.role === "RESEARCHER") {
    return pending
      ? [dashboard, profile, { href: "/verification", label: "Verification", icon: ShieldCheck }]
      : [
          dashboard,
          profile,
          { href: "/research/projects", label: "Research projects", icon: FlaskConical },
          { href: "/research/datasets", label: "Datasets", icon: Files },
          { href: "/research/analytics", label: "Analytics", icon: LayoutDashboard },
        ];
  }
  if (user.role === "ADMIN") {
    return [
      dashboard,
      { href: "/admin/accounts", label: "Accounts & verification", icon: Users },
      { href: "/admin/providers", label: "Provider directory", icon: Building2 },
      { href: "/admin/system", label: "System operations", icon: Settings },
    ];
  }
  return [dashboard];
}

export function PublicAccountControls({ showGuestLinks = true }) {
  const { status, user, refresh, logout } = useAuth();
  const [busy, setBusy] = useState(false);
  const [logoutError, setLogoutError] = useState("");
  const menuRef = useRef(null);

  useEffect(() => {
    function onPointerDown(event) {
      if (menuRef.current?.open && event.target instanceof Node && !menuRef.current.contains(event.target)) {
        menuRef.current.open = false;
      }
    }
    function onKeyDown(event) {
      if (event.key === "Escape" && menuRef.current?.open) {
        menuRef.current.open = false;
      }
    }
    document.addEventListener("pointerdown", onPointerDown);
    document.addEventListener("keydown", onKeyDown);
    return () => {
      document.removeEventListener("pointerdown", onPointerDown);
      document.removeEventListener("keydown", onKeyDown);
    };
  }, []);

  if (status === "loading") {
    return <span className="auth-nav-loading" role="status" aria-label="Checking session" />;
  }

  if (status === "error") {
    return (
      <div className="auth-nav-error" role="status">
        <span>Session unavailable</span>
        <Button variant="outline" onClick={() => void refresh()}>Retry</Button>
      </div>
    );
  }

  if (status === "authenticated" && user) {
    const name = userDisplayName(user);
    const role = roleLabel(user.role);
    const items = roleMenuLinks(user);

    async function handleLogout() {
      setBusy(true);
      setLogoutError("");
      try {
        await logout();
        if (menuRef.current) menuRef.current.open = false;
      } catch (error) {
        setLogoutError(message(error));
        setBusy(false);
      }
    }

    return (
      <>
        <Link className="button button-primary public-dashboard-link" to={dashboardRoute(user.role)}>
          Dashboard
        </Link>
        <details className="account-menu public-account-menu" ref={menuRef}>
          <summary aria-label={`Account menu for ${name}`}>
            <Avatar name={name} />
            <span className="public-account-summary">
              <strong>{name}</strong>
              <small>{role}</small>
            </span>
            <ChevronDown size={15} aria-hidden="true" />
          </summary>
          <div className="account-popover">
            <div className="public-popover-identity">
              <strong>{name}</strong>
              <small>{role}</small>
              <p>{user.email}</p>
            </div>
            {items.map(({ href, label, icon: Icon }) => (
              <Link key={href} to={href} onClick={() => { if (menuRef.current) menuRef.current.open = false; }}>
                <Icon size={16} aria-hidden="true" /> {label}
              </Link>
            ))}
            {splitIdentity && (
              <Link to="/account-security" onClick={() => { if (menuRef.current) menuRef.current.open = false; }}>
                <ShieldCheck size={16} aria-hidden="true" /> Account security
              </Link>
            )}
            {logoutError && <p className="auth-nav-inline-error" role="alert">{logoutError}</p>}
            <button type="button" disabled={busy} onClick={() => void handleLogout()}>
              <LogOut size={16} aria-hidden="true" /> Logout
            </button>
          </div>
        </details>
      </>
    );
  }

  if (!showGuestLinks) return null;
  return (
    <>
      <a className="header-link public-login" href="/login">Login</a>
      <a className="button button-primary" href="/register">Get started</a>
    </>
  );
}

export function PublicAccountDrawerItems({ close }) {
  const { status, user, refresh, logout } = useAuth();
  const [busy, setBusy] = useState(false);
  const [logoutError, setLogoutError] = useState("");

  if (status === "loading") {
    return <span className="auth-nav-loading auth-drawer-loading" role="status" aria-label="Checking session" />;
  }

  if (status === "error") {
    return (
      <div className="auth-drawer-error" role="status">
        <p>Could not check sign-in status.</p>
        <Button variant="outline" onClick={() => void refresh()}>Retry</Button>
      </div>
    );
  }

  if (status === "authenticated" && user) {
    const name = userDisplayName(user);
    const role = roleLabel(user.role);
    const items = roleMenuLinks(user);

    async function handleLogout() {
      setBusy(true);
      setLogoutError("");
      try {
        await logout();
        close();
      } catch (error) {
        setLogoutError(message(error));
        setBusy(false);
      }
    }

    return (
      <div className="public-drawer-account">
        <div className="public-drawer-user">
          <Avatar name={name} />
          <div>
            <strong>{name}</strong>
            <small>{role}</small>
          </div>
        </div>
        {items.map(({ href, label, icon: Icon }) => (
          <Link key={href} to={href} onClick={close}>
            <Icon size={16} aria-hidden="true" /> {label}
          </Link>
        ))}
        {splitIdentity && (
          <Link to="/account-security" onClick={close}>
            <ShieldCheck size={16} aria-hidden="true" /> Account security
          </Link>
        )}
        {logoutError && <p className="auth-nav-inline-error" role="alert">{logoutError}</p>}
        <button type="button" className="public-drawer-logout" disabled={busy} onClick={() => void handleLogout()}>
          <LogOut size={16} aria-hidden="true" /> Logout
        </button>
      </div>
    );
  }

  return (
    <>
      <a href="/login" onClick={close}>Login</a>
      <a href="/register" onClick={close}>Get started</a>
    </>
  );
}
