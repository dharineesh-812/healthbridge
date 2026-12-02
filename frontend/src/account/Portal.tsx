import { useEffect, useState, type FormEvent, type ReactNode } from "react";
import { api, message, renew, useToken } from "./client";
import "./portal.css";

type Profile = Record<string, string | number>;
export type User = {
  id: string;
  email: string;
  role: string;
  status: string;
  profile: Profile;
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
                  : "text"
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
export function ActionForm({
  children,
  onSubmit,
  submit,
}: {
  children: ReactNode;
  onSubmit: (data: FormData) => Promise<void>;
  submit: string;
}) {
  const [busy, loading] = useState(false),
    [error, fail] = useState("");
  async function send(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    loading(true);
    fail("");
    try {
      await onSubmit(data);
    } catch (e) {
      fail(message(e));
    } finally {
      loading(false);
    }
  }
  return (
    <form onSubmit={send}>
      {children}
      {error && <p role="alert">{error}</p>}
      <button className="button button-primary" disabled={busy}>
        {busy ? "Working…" : submit}
      </button>
    </form>
  );
}
function Access({ path }: { path: string }) {
  const role = path.split("/")[2];
  if (path === "/register")
    return (
      <>
        <h1>Create an account</h1>
        {roles.map((r) => (
          <a className="button button-outline" key={r} href={"/register/" + r}>
            {label(r)}
          </a>
        ))}
      </>
    );
  const login = path === "/login";
  if (!login && !roles.includes(role)) return <h1>Page not found</h1>;
  return (
    <>
      <h1>{login ? "Sign in" : label(role) + " registration"}</h1>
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
              profile: profileData(data, role),
            });
            location.assign("/login?registered=1");
          }
        }}
      >
        {login && location.search === "?registered=1" && (
          <p>Your account is ready. Sign in to continue.</p>
        )}
        <label>
          Email
          <input name="email" type="email" autoComplete="email" required />
        </label>
        <label>
          Password
          <input
            type="password"
            name="password"
            autoComplete={login ? "current-password" : "new-password"}
            minLength={login ? 1 : 12}
            maxLength={72}
            required
          />
        </label>
        {!login && <ProfileFields role={role} />}
      </ActionForm>
      <a href={login ? "/register" : "/login"}>
        {login ? "Create an account" : "Sign in"}
      </a>
    </>
  );
}
function Admin() {
  const [rows, setRows] = useState<Record<string, string>[]>([]),
    [page, setPage] = useState(0),
    [list, setList] = useState("verifications"),
    [error, fail] = useState("");
  const load = () =>
    api
      .get("/admin/" + list, { params: { page, size: 20 } })
      .then((r) => setRows(r.data))
      .catch((e) => fail(message(e)));
  useEffect(() => {
    void load();
  }, [page, list]);
  async function decide(row: Record<string, string>, status: string) {
    try {
      await api.patch(
        "/admin/" +
          (list === "users" ? "users" : row.role.toLowerCase() + "s") +
          "/" +
          row.id +
          "/" +
          (list === "users" ? "status" : "verification"),
        { status },
      );
      await load();
    } catch (e) {
      fail(message(e));
    }
  }
  return (
    <section>
      <h2>Account administration</h2>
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
      {error && <p role="alert">{error}</p>}
      {rows.length === 0 && <p>No accounts on this page.</p>}
      {rows.map((row) => (
        <article key={row.id}>
          <strong>{row.full_name || row.email}</strong>
          <p>
            {[
              row.email,
              row.role,
              row.status,
              row.verification_status,
              row.registration_number,
              row.qualifications,
              row.specialization,
              row.institution,
              row.research_domain,
            ]
              .filter(Boolean)
              .join(" · ")}
          </p>
          {row.role !== "ADMIN" &&
            (list === "users"
              ? [row.status === "ACTIVE" ? "DISABLED" : "ACTIVE"]
              : ["APPROVED", "REJECTED"]
            ).map((action) => (
              <button key={action} onClick={() => void decide(row, action)}>
                {action}
              </button>
            ))}
        </article>
      ))}
      <button disabled={!page} onClick={() => setPage(page - 1)}>
        Previous
      </button>
      <button disabled={rows.length < 20} onClick={() => setPage(page + 1)}>
        Next
      </button>
    </section>
  );
}
export function Portal({
  extension,
  page,
  navigation,
}: {
  extension?: (user: User) => ReactNode;
  page?: (user: User, path: string) => ReactNode;
  navigation?: (user: User) => ReactNode;
}) {
  const path = location.pathname,
    publicPage = path === "/login" || path.startsWith("/register");
  const [user, setUser] = useState<User>(),
    [error, fail] = useState(""),
    [saved, save] = useState(false);
  useEffect(() => {
    if (publicPage) return;
    renew()
      .then(() => api.get("/auth/me"))
      .then((r) => setUser(r.data))
      .catch(() => location.replace(path.startsWith("/booking/") ? "/login?next=" + encodeURIComponent(path) : "/login"));
  }, [path, publicPage]);
  const role = user?.role.toLowerCase() ?? "",
    pending =
      user?.profile.verification_status &&
      user.profile.verification_status !== "APPROVED";
  return (
    <div className="portal">
      <header>
        <a href="/">HealthBridge</a>
        {user && (
          <nav>
            <a href="/dashboard">Dashboard</a>
            {role !== "admin" && <a href="/profile">Profile</a>}
            {navigation?.(user)}
            <button
              onClick={() =>
                api
                  .post("/auth/logout")
                  .then(() => {
                    useToken("");
                    location.replace("/login");
                  })
                  .catch((e) => fail(message(e)))
              }
            >
              Sign out
            </button>
          </nav>
        )}
      </header>
      <main>
        {error && <p role="alert">{error}</p>}
        {publicPage ? (
          <Access path={path} />
        ) : !user ? (
          <p>Loading account…</p>
        ) : path === "/profile" && role !== "admin" ? (
          <>
            <h1>Your profile</h1>
            <ActionForm
              submit="Save profile"
              onSubmit={async (data) => {
                await api.put("/" + role + "s/me", profileData(data, role));
                setUser((await api.get("/auth/me")).data);
                save(true);
              }}
            >
              <ProfileFields role={role} profile={user.profile} />
            </ActionForm>
            {saved && <p role="status">Profile saved.</p>}
          </>
        ) : path === "/dashboard" || path === "/verification" ? (
          <>
            <h1>{label(role)} dashboard</h1>
            <p>
              {user.profile.full_name} · {user.email}
            </p>
            {pending && (
              <section>
                <h2>Professional verification</h2>
                <p>
                  Your verification status is {user.profile.verification_status}
                  . Professional features require approval.
                </p>
                <a href="/profile">Review your profile</a>
              </section>
            )}
            {role === "admin" && <Admin />}
            {role !== "admin" && <a href="/profile">Manage your profile</a>}
            {!pending && extension?.(user)}
          </>
        ) : (
          page?.(user, path) ?? <h1>Page not found</h1>
        )}
      </main>
    </div>
  );
}
