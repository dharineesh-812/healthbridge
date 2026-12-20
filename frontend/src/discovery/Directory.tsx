import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowRight, Building2, CalendarDays, MapPin, Menu, Search as SearchIcon, SlidersHorizontal, Stethoscope, X } from "lucide-react";
import { Link } from "react-router";
import { api, message, readSession } from "../account/client";
import { ActionForm } from "../ui/ActionForm";
import "../account/portal.css";
import "../insurance/insurance.css";
import { InsurancePanel } from "../insurance/InsurancePanel";
import { modes, modeLabel, money, type Mode } from "../appointment/client";
import { Brand } from "../ui/Brand";
import { Avatar, Button, Dialog, EmptyState, ErrorState, IconButton, LoadingState, PageHeader, Pagination, StatusBadge } from "../ui/primitives";
import "./directory.css";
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
  if (q.isLoading) return <LoadingState label="Loading providers…" />;
  if (q.error) return <ErrorState message={message(q.error)} retry={() => void q.refetch()} />;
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
  if (!rows.length) return <EmptyState icon={Stethoscope} title="No matching doctors" detail="Try changing a filter or searching another location." />;
  return <div className="directory-results">{rows.map(r => {
    const doctor = value(r,"doctor_name");
    const profile = "/discovery/doctors/" + r.doctor_id;
    return <article key={value(r,"affiliation_id")} className="directory-card">
      <div className="provider-core">
        <Avatar name={doctor} />
        <div><h2><a href={profile}>{doctor}</a></h2>
          <p>{value(r,"specialties")} · {r.experience_years} years</p>
          {r.qualifications && <p>{value(r,"qualifications")}</p>}
        </div>
        <StatusBadge tone="success">Verified</StatusBadge>
      </div>
      <div className="provider-info">
        <span><Building2 size={16} aria-hidden="true" /><a href={"/discovery/hospitals/" + r.hospital_id}>{value(r,"hospital_name")}</a></span>
        <span><MapPin size={16} aria-hidden="true" />{value(r,"city")}</span>
        <span>{consultationMode(value(r,"mode"))}{r.languages ? " · " + value(r,"languages") : ""}</span>
      </div>
      <div className="provider-actions"><div><strong>{money(Number(r.fee),"INR")}</strong><small>Consultation fee</small></div>
        <a href={profile} className="button button-outline">View profile</a>
        <a href={"/booking/" + r.affiliation_id} className="button button-primary">Book appointment <ArrowRight size={15} aria-hidden="true" /></a>
      </div>
    </article>;
  })}</div>;
}
const consultationMode = (value: string) => value === "BOTH" ? "In person or video" : value === "VIDEO" ? "Video" : "In person";
const filterLabels: Record<string,string> = { name: "Name", city: "City", specialty: "Specialty", hospital: "Hospital",
  minFee: "Minimum fee", maxFee: "Maximum fee", experience: "Minimum experience", mode: "Mode", language: "Language", date: "Date" };

