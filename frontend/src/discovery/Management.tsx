import { useState } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ActionForm, type User } from "../account/Portal";
import { api, message } from "../account/client";
import { Mode, Options, value, type Row } from "./Directory";

const text = (d: FormData, k: string) => String(d.get(k) ?? "");
const split = (s: string) =>
  s
    .split(",")
    .map((t) => t.trim())
    .filter(Boolean);
function Field({
  name,
  title,
  initial = "",
  type = "text",
  required = true,
}: {
  name: string;
  title: string;
  initial?: string;
  type?: string;
  required?: boolean;
}) {
  return (
    <label>
      {title}
      <input
        name={name}
        type={type}
        defaultValue={initial}
        required={required}
        step={type === "number" ? "any" : undefined}
        min={type === "number" ? 0 : undefined}
      />
    </label>
  );
}
function Toggle({ initial = true }: { initial?: boolean }) {
  return (
    <label>
      <input type="checkbox" name="active" defaultChecked={initial} />
      Active
    </label>
  );
}
function useMutationAction() {
  const cache = useQueryClient();
  const [notice, set] = useState("");
  async function perform(fn: () => Promise<unknown>) {
    await fn();
    await cache.invalidateQueries();
    set("Changes saved.");
  }
  async function click(fn: () => Promise<unknown>) {
    try {
      await perform(fn);
    } catch (e) {
      set(message(e));
    }
  }
  return { perform, click, notice };
}
function HospitalForm({ row, done }: { row?: Row; done: () => void }) {
  const { perform } = useMutationAction();
  return (
    <ActionForm
      submit={row ? "Update hospital" : "Add hospital"}
      onSubmit={async (d) => {
        const body = Object.fromEntries([...d].map(([k, v]) => [k, v || null]));
        await perform(() =>
          row
            ? api.put("/admin/hospitals/" + row.id, body)
            : api.post("/admin/hospitals", body),
        );
        done();
      }}
    >
      {["name", "city", "address", "zone"].map((k) => (
        <Field
          key={k}
          name={k}
          title={
            k === "zone"
              ? "Hospital time zone"
              : k[0].toUpperCase() + k.slice(1)
          }
          initial={row ? value(row, k) : k === "zone" ? "Asia/Kolkata" : ""}
        />
      ))}
      {[
        ["hospitalType", "hospital_type", "Hospital type"],
        ["description", "description", "Description"],
        ["contactPhone", "contact_phone", "Business phone"],
        ["contactEmail", "contact_email", "Business email"],
        ["latitude", "latitude", "Latitude"],
        ["longitude", "longitude", "Longitude"],
      ].map(([key, col, title]) => (
        <Field
          key={key}
          name={key}
          title={title}
          required={false}
          initial={row ? value(row, col) : ""}
        />
      ))}
    </ActionForm>
  );
}
function SpecialtyForm({ row, done }: { row?: Row; done: () => void }) {
  const { perform } = useMutationAction();
  return (
    <ActionForm
      submit={row ? "Update specialty" : "Add specialty"}
      onSubmit={async (d) => {
        const body = {
          name: text(d, "name"),
          keywords: split(text(d, "keywords")),
          active: d.has("active"),
        };
        await perform(() =>
          row
            ? api.put("/admin/specializations/" + row.id, body)
            : api.post("/admin/specializations", body),
        );
        done();
      }}
    >
      <Field
        name="name"
        title="Specialty name"
        initial={row ? value(row, "name") : ""}
      />
      <Field
        name="keywords"
        title="Navigation keywords, separated by commas"
        required={false}
        initial={row ? value(row, "keywords") : ""}
      />
      <Toggle initial={row ? Boolean(row.active) : true} />
    </ActionForm>
  );
}
function Administrator() {
  const [tab, choose] = useState("hospitals"),
    [page, turn] = useState(0),
    [edit, editing] = useState<Row>(),
    [version, reset] = useState(0);
  const { click, notice } = useMutationAction();
  const q = useQuery({
    queryKey: ["manage", tab, page],
    queryFn: async () =>
      (
        await api.get<Row[]>("/admin/discovery/" + tab, {
          params: { page, size: 20 },
        })
      ).data,
  });
  const done = () => {
    editing(undefined);
    reset((v) => v + 1);
  };
  return (
    <section>
      <h2>Provider administration</h2>
      <select
        aria-label="Manage providers"
        value={tab}
        onChange={(e) => {
          choose(e.target.value);
          turn(0);
          done();
        }}
      >
        {["hospitals", "specializations", "affiliations"].map((k) => (
          <option key={k}>{k}</option>
        ))}
      </select>
      {tab === "hospitals" ? (
        <HospitalForm
          key={String(edit?.id ?? version)}
          row={edit}
          done={done}
        />
      ) : tab === "specializations" ? (
        <SpecialtyForm
          key={String(edit?.id ?? version)}
          row={edit}
          done={done}
        />
      ) : null}
      {edit && <button onClick={done}>Cancel edit</button>}
      {notice && <p role="status">{notice}</p>}
      {q.error && <p role="alert">{message(q.error)}</p>}
      {q.isLoading && <p>Loading…</p>}
      {q.data?.length === 0 && <p>No records on this page.</p>}
      {q.data?.map((r) => (
        <article key={value(r, "id")}>
          <strong>
            {value(r, "name") ||
              value(r, "doctor_name") + " · " + value(r, "hospital_name")}
          </strong>
          <p>
            {[
              r.city,
              r.address,
              r.zone,
              r.keywords,
              r.mode,
              r.fee,
              r.verification_status,
              r.active ? "Active" : "Inactive",
            ]
              .filter((x) => x !== undefined && x !== "")
              .join(" · ")}
          </p>
          {tab !== "affiliations" && (
            <button onClick={() => editing(r)}>Edit</button>
          )}
          {tab === "hospitals" && (
            <button
              onClick={() =>
                click(() =>
                  api.patch("/admin/hospitals/" + r.id + "/status", {
                    active: !r.active,
                  }),
                )
              }
            >
              {r.active ? "Deactivate" : "Activate"}
            </button>
          )}
          {tab !== "specializations" &&
            ["APPROVED", "REJECTED"].map((status) => (
              <button
                key={status}
                disabled={r.verification_status === status}
                onClick={() =>
                  click(() =>
                    api.patch("/admin/" + tab + "/" + r.id + "/verification", {
                      status,
                    }),
                  )
                }
              >
                {status === "APPROVED" ? "Approve" : "Reject"}
              </button>
            ))}
        </article>
      ))}
      <button disabled={!page} onClick={() => turn(page - 1)}>
        Previous
      </button>
      <button
        disabled={(q.data?.length ?? 0) < 20}
        onClick={() => turn(page + 1)}
      >
        Next
      </button>
    </section>
  );
}
type Workspace = {
  affiliations: Row[];
  schedules: Row[];
  exceptions: Row[];
  specializations: string[];
};
function Doctor({ user }: { user: User }) {
  const { perform, click, notice } = useMutationAction();
  const [aff, setAff] = useState<Row>(),
    [slot, setSlot] = useState<Row>();
  const work = useQuery({
    queryKey: ["doctor-work", user.id],
    queryFn: async () =>
      (await api.get<Workspace>("/doctors/me/discovery")).data,
  });
  const hospitals = useQuery({
    queryKey: ["all-hospitals"],
    queryFn: async () => {
      const result: Row[] = [];
      for (let page = 0; ; page++) {
        const rows = (
          await api.get<Row[]>("/hospitals", { params: { page, size: 100 } })
        ).data;
        result.push(...rows);
        if (rows.length < 100) return result;
      }
    },
  });
  const specs = useQuery({
    queryKey: ["/specializations"],
    queryFn: async () => (await api.get<Row[]>("/specializations")).data,
  });
  const error = work.error || hospitals.error || specs.error;
  if (error) return <p role="alert">{message(error)}</p>;
  if (!work.data || !hospitals.data || !specs.data)
    return <p>Loading professional workspace…</p>;
  const w = work.data;
  return (
    <section>
      <h2>Professional profile</h2>
      <ActionForm
        submit="Save professional profile"
        onSubmit={async (d) => {
          await perform(() =>
            api.put("/doctors/me/professional-profile", {
              bio: text(d, "bio"),
              languages: text(d, "languages"),
              qualifications: text(d, "qualifications"),
              zone: text(d, "zone"),
              specializations: d.getAll("specializations"),
            }),
          );
          location.assign("/dashboard");
        }}
      >
        <label>
          Biography
          <textarea name="bio" defaultValue={user.profile.bio} />
        </label>
        <Field
          name="qualifications"
          title="Qualifications"
          initial={String(user.profile.qualifications ?? "")}
        />
        <Field
          name="languages"
          title="Consultation languages, separated by commas"
          required={false}
          initial={String(user.profile.languages ?? "")}
        />
        <Field
          name="zone"
          title="Recurring schedule time zone"
          initial={String(user.profile.schedule_zone)}
        />
        <label>
          Specializations
          <select
            name="specializations"
            multiple
            required
            defaultValue={w.specializations}
          >
            <Options rows={specs.data} />
          </select>
        </label>
        <p>Changing specialties requires administrator review.</p>
      </ActionForm>
      <h2>Hospital affiliations</h2>
      <ActionForm
        key={String(aff?.id ?? "new-aff")}
        submit={aff ? "Update affiliation" : "Request affiliation"}
        onSubmit={async (d) => {
          const body = {
            hospitalId: aff?.hospital_id ?? d.get("hospitalId"),
            fee: Number(d.get("fee")),
            mode: d.get("mode"),
            active: d.has("active"),
          };
          await perform(() =>
            aff
              ? api.put("/doctors/me/affiliations/" + aff.id, body)
              : api.post("/doctors/me/affiliations", body),
          );
          setAff(undefined);
        }}
      >
        <label>
          Hospital
          <select
            name="hospitalId"
              aria-label="Hospital"
            disabled={!!aff}
            required
            defaultValue={String(aff?.hospital_id ?? "")}
          >
            <option value="">Select a hospital</option>
            <Options rows={hospitals.data} />
          </select>
        </label>
        <Field
          name="fee"
          title="Consultation fee (INR)"
          type="number"
          initial={String(aff?.fee ?? "")}
        />
        <label>
          Consultation mode
          <Mode required initial={String(aff?.mode ?? "IN_PERSON")} />
        </label>
        <Toggle initial={aff ? Boolean(aff.active) : true} />
      </ActionForm>
      {w.affiliations.map((r) => (
        <article key={value(r, "id")}>
          {value(r, "hospital_name")} · ₹{r.fee} · {value(r, "mode")} ·{" "}
          {value(r, "verification_status")}{" "}
          <button onClick={() => setAff(r)}>Edit affiliation</button>
        </article>
      ))}
      <h2>Consultation schedules</h2>
      <ActionForm
        key={String(slot?.id ?? "new-window")}
        submit={slot ? "Update schedule" : "Create schedule"}
        onSubmit={async (d) => {
          const body = {
            affiliationId: slot?.affiliation_id ?? d.get("affiliationId"),
            weekday: Number(d.get("weekday")),
            start: d.get("start"),
            end: d.get("end"),
            duration: Number(d.get("duration")),
          };
          await perform(() =>
            slot
              ? api.put("/doctors/me/schedules/" + slot.id, body)
              : api.post("/doctors/me/schedules", body),
          );
          setSlot(undefined);
        }}
      >
        <label>
          Verified affiliation
          <select
            name="affiliationId"
            disabled={!!slot}
            defaultValue={String(slot?.affiliation_id ?? "")}
            required
          >
            <option value="">Select an affiliation</option>
            <Options
              rows={w.affiliations.filter(
                (r) => r.active && r.verification_status === "APPROVED",
              )}
              field="hospital_name"
            />
          </select>
        </label>
        <label>
          Weekday
          <select name="weekday" defaultValue={String(slot?.weekday ?? 1)}>
            {[
              "Monday",
              "Tuesday",
              "Wednesday",
              "Thursday",
              "Friday",
              "Saturday",
              "Sunday",
            ].map((day, i) => (
              <option value={i + 1} key={day}>
                {day}
              </option>
            ))}
          </select>
        </label>
        <Field
          name="start"
          type="time"
          title="Start time"
          initial={String(slot?.start_time ?? "09:00")}
        />
        <Field
          name="end"
          type="time"
          title="End time"
          initial={String(slot?.end_time ?? "12:00")}
        />
        <Field
          name="duration"
          title="Consultation duration (minutes)"
          type="number"
          initial={String(slot?.duration_minutes ?? 30)}
        />
      </ActionForm>
      {w.schedules.map((r) => (
        <article key={value(r, "id")}>
          {w.affiliations.find((a) => a.id === r.affiliation_id)?.hospital_name}{" "}
          · Day {r.weekday} · {value(r, "start_time")}–{value(r, "end_time")} ·{" "}
          {r.duration_minutes} min{" "}
          <button onClick={() => setSlot(r)}>Edit schedule</button>
          <button
            onClick={() =>
              click(() => api.delete("/doctors/me/schedules/" + r.id))
            }
          >
            Remove schedule
          </button>
        </article>
      ))}
      <h2>Leave and schedule exceptions</h2>
      <ActionForm
        submit="Add leave"
        onSubmit={async (d) => {
          await perform(() =>
            api.post("/doctors/me/schedule-exceptions", {
              ...Object.fromEntries(d), scheduleId: d.get("scheduleId") || null,
            }),
          );
        }}
      >
        <label>
          Schedule
          <select name="scheduleId">
            <option value="">All schedules</option>
            {w.schedules.map((r) => (
              <option key={value(r, "id")} value={value(r, "id")}>
                {
                  w.affiliations.find((a) => a.id === r.affiliation_id)
                    ?.hospital_name
                }{" "}
                · Day {r.weekday} · {value(r, "start_time")}
              </option>
            ))}
          </select>
        </label>
        <Field name="fromDate" type="date" title="First day of leave" />
        <Field name="toDate" type="date" title="Last day of leave" />
      </ActionForm>
      {w.exceptions.map((r) => (
        <article key={value(r, "id")}>
          {value(r, "from_date")} – {value(r, "to_date")}{!r.schedule_id && " · All schedules"}{" "}
          <button
            onClick={() =>
              click(() => api.delete("/doctors/me/schedule-exceptions/" + r.id))
            }
          >
            Remove leave
          </button>
        </article>
      ))}
      {notice && <p role="status">{notice}</p>}
    </section>
  );
}
export function DiscoveryTools({ user }: { user: User }) {
  return (
    <>
      <nav>
        <a href="/discovery/doctors">Find doctors</a> ·{" "}
        <a href="/discovery/hospitals">Find hospitals</a> ·{" "}
        <a href="/discovery/match">Match care preferences</a>
      </nav>
      {user.role === "ADMIN" ? (
        <Administrator />
      ) : user.role === "DOCTOR" ? (
        <Doctor user={user} />
      ) : null}
    </>
  );
}
