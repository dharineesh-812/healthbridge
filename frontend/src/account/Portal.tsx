import { useEffect, useState, type ReactNode } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeft, ArrowRight, Eye, EyeOff, FlaskConical, ShieldCheck, Stethoscope, UserRound } from "lucide-react";
import { isAxiosError } from "axios";
import { api, isWorkspaceProvisioningError, message, readSession, splitIdentity, useToken } from "./client";
import { Brand } from "../ui/Brand";
import { ActionForm } from "../ui/ActionForm";
import { Button, EmptyState, ErrorState, IconButton, LoadingState, PageHeader, StatusBadge, SuccessToast, statusTone } from "../ui/primitives";
import { ResearchPreview, VerificationPanel, WorkspaceShell } from "./Shell";
import { AdminOverview, DoctorOverview, PatientDashboard } from "./Dashboards";
import "./portal.css";

type Profile = Record<string, string | number>;
export type User = {
  id: string;
  email: string;
  role: string;
  status: string;
  profile: Profile;
  onboardingRequired?: boolean;
};
const roles = ["patient", "doctor", "researcher"];
const fields: Record<string, string[]> = {
  patient: ["fullName", "dateOfBirth", "phone", "city"],
  doctor: [
    "fullName",
    "registrationNumber",
    "specialization",
    "experienceYears",
  ],
  researcher: ["fullName", "institution", "researchDomain"],
};
const optional = ["phone", "city", "dateOfBirth"];
const label = (s: string) =>
  s
    .replace(/([A-Z])/g, " $1")
    .replace(/_/g, " ")
    .replace(/^./, (c) => c.toUpperCase());