function FilterChoice({ name, path, label, defaultValue }: { name: string; path: string; label: string; defaultValue?: string }) {
  const options = useQuery({ queryKey: [path], queryFn: async () => (await api.get<Row[]>(path)).data });
  return <select name={name} aria-label={label} defaultValue={defaultValue}>
    <option value="">Any {label.toLowerCase()}</option>
    {defaultValue && !options.data?.some(row => value(row,"id") === defaultValue) && <option value={defaultValue}>Selected {label.toLowerCase()}</option>}
    {options.data && <Options rows={options.data} />}
    {options.isPending && <option disabled>Loading…</option>}
    {options.isError && <option disabled>Options unavailable</option>}
  </select>;
}
function Filters({ doctors, current }: { doctors: boolean; current: Record<string,string> }) {
  return (
    <>
      <label>
        City
        <input name="city" placeholder="Any city" defaultValue={current.city} />
      </label>
      <label>
        Specialty
        <FilterChoice name="specialty" path="/specializations" label="Specialty" defaultValue={current.specialty} />
      </label>
      {doctors && (
        <>
          <label>
            Hospital
            <FilterChoice name="hospital" path="/hospitals?size=100" label="Hospital" defaultValue={current.hospital} />
          </label>
          <label>
            Minimum fee
            <input type="number" min="0" name="minFee" defaultValue={current.minFee} />
          </label>
          <label>
            Maximum fee
            <input type="number" min="0" name="maxFee" defaultValue={current.maxFee} />
          </label>
          <label>
            Minimum years of experience
            <input type="number" min="0" name="experience" defaultValue={current.experience} />
          </label>
          <label>
            Consultation mode
            <Mode initial={current.mode} />
          </label>
          <label>
            Language
            <input name="language" defaultValue={current.language} />
          </label>
          <label>
            Consultation date
            <input type="date" name="date" defaultValue={current.date} />
          </label>
        </>
      )}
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
  const [filters, setFilters] = useState<Record<string,string>>({});
  const initialName = new URLSearchParams(location.search).get("name")?.trim().slice(0, 120) ?? "";
  const [name, setName] = useState(initialName);
  const [searchedName, setSearchedName] = useState(initialName);
  const [sort, setSort] = useState("name");
  const [page, turn] = useState(0);
  const [drawer, setDrawer] = useState(false);
  const doctors = type === "doctors";
  const cache = useQueryClient();
  const filterEntries = Object.entries(filters);
  const params = new URLSearchParams({ ...filters, size: "12", page: String(page), sort });
  if (searchedName) params.set("name",searchedName);
  function clear() { setFilters({}); setName(""); setSearchedName(""); setSort("name"); turn(0); }
  function filterText(key: string, val: string) {
    const path = key === "hospital" ? "/hospitals?size=100" : key === "specialty" ? "/specializations" : undefined;
    if (!path) return key === "mode" ? consultationMode(val) : val;
    return cache.getQueryData<Row[]>([path])?.find(row => value(row,"id") === val)?.name ?? "Selected";
  }
  function filterForm() {
    return <form key={JSON.stringify(filters)} className="directory-filters" aria-label="Provider filters" onSubmit={event => {
      event.preventDefault();
      const next = Object.fromEntries([...new FormData(event.currentTarget)].filter(([, data]) => String(data).trim())
        .map(([key,data]) => [key,String(data).trim()]));
      setFilters(next); setSearchedName(name.trim()); turn(0); setDrawer(false);
    }}>
      <Filters doctors={doctors} current={filters} />
      <Button type="submit" variant="primary">Apply filters</Button>
    </form>;
  }
  return <>
    <PageHeader title={"Find " + type} description={doctors ?
      "Search verified doctors and choose the consultation that suits you." : "Explore verified hospitals and their affiliated doctors."}
      actions={doctors && <a href="/discovery/match" className="button button-outline">Match care preferences</a>} />
    <div className="directory-layout">
      <aside className="surface directory-filter-panel" aria-label="Filters">
        <div className="section-title"><h2><SlidersHorizontal size={16} aria-hidden="true" /> Filters</h2>
          {(filterEntries.length > 0 || searchedName) && <button className="plain-control" type="button" onClick={clear}>Clear filters</button>}</div>
        {filterForm()}
      </aside>
      <section className="directory-content" aria-label="Search results">
        <form className="directory-search" onSubmit={event => { event.preventDefault(); setSearchedName(name.trim()); turn(0); }}>
          <label className="directory-name"><span className="sr-only">Name</span><SearchIcon size={18} aria-hidden="true" />
            <input name="name" type="search" placeholder={doctors ? "Search doctors by name" : "Search hospitals by name"}
              value={name} onChange={event => setName(event.target.value)} /></label>
          <Button type="submit" variant="primary">Search</Button>
        </form>
        <div className="directory-toolbar">
          <Button className="directory-filter-trigger" onClick={() => setDrawer(true)}>
            <SlidersHorizontal size={16} aria-hidden="true" /> Filters{filterEntries.length ? ` (${filterEntries.length})` : ""}
          </Button>
          <h2>{doctors ? "Doctors" : "Hospitals"}</h2>
          <label>Sort by<select aria-label="Sort by" value={sort} onChange={event => { setSort(event.target.value); turn(0); }}>
            <option value="name">Name</option>{doctors ? <><option value="fee">Consultation fee</option>
              <option value="experience">Experience</option></> : <option value="city">City</option>}
          </select></label>
        </div>
        {(filterEntries.length > 0 || searchedName) && <div className="filter-chips" aria-label="Active filters">
          {searchedName && <Button onClick={() => { setName("");setSearchedName("");turn(0); }}>Name · {searchedName}<X size={13} aria-hidden="true" /></Button>}
          {filterEntries.map(([key,val]) => <Button key={key} aria-label={"Remove " + filterLabels[key] + " filter"} onClick={() => {
            setFilters(Object.fromEntries(filterEntries.filter(([entry]) => entry !== key))); turn(0);
          }}>{filterLabels[key]} · {filterText(key,val)}<X size={13} aria-hidden="true" /></Button>)}
          <Button onClick={clear}>Clear filters</Button>
        </div>}
        <Records path={"/" + type + "?" + params}>
          {rows => <>
            {doctors ? <Cards rows={rows} /> : rows.length ? <div className="directory-results">{rows.map(r => (
              <article className="directory-card" key={value(r,"id")}><div className="provider-core">
                <Avatar name={value(r,"name")} icon={Building2} />
                <div><h2><a href={"/discovery/hospitals/" + r.id}>{value(r,"name")}</a></h2>
                  <p>{value(r,"city")} · {value(r,"address")}</p>{r.specialties && <p>{value(r,"specialties")}</p>}</div>
                <StatusBadge tone="success">Verified</StatusBadge>
              </div><div className="provider-actions"><a href={"/discovery/hospitals/" + r.id} className="button button-outline">View hospital <ArrowRight size={15} aria-hidden="true" /></a></div></article>
            ))}</div> : <EmptyState icon={Building2} title="No matching hospitals" detail="Try another city or specialty." />}
            <Pagination page={page} next={rows.length === 12} onPage={turn} />
          </>}
        </Records>
      </section>
    </div>
    {drawer && <Dialog title="Filters" drawer close={() => setDrawer(false)}>
      {(filterEntries.length > 0 || searchedName) && <Button onClick={clear}>Clear filters</Button>}
      <div className="directory-filter-dialog">{filterForm()}</div>
    </Dialog>}
  </>;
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
      <PageHeader title="Match care preferences" description="Compare verified providers by how closely they fit your care preferences. The score measures preference fit only." />
      <div className="surface matching-form">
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
      </div>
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
            <div className="matching-result surface" key={value(m.provider, "affiliation_id")}>
              <Cards rows={[m.provider]} />
              <StatusBadge tone="info">
                {m.score === null
                  ? "No preferences scored"
                  : m.score + "% preference match"}
              </StatusBadge>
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
        <Records path={"/doctors/" + id}>
          {rows => {
            const doctor = rows[0];
            if (!doctor) return <><PageHeader title="Doctor profile" /><EmptyState title="This doctor is currently unavailable" /></>;
            return <>
              <div className="surface provider-profile">
                <Avatar name={value(doctor,"doctor_name")} />
                <div><h1>{value(doctor,"doctor_name")}</h1><p>{value(doctor,"specialties")} · {doctor.experience_years} years of experience</p></div>
                <StatusBadge tone="success">Verified doctor</StatusBadge>
              </div>
              <div className="provider-profile-grid">
                <section className="surface"><h2>Professional profile</h2>
                  <p>{doctor.bio || "No biography published."}</p>
                  {doctor.qualifications && <p><strong>Qualifications</strong> {value(doctor,"qualifications")}</p>}
                  {doctor.languages && <p><strong>Languages</strong> {value(doctor,"languages")}</p>}
                </section>
                <section className="surface"><h2>Hospital affiliations</h2>
                  {rows.map(row => <div className="affiliation-row" key={value(row,"affiliation_id")}>
                    <h3><a href={"/discovery/hospitals/" + row.hospital_id}>{value(row,"hospital_name")}</a></h3>
                    <p>{value(row,"city")} · {consultationMode(value(row,"mode"))} · {money(Number(row.fee),"INR")}</p>
                    <Link className="button button-primary" to={"/booking/" + row.affiliation_id}>
                      Book Appointment at {value(row,"hospital_name")}
                    </Link>
                  </div>)}
                </section>
              </div>
              <DiscoveryInsurance rows={rows} />
            </>;
          }}
        </Records>
        <h2>Consultation schedules</h2>
        <Records path={"/doctors/" + id + "/schedules"}>
          {(rows) => (
            <>
              {!rows.length && <p>No published schedules.</p>}
              {rows.map((r) => (
                <article key={value(r, "id")} className="schedule-entry">
                  <CalendarDays size={16} aria-hidden="true" />
                  <div>
                  {value(r, "hospital_name")} ·{" "}
                  {
                    ["", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"][
                      Number(r.weekday)
                    ]
                  }{" "}
                  {value(r, "start_time")}–{value(r, "end_time")} (
                  {value(r, "schedule_zone")}) · {r.duration_minutes} minutes
                  <p>{r.leave_dates ? "Leave: " + r.leave_dates : ""}</p>
                  </div>
                </article>
              ))}
            </>
          )}
        </Records>
      </>
    );
  return (
    <>
      <Hospital id={id} />
      <DiscoveryInsurance hospitalId={id} />
      <h2>Affiliated doctors</h2>
      <Records path={"/hospitals/" + id + "/doctors"}>
        {(rows) => <Cards rows={rows} />}
      </Records>
    </>
  );
}
function DiscoveryInsurance({ rows = [], hospitalId }: { rows?: Row[]; hospitalId?: string }) {
  const [affiliation, setAffiliation] = useState("");
  const [chosenMode, setMode] = useState<Mode>();
  const session = useQuery({
    queryKey: ["insurance", "discovery-session"], retry: false, staleTime: 60_000,
    queryFn: async () => (await readSession<{ role: string }>()).role,
  });
  if (session.data !== "PATIENT") return null;
  if (hospitalId) return <InsurancePanel key={hospitalId} context={{ hospitalId }} />;
  if (!rows.length) return null;
  const selected = rows.find(row => row.affiliation_id === affiliation) ?? (rows.length === 1 ? rows[0] : undefined);
  const options = selected ? modes(value(selected, "mode") as Mode | "BOTH") : [];
  const mode = chosenMode && options.includes(chosenMode) ? chosenMode : options[0];
  return <div className="insurance-profile-options">
    {rows.length > 1 && <label>Hospital for insurance verification
      <select value={affiliation} onChange={event => { setAffiliation(event.target.value); setMode(undefined); }}>
        <option value="">Select a hospital</option>
        {rows.map(row => <option key={value(row, "affiliation_id")} value={value(row, "affiliation_id")}>{value(row, "hospital_name")}</option>)}
      </select>
    </label>}
    {options.length > 1 && <label>Consultation mode for insurance
      <select value={mode} onChange={event => setMode(event.target.value as Mode)}>
        {options.map(option => <option key={option} value={option}>{modeLabel(option)}</option>)}
      </select>
    </label>}
    {selected && mode && <InsurancePanel key={value(selected, "affiliation_id") + mode}
      context={{ affiliationId: value(selected, "affiliation_id"), mode }} />}
  </div>;
}
function Hospital({ id }: { id: string }) {
  const q = useQuery({
    queryKey: ["hospital", id],
    queryFn: async () => (await api.get<Row>("/hospitals/" + id)).data,
  });
  return q.data ? (
    <section className="surface hospital-profile">
      <div className="provider-profile">
        <Avatar name={value(q.data,"name")} icon={Building2} />
        <div><h1>{value(q.data, "name")}</h1><p>{value(q.data,"city")}</p></div>
        <StatusBadge tone="success">Verified hospital</StatusBadge>
      </div>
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
    </section>
  ) : (
    q.error ? <><PageHeader title="Hospital details" /><ErrorState message={message(q.error)} /></> : <LoadingState label="Loading hospital details…" />
  );
}
export function Directory() {
  const [, , type = "doctors", id] = location.pathname.split("/");
  const [menu, setMenu] = useState(false);
  const links = [["doctors","Doctors"],["hospitals","Hospitals"],["match","Match preferences"]];
  return (
    <div className="portal">
      <a className="skip-link" href="#main">Skip to content</a>
      <header className="site-header directory-header">
        <div className="shell header-content">
          <Brand />
          <nav className="header-nav" aria-label="Care discovery">
            {links.map(([key,label]) => <a key={key} className="header-link" href={"/discovery/" + key}
              aria-current={key === type ? "page" : undefined}>{label}</a>)}
          </nav>
          <div className="public-actions"><a className="button button-outline" href="/dashboard">My account</a>
            <IconButton className="public-menu" variant="quiet" icon={Menu} label="Open navigation" onClick={() => setMenu(true)} /></div>
        </div>
      </header>
      {menu && <Dialog title="Navigation" drawer close={() => setMenu(false)}>
        <nav className="public-drawer-links" aria-label="Care discovery">
          {links.map(([key,label]) => <a key={key} href={"/discovery/" + key}>{label}</a>)}
        </nav>
      </Dialog>}
      <main id="main" tabIndex={-1} className="shell discovery-main">
        {id && <nav aria-label="Breadcrumb" className="discovery-breadcrumb"><a href={"/discovery/" + type}>Find {type}</a><span aria-hidden="true"> / </span>
          <span aria-current="page">{type === "doctors" ? "Doctor profile" : "Hospital details"}</span></nav>}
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
