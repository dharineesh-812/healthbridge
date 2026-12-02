import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { api, message } from "../account/client";
import { ActionForm } from "../account/Portal";
export type Row = Record<string, string | number | boolean>;
export const value = (r: Row, key: string) => String(r[key] ?? "");
export function Records({
  path,
  children,
}: {
  path: string;
  children: (rows: Row[]) => React.ReactNode;
}) {
  const q = useQuery({
    queryKey: [path],
    queryFn: async () => (await api.get<Row[]>(path)).data,
  });
  if (q.isLoading) return <p>Loading…</p>;
  if (q.error) return <p role="alert">{message(q.error)}</p>;
  return <>{children(q.data ?? [])}</>;
}
export function Options({
  rows,
  field = "name",
}: {
  rows: Row[];
  field?: string;
}) {
  return (
    <>
      {rows.map((r) => (
        <option key={value(r, "id")} value={value(r, "id")}>
          {value(r, field)}
        </option>
      ))}
    </>
  );
}
function RemoteOptions({ path }: { path: string }) {
  const q = useQuery({
    queryKey: [path],
    queryFn: async () => (await api.get<Row[]>(path)).data,
  });
  if (q.error) return <option disabled>{message(q.error)}</option>;
  return q.data ? (
    <Options rows={q.data} />
  ) : (
    <option disabled>Loading…</option>
  );
}
function Cards({ rows }: { rows: Row[] }) {
  return (
    <>
      {!rows.length && <p>No matching providers.</p>}
      {rows.map((r) => (
        <article key={value(r, "affiliation_id")}>
          <h2>
            <a href={"/discovery/doctors/" + r.doctor_id}>
              {value(r, "doctor_name")}
            </a>
          </h2>
          <p>
            {value(r, "specialties")} · {r.experience_years} years
          </p>
          <a href={"/discovery/hospitals/" + r.hospital_id}>
            {value(r, "hospital_name")}
          </a>
          <p>
            {value(r, "city")} · ₹{r.fee} · {value(r, "mode")} ·{" "}
            {value(r, "languages")}
          </p>
        </article>
      ))}
    </>
  );
}
function Filters({ doctors }: { doctors: boolean }) {
  return (
    <>
      <label>
        Name
        <input name="name" />
      </label>
      <label>
        City
        <input name="city" />
      </label>
      <label>
        Specialty
        <select name="specialty">
          <option value="">Any specialty</option>
          <RemoteOptions path="/specializations" />
        </select>
      </label>
      {doctors && (
        <>
          <label>
            Hospital
            <select name="hospital">
              <option value="">Any hospital</option>
              <RemoteOptions path="/hospitals?size=100" />
            </select>
          </label>
          <label>
            Minimum fee
            <input type="number" min="0" name="minFee" />
          </label>
          <label>
            Maximum fee
            <input type="number" min="0" name="maxFee" />
          </label>
          <label>
            Minimum years of experience
            <input type="number" min="0" name="experience" />
          </label>
          <label>
            Consultation mode
            <Mode />
          </label>
          <label>
            Language
            <input name="language" />
          </label>
          <label>
            Consultation date
            <input type="date" name="date" />
          </label>
        </>
      )}
      <label>
        Sort by
        <select name="sort">
          <option value="name">Name</option>
          {doctors ? (
            <>
              <option value="fee">Fee</option>
              <option value="experience">Experience</option>
            </>
          ) : (
            <option value="city">City</option>
          )}
        </select>
      </label>
    </>
  );
}
export function Mode({
  name = "mode",
  initial = "",
  required = false,
}: {
  name?: string;
  initial?: string;
  required?: boolean;
}) {
  return (
    <select name={name} defaultValue={initial} required={required}>
      {!required && <option value="">Any mode</option>}
      <option value="IN_PERSON">In person</option>
      <option value="VIDEO">Video</option>
      <option value="BOTH">Both</option>
    </select>
  );
}
function Search({ type }: { type: string }) {
  const [params, filter] = useState(""),
    [page, turn] = useState(0);
  return (
    <>
      <h1>Find {type}</h1>
      <ActionForm
        submit="Search"
        onSubmit={async (d) => {
          filter(
            new URLSearchParams(
              Object.entries(Object.fromEntries(d)).filter(
                ([, v]) => v !== "",
              ) as string[][],
            ).toString(),
          );
          turn(0);
        }}
      >
        <Filters doctors={type === "doctors"} />
      </ActionForm>
      <Records path={"/" + type + "?size=12&page=" + page + "&" + params}>
        {(rows) => (
          <>
            {type === "doctors" ? (
              <Cards rows={rows} />
            ) : (
              <>
                {!rows.length && <p>No matching hospitals.</p>}
                {rows.map((r) => (
                  <article key={value(r, "id")}>
                    <h2>
                      <a href={"/discovery/hospitals/" + r.id}>
                        {value(r, "name")}
                      </a>
                    </h2>
                    <p>
                      {value(r, "city")} · {value(r, "address")}
                    </p>
                  </article>
                ))}
              </>
            )}
            <button disabled={!page} onClick={() => turn(page - 1)}>
              Previous
            </button>
            <button disabled={rows.length < 12} onClick={() => turn(page + 1)}>
              Next
            </button>
          </>
        )}
      </Records>
    </>
  );
}
type Match = {
  results: { provider: Row; score: number | null; explanation: string[] }[];
  suggestedSpecialties: string[];
  urgentNotice: boolean;
  total: number;
};
function Matching() {
  const [result, set] = useState<Match>(),
    [page, turn] = useState(0),
    [query, save] = useState<object>(),
    [error, fail] = useState("");
  async function run(body: object, p: number) {
    try {
      const r = await api.post<Match>(
        "/discovery/match?page=" + p + "&size=12",
        body,
      );
      set(r.data);
      turn(p);
      fail("");
    } catch (e) {
      fail(message(e));
    }
  }
  return (
    <>
      <h1>Match care preferences</h1>
      <p>
        Find specialties and providers for care navigation. These suggestions do
        not provide a diagnosis.
      </p>
      <ActionForm
        submit="Find matches"
        onSubmit={async (d) => {
          const pref = Object.fromEntries(
            [...d].filter(
              ([k, v]) =>
                !["requirement", "requiredCity", "requiredFee"].includes(k) &&
                v !== "",
            ),
          );
          const body = {
            requirement: d.get("requirement"),
            preferences: pref,
            required: {
              city: d.get("requiredCity") || null,
              maxFee: d.get("requiredFee") || null,
            },
          };
          save(body);
          await run(body, 0);
        }}
      >
        <label>
          What are you looking for?
          <textarea name="requirement" maxLength={500} />
        </label>
        <label>
          Required city
          <input name="requiredCity" />
        </label>
        <label>
          Required fee ceiling
          <input type="number" min="0" name="requiredFee" />
        </label>
        <label>
          Preferred specialty
          <select name="specialty">
            <option value="">Suggest from description</option>
            <RemoteOptions path="/specializations" />
          </select>
        </label>
        <label>
          Preferred city
          <input name="city" />
        </label>
        <label>
          Preferred fee ceiling
          <input name="maxFee" type="number" min="1" />
        </label>
        <label>
          Preferred experience (years)
          <input name="experience" type="number" min="1" />
        </label>
        <label>
          Preferred consultation mode
          <Mode />
        </label>
        <label>
          Preferred date
          <input type="date" name="date" />
        </label>
        <label>
          Preferred language
          <input name="language" />
        </label>
      </ActionForm>
      {error && <p role="alert">{error}</p>}
      {result && (
        <section>
          <h2>Matches ({result.total})</h2>
          {result.urgentNotice && (
            <p role="alert">
              For a possible emergency, contact local emergency services. A
              directory search cannot assess urgency.
            </p>
          )}
          <p>{result.suggestedSpecialties.join(", ")}</p>
          {result.results.map((m) => (
            <div key={value(m.provider, "affiliation_id")}>
              <Cards rows={[m.provider]} />
              <strong>
                {m.score === null
                  ? "No preferences scored"
                  : m.score + "% preference match"}
              </strong>
              <ul>
                {m.explanation.map((e) => (
                  <li key={e}>{e}</li>
                ))}
              </ul>
            </div>
          ))}
          <button
            disabled={!page}
            onClick={() => query && run(query, page - 1)}
          >
            Previous
          </button>
          <button
            disabled={(page + 1) * 12 >= result.total}
            onClick={() => query && run(query, page + 1)}
          >
            Next
          </button>
        </section>
      )}
    </>
  );
}
function Details({ type, id }: { type: string; id: string }) {
  if (type === "doctors")
    return (
      <>
        <h1>Doctor details</h1>
        <Records path={"/doctors/" + id}>
          {(rows) => (
            <>
              <p>{rows[0] && value(rows[0], "bio")}</p>
              {rows[0]?.qualifications && <p>{value(rows[0], "qualifications")}</p>}
              <Cards rows={rows} />
              {rows.map((row) => <p key={value(row, "affiliation_id")}>
                <a className="button button-primary" href={"/booking/" + row.affiliation_id}>
                  Book Appointment at {value(row, "hospital_name")}
                </a>
              </p>)}
            </>
          )}
        </Records>
        <h2>Consultation schedules</h2>
        <Records path={"/doctors/" + id + "/schedules"}>
          {(rows) => (
            <>
              {!rows.length && <p>No published schedules.</p>}
              {rows.map((r) => (
                <article key={value(r, "id")}>
                  {value(r, "hospital_name")} ·{" "}
                  {
                    ["", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"][
                      Number(r.weekday)
                    ]
                  }{" "}
                  {value(r, "start_time")}–{value(r, "end_time")} (
                  {value(r, "schedule_zone")}) · {r.duration_minutes} minutes
                  <p>{r.leave_dates ? "Leave: " + r.leave_dates : ""}</p>
                </article>
              ))}
            </>
          )}
        </Records>
      </>
    );
  return (
    <>
      <h1>Hospital details</h1>
      <Hospital id={id} />
      <h2>Affiliated doctors</h2>
      <Records path={"/hospitals/" + id + "/doctors"}>
        {(rows) => <Cards rows={rows} />}
      </Records>
    </>
  );
}
function Hospital({ id }: { id: string }) {
  const q = useQuery({
    queryKey: ["hospital", id],
    queryFn: async () => (await api.get<Row>("/hospitals/" + id)).data,
  });
  return q.data ? (
    <article>
      <h2>{value(q.data, "name")}</h2>
      <p>
        {value(q.data, "address")} · {value(q.data, "city")} ·{" "}
        {value(q.data, "zone")}
      </p>
      <p>
        {value(q.data, "hospital_type")} · {value(q.data, "description")}
      </p>
      <p>
        {[
          q.data.contact_email,
          q.data.contact_phone,
          q.data.latitude,
          q.data.longitude,
        ]
          .filter((v) => v != null)
          .join(" · ")}
      </p>
    </article>
  ) : (
    <p>{q.error ? message(q.error) : "Loading…"}</p>
  );
}
export function Directory() {
  const [, , type = "doctors", id] = location.pathname.split("/");
  return (
    <div className="portal">
      <header>
        <a href="/">HealthBridge</a>
        <nav>
          <a href="/discovery/doctors">Doctors</a>
          <a href="/discovery/hospitals">Hospitals</a>
          <a href="/discovery/match">Match preferences</a>
          <a href="/dashboard">My account</a>
        </nav>
      </header>
      <main>
        {type === "match" ? (
          <Matching />
        ) : !["doctors", "hospitals"].includes(type) ? (
          <h1>Page not found</h1>
        ) : id ? (
          <Details type={type} id={id} />
        ) : (
          <Search type={type} />
        )}
      </main>
    </div>
  );
}