function ProfileFields({
  role,
  profile = {},
}: {
  role: string;
  profile?: Profile;
}) {
  return (
    <>
      {fields[role]?.map((key) => (
        <label key={key}>
          {label(key)}
          <input
            name={key}
            defaultValue={
              profile[key.replace(/[A-Z]/g, (c) => "_" + c.toLowerCase())] ?? ""
            }
            type={
              key === "experienceYears"
                ? "number"
                : key === "dateOfBirth"
                  ? "date"
                : key === "phone" ? "tel" : "text"
            }
            min={0}
            max={key === "experienceYears" ? 80 : undefined}
            required={!optional.includes(key)}
            maxLength={key === "phone" ? 32 : 120}
          />
        </label>
      ))}
    </>
  );
}
function profileData(data: FormData, role: string) {
  return Object.fromEntries(
    fields[role].map((key) => [
      key,
      key === "experienceYears" ? Number(data.get(key)) : data.get(key) || null,
    ]),
  );
}
function Access({ path }: { path: string }) {
  const role = path.split("/")[2];
  const [visible, setVisible] = useState(false);
  if (path === "/register")
    return (
      <>
        <h1>Create an account</h1>
        <p>Choose the workspace that fits how you’ll use HealthBridge.</p>
        {roles.map((r, index) => {
          const Icon = [UserRound, Stethoscope, FlaskConical][index];
          return <a className="role-choice" key={r} href={"/register/" + r} aria-label={label(r)}>
            <span className="metric-icon"><Icon size={19} aria-hidden="true" /></span>
            <span><strong>{label(r)}</strong><small>{["Find care and manage your records", "Manage consultations and care records",
              "Create a researcher profile for verification"][index]}</small></span>
            <ArrowRight size={17} aria-hidden="true" />
          </a>
        })}
        <p>Already registered? <a href="/login">Sign in</a></p>
      </>
    );
  const login = path === "/login";
  if (!login && !roles.includes(role)) return <h1>Page not found</h1>;
  if (login && splitIdentity) return <>
    <h1>Sign in</h1>
    <p>Access your HealthBridge workspace.</p>
    {location.search === "?registered=1" && <p className="inline-note" role="status">Your account is ready. Sign in to complete your profile.</p>}
    <p><a className="button button-primary" href="/api/v1/auth/start">Sign in securely <ArrowRight size={17} aria-hidden="true" /></a></p>
    <a href="/register">Create an account</a>
  </>;
  return (
    <>
      {!login && <a className="auth-back" href="/register"><ArrowLeft size={15} aria-hidden="true" /> Account types</a>}
      <h1>{login ? "Sign in" : label(role) + " registration"}</h1>
      <p>{login ? "Access your HealthBridge workspace." : "Enter your details to create a HealthBridge account."}</p>
      <ActionForm
        submit={login ? "Sign in" : "Create account"}
        onSubmit={async (data) => {
          const email = data.get("email"),
            password = data.get("password");
          if (login) {
            const r = await api.post("/auth/login", { email, password });
            useToken(r.data.accessToken);
            const next = new URLSearchParams(location.search).get("next");
            location.assign(next && /^\/booking\/[\da-f-]{36}$/i.test(next) ? next : "/dashboard");
          } else {
            await api.post("/auth/register/" + role, {
              email,
              password,
              ...(!splitIdentity ? { profile: profileData(data, role) } : {}),
            });
            location.assign("/login?registered=1");
          }
        }}
      >
        {login && location.search === "?registered=1" && (
          <p className="inline-note" role="status">Your account is ready. Sign in to continue.</p>
        )}
        <label>
          Email
          <input name="email" type="email" autoComplete="email" required />
        </label>
        <div className="password-field">
          <label htmlFor="account-password">Password</label>
          <div>
          <input id="account-password"
            type={visible ? "text" : "password"}
            name="password"
            autoComplete={login ? "current-password" : "new-password"}
            minLength={login ? 1 : 12}
            maxLength={72}
            required aria-describedby={login ? undefined : "password-guidance"}
          />
          <IconButton variant="quiet" icon={visible ? EyeOff : Eye}
            label={visible ? "Hide password" : "Show password"} onClick={() => setVisible(!visible)} />
          </div>
          {!login && <small id="password-guidance">Use at least 12 characters.</small>}
        </div>
        {!login && !splitIdentity && <ProfileFields role={role} />}
      </ActionForm>
      <a href={login ? "/register" : "/login"}>
        {login ? "Create an account" : "Sign in"}
      </a>
    </>
  );
}
function Admin() {
  const [page, setPage] = useState(0),
    [list, setList] = useState("verifications"),
    [search, setSearch] = useState(""),
    [applied, setApplied] = useState("");
  const query = useQuery({ queryKey: ["account-admin", list, page, applied], retry: false,
    queryFn: async ({ signal }) => (await api.get<Record<string, string>[]>((splitIdentity && list === "users" ? "/auth/admin/" : "/admin/") + list, { params: { page, size: 20, search: applied }, signal })).data,
  });
  const change = useMutation({
    mutationFn: async ({ row, status }: { row: Record<string, string>; status: string }) =>
      api.patch(
        (splitIdentity && list === "users" ? "/auth/admin/" : "/admin/") +
          (list === "users" ? "users" : row.role.toLowerCase() + "s") +
          "/" +
          row.id +
          "/" +
          (list === "users" ? "status" : "verification"),
        { status },
      ),
    onSuccess: () => query.refetch(),
  });
  const rows = query.data ?? [];
  return (
    <section>
      <PageHeader title="Accounts and verification" description="Review professional credentials and manage account access." />
      <form className="appointment-filters" onSubmit={event => { event.preventDefault(); setPage(0); setApplied(search.trim()); }}>
      <select
        aria-label="Account list"
        value={list}
        onChange={(e) => {
          setList(e.target.value);
          setPage(0);
        }}
      >
        <option value="verifications">Verification queue</option>
        <option value="users">All accounts</option>
      </select>
      <label>Search accounts<input type="search" maxLength={120} value={search} onChange={event => setSearch(event.target.value)} /></label>
      <Button type="submit">Search</Button>
      </form>
      {query.isPending && <LoadingState label="Loading accounts…" />}
      {(query.isError || change.isError) && <ErrorState message={message(query.error ?? change.error)} />}
      {query.isSuccess && !rows.length && <EmptyState title="No matching accounts" />}
      <div className="account-results">
      {rows.map((row) => (
        <article key={row.id}>
          <strong>{row.full_name || row.email}</strong>
          <StatusBadge tone={statusTone(row.verification_status || row.status)}>{row.verification_status || row.status}</StatusBadge>
          <p>
            {[
              row.email,
              row.role,
              row.registration_number,
              row.qualifications,
              row.specialization,
              row.institution,
              row.research_domain,
            ]
              .filter(Boolean)
              .join(" · ")}
          </p>
          <div className="appointment-actions">{row.role !== "ADMIN" &&
            (list === "users"
              ? [row.status === "ACTIVE" ? "DISABLED" : "ACTIVE"]
              : ["APPROVED", "REJECTED"]
            ).map((action) => (
              <button key={action} disabled={change.isPending} onClick={() => change.mutate({ row, status: action })}>
                {action}
              </button>
            ))}</div>
        </article>
      ))}
      </div>
      <div className="pagination">
      <button disabled={!page} onClick={() => setPage(page - 1)}>
        Previous
      </button>
      <button disabled={rows.length < 20} onClick={() => setPage(page + 1)}>
        Next
      </button>
      </div>
    </section>
  );
}
export function Portal({
  extension,
  page,
  path,
}: {
  extension?: (user: User) => ReactNode;
  page?: (user: User, path: string) => ReactNode;
  path: string;
}) {
  const publicPage = path === "/login" || path === "/register" || path.startsWith("/register/");
  const cache = useQueryClient();
  const [saved, save] = useState(false);
  const session = useQuery({ queryKey: ["session"], enabled: !publicPage,
    retry: (attempt,error) => isWorkspaceProvisioningError(error) && attempt<5, retryDelay: 1500, staleTime: 60_000,
    queryFn: readSession<User>,
  });
  useEffect(() => {
    if (publicPage) return;
    function expire() {
      cache.clear();
      location.replace(path.startsWith("/booking/") ? "/login?next=" + encodeURIComponent(path) : "/login");
    }
    if (isAxiosError(session.error) && session.error.response?.status === 401) expire();
    window.addEventListener("healthbridge:session-expired",expire);
    return () => window.removeEventListener("healthbridge:session-expired",expire);
  }, [cache,path,publicPage,session.error]);
  const user = session.data;
  const role = user?.role.toLowerCase() ?? "",
    pending =
      user?.profile.verification_status &&
      user.profile.verification_status !== "APPROVED";
  if (publicPage) return <div className="portal auth-layout">
    <header className="auth-header"><Brand /><a href="/">Back to homepage</a></header>
    <main className="auth-main" id="main">
      <div className="auth-form"><Access path={path} /></div>
      <aside className="auth-aside"><div><ShieldCheck size={24} aria-hidden="true" />
        <h2>Portfolio demonstration</h2>
        <p>Use fictional account details and synthetic documents. Patients can review who has access to their records from their workspace.</p>
      </div></aside>
    </main>
  </div>;
  if (!user) return <div className="portal auth-layout"><header className="auth-header"><Brand /></header><main className="auth-pending">
    {session.isError ? <ErrorState message={message(session.error)} retry={() => void session.refetch()} /> :
      <LoadingState label="Opening your workspace…" />}
  </main></div>;
  return (
    <WorkspaceShell user={user} path={path} signOut={async () => {
      await api.post("/auth/logout");
      useToken("");
      cache.clear();
      location.replace("/login");
    }}>
        {path === "/account-security" && splitIdentity ? (
          <>
            <PageHeader title="Account security" description="Change your password and sign in again on your devices." />
            <section className="surface profile-surface">
              <h2>Change password</h2>
              <ActionForm submit="Change password" onSubmit={async data => {
                await api.post("/auth/password", {currentPassword:data.get("currentPassword"),newPassword:data.get("newPassword")});
                useToken("");
                cache.clear();
                location.replace("/login");
              }}>
                <label>Current password<input name="currentPassword" type="password" autoComplete="current-password" required maxLength={72} /></label>
                <label>New password<input name="newPassword" type="password" autoComplete="new-password" required minLength={12} maxLength={72} /></label>
              </ActionForm>
            </section>
          </>
        ) : (path === "/profile" || user.onboardingRequired) && role !== "admin" ? (
          <>
            <PageHeader title={user.onboardingRequired ? "Complete your healthcare profile" : "Your profile"} description={user.onboardingRequired ? "Enter the details needed to activate your healthcare workspace." : "Update the details associated with your account."} />
            <section className="surface profile-surface">
            <h2>Account information</h2><p>{user.email}</p>
            <ActionForm
              submit="Save profile"
              onSubmit={async (data) => {
                save(false);
                await api.put("/" + role + "s/me", profileData(data, role));
                cache.setQueryData(["session"], (await api.get<User>("/auth/me")).data);
                save(true);
              }}
            >
              <ProfileFields role={role} profile={user.profile} />
            </ActionForm>
            <SuccessToast text={saved ? "Profile saved." : ""} />
            </section>
          </>
        ) : path === "/dashboard" && role === "researcher" && !pending ? extension?.(user) :
          path === "/dashboard" || path === "/verification" ? (
          <>
            <PageHeader title={label(role) + " dashboard"} description={role === "admin" ? "Oversee access, providers, and service operations." :
              role === "doctor" ? "Manage your consultations and clinical work." : role === "researcher" ? "Manage your profile and verification." : undefined}
              actions={role !== "admin" && <a className="button button-outline" href="/profile">Manage your profile</a>} />
            {pending && <VerificationPanel status={String(user.profile.verification_status)} />}
            {role === "patient" && <PatientDashboard user={user} />}
            {role === "researcher" && pending && <ResearchPreview />}
            {role === "admin" && <AdminOverview user={user} />}
            {role === "doctor" && !pending && <><DoctorOverview user={user} />{extension?.(user)}</>}
          </>
        ) : path === "/admin/accounts" && role === "admin" ? <Admin /> :
          page?.(user, path) ?? <PageHeader title="Page not found" actions={<a href="/dashboard">Back to dashboard</a>} />}
    </WorkspaceShell>
  );
}
