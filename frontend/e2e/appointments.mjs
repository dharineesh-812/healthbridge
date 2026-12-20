import { chromium, expect, request } from "@playwright/test";
import { randomBytes, randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
import { execFile } from "node:child_process";
import { promisify } from "node:util";
import { fileURLToPath } from "node:url";
import { splitMode, openSignIn, splitApiLogin } from "./split-auth.mjs";

const base = "http://127.0.0.1:5173";
const local = Object.fromEntries(readFileSync(new URL("../../.env", import.meta.url), "utf8")
  .split(/\r?\n/).flatMap(line => {
    const entry = /^([A-Za-z_][A-Za-z_0-9]*)=(.*)$/.exec(line);
    return entry ? [[entry[1], entry[2].trim()]] : [];
  }));
const adminEmail = process.env.HEALTHBRIDGE_ADMIN_EMAIL || local.HEALTHBRIDGE_ADMIN_EMAIL;
const adminPassword = process.env.HEALTHBRIDGE_ADMIN_PASSWORD || local.HEALTHBRIDGE_ADMIN_PASSWORD;
const tag = randomUUID().slice(0, 12);
const password = randomBytes(24).toString("hex");
const doctorName = `Synthetic Doctor ${tag}`;
const hospitalName = `Synthetic Hospital ${tag}`;
const city = `Test City ${tag}`;
const doctorEmail = `stage3-doctor-${tag}@example.test`;
const ownerEmail = `stage3-patient-${tag}@example.test`;
const waitingEmail = `stage3-waiting-${tag}@example.test`;
const starts = new Date();
starts.setUTCDate(starts.getUTCDate() + 2);
const date = starts.toISOString().slice(0, 10);
const weekday = starts.getUTCDay() || 7;
const brokerOutage = process.env.HEALTHBRIDGE_SIMULATE_STAGE7_OUTAGES === "1";
const brokerControl = command => promisify(execFile)("docker", ["compose", "--profile", "reliability",
  "exec", "-T", "rabbitmq", "rabbitmqctl", command],
{cwd: fileURLToPath(new URL("../..", import.meta.url)), timeout: 40000});

async function session() {
  const client = await request.newContext({ baseURL: base + "/api/v1/" });
  let token;
  return {
    close: () => client.dispose(),
    async get(path) {
      const response = await client.get(path, { headers: token ? { Authorization: `Bearer ${token}` } : {} });
      if (!response.ok()) throw new Error(`GET ${path} returned ${response.status()}`);
      return response.json();
    },
    async send(method, path, data) {
      const registration=splitMode && path.startsWith("auth/register/") && data?.profile;
      const requestData=registration ? {email:data.email,password:data.password} : data;
      const csrf = await this.get("auth/csrf");
      const response = await client.fetch(path, { method, data:requestData, headers: {
        "X-XSRF-TOKEN": csrf.token, ...(token ? { Authorization: `Bearer ${token}` } : {}),
      } });
      if (!response.ok()) throw new Error(`${method} ${path} returned ${response.status()}: ${await response.text()}`);
      if (registration) await splitApiLogin(browser,base,data.email,data.password,data.profile,path.split("/").pop());
      const body = await response.text();
      return body ? JSON.parse(body) : undefined;
    },
    async login(email, secret) { token = splitMode ? await splitApiLogin(browser,base,email,secret) : (await this.send("POST", "auth/login", { email, password: secret })).accessToken; },
  };
}

const adminSetup = await session();
const doctorSetup = await session();
const browser = await chromium.launch({ channel: "chrome" });
const pages = {};
const errors = [];
for (const role of ["owner", "waiting", "doctor", "admin"]) {
  const page = await browser.newPage();
  pages[role] = page;
  page.on("pageerror", () => errors.push(`${role}: unhandled page error`));
  page.on("console", message => {
    if (message.type() === "error") errors.push(`${role}: ${message.text()}`);
  });
  page.on("response", response => {
    if (new URL(response.url()).pathname.startsWith("/api/") && response.status() >= 400) {
      errors.push(`${role}: ${response.request().method()} ${new URL(response.url()).pathname} ${response.status()}`);
    }
  });
  page.on("requestfailed", req => {
    if (req.failure()?.errorText !== "net::ERR_ABORTED") errors.push(`${role}: request failed ${new URL(req.url()).pathname}`);
  });
}
const { owner, waiting, doctor, admin } = pages;

async function login(page, email, secret = password) {
  await openSignIn(page,base);
  await page.getByLabel("Email", { exact: true }).fill(email);
  await page.getByLabel("Password", { exact: true }).fill(secret);
  await page.getByRole("button", { name: "Sign in", exact: true }).click();
  await expect(page.getByRole("heading", { level: 1 })).toContainText("dashboard", { timeout: 20000 });
}

const exact = (page, role, name) => page.getByRole(role, { name, exact: true });
const slot = (page, index) => page.getByRole("group", { name: "Consultation times" }).getByRole("button").nth(index);
const card = (page, reference) => page.locator("article").filter({ hasText: reference });

try {
  await adminSetup.login(adminEmail, adminPassword);
  await doctorSetup.send("POST", "auth/register/doctor", { email: doctorEmail, password,
    profile: { fullName: doctorName, specialization: "General Medicine", registrationNumber: `HB-${tag}`, experienceYears: 8 } });
  for (const [email, fullName] of [[ownerEmail, "Synthetic Booking Patient"], [waitingEmail, "Synthetic Waiting Patient"]]) {
    await doctorSetup.send("POST", "auth/register/patient", { email, password, profile: { fullName } });
  }
  await doctorSetup.login(doctorEmail, password);
  const doctorId = (await doctorSetup.get("auth/me")).id;
  await adminSetup.send("PATCH", `admin/doctors/${doctorId}/verification`, { status: "APPROVED" });
  const hospital = await adminSetup.send("POST", "admin/hospitals", {
    name: hospitalName, city, address: "10 Synthetic Avenue", zone: "Asia/Kolkata",
  });
  await adminSetup.send("PATCH", `admin/hospitals/${hospital}/verification`, { status: "APPROVED" });
  const affiliation = await doctorSetup.send("POST", "doctors/me/affiliations", { hospitalId: hospital, fee: 450, mode: "BOTH", active: true });
  await adminSetup.send("PATCH", `admin/affiliations/${affiliation}/verification`, { status: "APPROVED" });
  await doctorSetup.send("POST", "doctors/me/schedules", { affiliationId: affiliation, weekday, start: "09:00", end: "11:00", duration: 30 });
  await adminSetup.send("POST", "admin/appointment-slots/generate");

  await login(owner, ownerEmail);
  await owner.goto(`${base}/discovery/doctors`);
  await owner.getByLabel("Name", { exact: true }).fill(doctorName);
  await exact(owner, "button", "Search").click();
  await expect(exact(owner, "link", doctorName)).toBeVisible();
  await exact(owner, "link", "Match preferences").click();
  await owner.getByLabel("What are you looking for?").fill("General care advice");
  await owner.getByLabel("Required city").fill(city);
  await owner.getByLabel("Preferred city").fill(city);
  await exact(owner, "button", "Find matches").click();
  await expect(owner.getByText("100% preference match")).toBeVisible();
  await exact(owner, "link", doctorName).click();
  await exact(owner, "link", `Book Appointment at ${hospitalName}`).click();
  await expect(exact(owner, "heading", doctorName)).toBeVisible();
  await owner.getByLabel("Published consultation dates").selectOption(date);
  await expect(slot(owner, 0)).toContainText("available");
  await slot(owner, 0).click();
  await owner.getByLabel("Consultation mode").selectOption("VIDEO");
  await exact(owner, "button", "Review appointment").click();
  let reference;
  let queued = [];
  if (brokerOutage) await brokerControl("stop_app");
  try {
    const before = brokerOutage ? new Set((await adminSetup.get("admin/system/outbox")).items.map(row => row.id)) : new Set();
    await exact(owner, "button", "Confirm appointment").click();
    await expect(exact(owner, "heading", "Appointment confirmed")).toBeVisible();
    reference = await owner.getByRole("status").locator("strong").innerText();
    await owner.goto(`${base}/appointments`);
    await expect(card(owner, reference)).toContainText("confirmed");
    if (brokerOutage) {
      queued = (await adminSetup.get("admin/system/outbox")).items.filter(row => row.type === "BOOKING" && !before.has(row.id));
      expect(queued).toHaveLength(2);
      expect(queued.every(row => ["PENDING", "PROCESSING"].includes(row.state))).toBe(true);
    }
  } finally {
    if (brokerOutage) await brokerControl("start_app");
  }
  if (brokerOutage) {
    await expect.poll(async () => {
      const {items} = await adminSetup.get("admin/system/outbox");
      return queued.every(event => items.some(row => row.id === event.id && row.state === "PUBLISHED"));
    }, {timeout: 45000}).toBe(true);
    await owner.goto(`${base}/notifications`);
    await expect(card(owner, reference).getByRole("heading", {name: "Appointment confirmed", exact: true}))
      .toBeVisible({timeout: 20000});
    await owner.goto(`${base}/appointments`);
    console.log("Booking stayed confirmed during RabbitMQ outage, and both queued events published after recovery.");
  }

  await login(doctor, doctorEmail);
  await exact(doctor, "link", "Appointments").click();
  await expect(card(doctor, reference)).toContainText("Synthetic Booking Patient");
  await doctor.getByLabel("Appointment date").fill(date);
  await doctor.getByLabel("Filter appointments by hospital").selectOption(hospital);
  await expect(card(doctor, reference)).toBeVisible();

  await exact(card(owner, reference), "button", "Reschedule").click();
  await owner.getByLabel("Consultation date", { exact: true }).fill(date);
  await expect(slot(owner, 1)).toContainText("available");
  await slot(owner, 1).click();
  await exact(owner, "button", "Review appointment").click();
  await exact(owner, "button", "Confirm reschedule").click();
  await expect(exact(owner, "heading", "Appointment rescheduled")).toBeVisible();

  await login(waiting, waitingEmail);
  await waiting.goto(`${base}/booking/${affiliation}`);
  await waiting.getByLabel("Consultation date", { exact: true }).fill(date);
  await expect(slot(waiting, 0)).toContainText("available");
  await expect(slot(waiting, 1)).toContainText("Booked · Waiting list");
  await slot(waiting, 1).click();
  await exact(waiting, "button", "Join waiting list").click();
  await expect(waiting.getByText("You joined the waiting list.")).toBeVisible();

  await exact(card(owner, reference), "button", "Cancel appointment").click();
  await owner.getByLabel("Cancellation reason").fill("Synthetic test cancellation");
  await exact(owner, "button", "Confirm cancellation").click();
  await exact(owner, "button", "Cancelled").click();
  await expect(card(owner, reference)).toContainText("cancelled");
  await exact(waiting, "link", "Waiting list").click();
  await expect(waiting.getByText(/Offer expires in/)).toBeVisible();
  await waiting.goto(base+"/notifications");
  await expect(exact(waiting,"heading","A consultation slot is available")).toBeVisible({timeout:20000});
  await exact(waiting,"link","Waiting list").click();
  await exact(waiting, "button", "Accept offer").click();
  await expect(waiting.getByText(/Appointment confirmed\. Reference/)).toBeVisible();
  await waiting.getByRole("button", { name: /Notifications/ }).click();
  await waiting.getByRole("link", { name: "View notification history" }).click();
  await expect(exact(waiting, "heading", "A consultation slot is available")).toBeVisible();
  await expect(exact(waiting, "heading", "Appointment confirmed")).toBeVisible({timeout:20000});
  const notice = waiting.locator("article").filter({ hasText: "A consultation slot is available" });
  await exact(notice, "button", "Mark as read").click();
  await expect(notice.getByText("Read", { exact: true })).toBeVisible();

  await login(admin, adminEmail, adminPassword);
  await exact(admin, "link", "Appointments").click();
  await admin.getByLabel("Filter appointments by hospital").selectOption(hospital);
  await expect(admin.getByRole("table")).toContainText(reference);
  await expect(admin.getByRole("table")).toContainText("Synthetic Waiting Patient");
  await expect(exact(admin, "link", reference)).toBeVisible();
  await exact(card(admin, reference), "button", "Appointment details").click();
  await expect(card(admin, reference)).toContainText("Synthetic test cancellation");
  const replacement = admin.getByRole("table").getByRole("row").filter({ hasText: "Synthetic Waiting Patient" }).getByRole("link");
  const acceptedReference = await replacement.innerText();
  await exact(card(admin, acceptedReference), "button", "Cancel appointment").click();
  await admin.getByLabel("Cancellation reason").fill("Synthetic administrator cancellation");
  await exact(admin, "button", "Confirm cancellation").click();
  await expect(card(admin, acceptedReference)).toContainText("cancelled");
  expect(errors).toEqual([]);
  console.log("Chrome verified patient and doctor appointment views, discovery and matching, booking, rescheduling, cancellation, FIFO offer acceptance, notifications, and administrator records. No console errors or failed API requests were observed.");
} finally {
  await Promise.all([adminSetup.close(), doctorSetup.close(), browser.close()]);
}
