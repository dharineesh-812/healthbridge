import { chromium, expect, request } from "@playwright/test";
import { randomBytes, randomUUID } from "node:crypto";
import { mkdirSync, readFileSync } from "node:fs";
import { resolve } from "node:path";
import { execFile } from "node:child_process";
import { promisify } from "node:util";
import { splitMode, openSignIn, splitApiLogin } from "./split-auth.mjs";

const base = "http://127.0.0.1:5173";
const local = Object.fromEntries(readFileSync(new URL("../../.env", import.meta.url), "utf8").split(/\r?\n/).flatMap(line => {
  const entry = /^([A-Za-z_][A-Za-z_0-9]*)=(.*)$/.exec(line);
  return entry ? [[entry[1], entry[2].trim()]] : [];
}));
const email = process.env.HEALTHBRIDGE_ADMIN_EMAIL || local.HEALTHBRIDGE_ADMIN_EMAIL;
const adminPassword = process.env.HEALTHBRIDGE_ADMIN_PASSWORD || local.HEALTHBRIDGE_ADMIN_PASSWORD;
const marker = randomBytes(5).toString("hex");
const password = randomBytes(20).toString("hex");
const patientEmail = "stage5-patient-" + marker + "@example.test";
const doctorEmail = "stage5-doctor-" + marker + "@example.test";
const otherEmail = "stage5-other-" + marker + "@example.test";
const labTitle = "Synthetic laboratory report " + marker;
const expectedDenials = [];
const simulateStorageOutage = process.env.HEALTHBRIDGE_SIMULATE_STAGE8_STORAGE_OUTAGE === "1";

async function session() {
  const client = await request.newContext({ baseURL: base + "/api/v1/" });
  let token;
  async function perform(method, path, data, status, extra = {}, binary = false) {
    const registration=splitMode && path.startsWith("auth/register/") && data?.profile;
    const requestData=registration ? {email:data.email,password:data.password} : data;
    const headers = { ...extra, ...(token ? { Authorization: "Bearer " + token } : {}) };
    if (method !== "GET") headers["X-XSRF-TOKEN"] = (await (await client.get("auth/csrf")).json()).token;
    const response = await client.fetch(path, { method, data:requestData, headers, timeout: binary ? 90000 : 30000 });
    if (status) expect(response.status(), method + " " + path).toBe(status);
    else if (!response.ok()) throw new Error(method + " " + path + " returned " + response.status() + " " + await response.text());
    if (status >= 400) {
      if (status === 404) expectedDenials.push(status + " " + path);
      return;
    }
    if (binary) return response.body();
    if (registration) await splitApiLogin(browser,base,data.email,data.password,data.profile,path.split("/").pop());
    const body = await response.text();
    return body ? JSON.parse(body) : undefined;
  }
  return {
    perform,
    get: path => perform("GET", path),
    login: async (account, secret = password) => {
      token = splitMode ? await splitApiLogin(browser,base,account,secret) : (await perform("POST", "auth/login", { email: account, password: secret })).accessToken;
    },
    close: () => client.dispose(),
  };
}

function syntheticPdf() {
  const content = "BT /F1 12 Tf 72 700 Td (SYNTHETIC EDUCATIONAL LAB REPORT) Tj ET\n";
  const objects = [
    "<< /Type /Catalog /Pages 2 0 R >>",
    "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
    "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >>",
    "<< /Length " + Buffer.byteLength(content) + " >>\nstream\n" + content + "endstream",
    "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
  ];
  let output = "%PDF-1.4\n";
  const offsets = objects.map((object, index) => {
    const offset = Buffer.byteLength(output);
    output += (index + 1) + " 0 obj\n" + object + "\nendobj\n";
    return offset;
  });
  const xref = Buffer.byteLength(output);
  output += "xref\n0 6\n0000000000 65535 f \n" +
    offsets.map(offset => String(offset).padStart(10, "0") + " 00000 n \n").join("") +
    "trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n" + xref + "\n%%EOF\n";
  return Buffer.from(output);
}

const [adminApi, patientApi, doctorApi, otherApi] = await Promise.all(Array.from({ length: 4 }, session));
const browser = await chromium.launch({ channel: "chrome" });
const [patient, doctor, admin] = await Promise.all([browser.newPage(), browser.newPage(), browser.newPage()]);
const errors = [];
for (const page of [patient, doctor, admin]) {
  page.setDefaultTimeout(15000);
  page.on("pageerror", error => errors.push(error.message));
  page.on("console", event => { if (event.type() === "error") errors.push(event.text()); });
  page.on("requestfailed", req => { if (req.failure()?.errorText !== "net::ERR_ABORTED") errors.push(new URL(req.url()).pathname); });
  page.on("response", response => {
    if (new URL(response.url()).pathname.startsWith("/api/") && response.status() >= 400)
      errors.push(response.status() + " " + new URL(response.url()).pathname);
  });
}
const exact = (page, role, name) => page.getByRole(role, { name, exact: true });

async function capture(page, name, width = 1440) {
  if (process.env.HEALTHBRIDGE_CAPTURE_UI !== "1") return;
  await page.setViewportSize({ width, height: width < 768 ? 860 : 1000 });
  const folder = process.env.HEALTHBRIDGE_VISUAL_OUTPUT ?? resolve(import.meta.dirname, "../../docs/screenshots/frontend");
  mkdirSync(folder, {recursive: true});
  await page.screenshot({ path: resolve(folder, "after-" + name + "-" + width + ".jpg"),
    type: "jpeg", quality: 82 });
}

async function login(page, account, secret = password) {
  await openSignIn(page,base);
  await page.getByLabel("Email", { exact: true }).fill(account);
  await page.getByLabel("Password", { exact: true }).fill(secret);
  await exact(page, "button", "Sign in").click();
  await expect(page.getByRole("heading", { level: 1 })).toContainText("dashboard", { timeout: 20000 });
}

async function createVisit() {
  const target = new Date(Math.ceil((Date.now() + 70_000) / 60_000) * 60_000 + 330 * 60_000);
  if ((target.getUTCHours() * 60 + target.getUTCMinutes()) >= 23 * 60 + 50) {
    target.setUTCDate(target.getUTCDate() + 1);
    target.setUTCHours(0, 1, 0, 0);
  }
  const start = target.toISOString().slice(11, 16);
  const end = new Date(target.getTime() + 10 * 60_000).toISOString().slice(11, 16);
  const day = target.getUTCDay() || 7;
  const date = target.toISOString().slice(0, 10);
  const doctorId = (await doctorApi.get("auth/me")).id;
  await adminApi.perform("PATCH", "admin/doctors/" + doctorId + "/verification", { status: "APPROVED" });
  const hospital = await adminApi.perform("POST", "admin/hospitals", {
    name: "Synthetic Medical Hospital " + marker, city: "Example City", address: "Example Address", zone: "Asia/Kolkata",
  });
  await adminApi.perform("PATCH", "admin/hospitals/" + hospital + "/verification", { status: "APPROVED" });
  const affiliation = await doctorApi.perform("POST", "doctors/me/affiliations", { hospitalId: hospital, fee: 100, mode: "IN_PERSON", active: true });
  await adminApi.perform("PATCH", "admin/affiliations/" + affiliation + "/verification", { status: "APPROVED" });
  await doctorApi.perform("POST", "doctors/me/schedules", { affiliationId: affiliation, weekday: day, start, end, duration: 5 });
  await adminApi.perform("POST", "admin/appointment-slots/generate");
  const slots = await patientApi.get("affiliations/" + affiliation + "/slots?date=" + date);
  const slot = slots.slots.find(item => item.status === "AVAILABLE");
  if (!slot) throw new Error("Synthetic schedule has no published slot");
  return patientApi.perform("POST", "appointments", { slotId: slot.id, mode: "IN_PERSON" }, 201, { "Idempotency-Key": randomUUID() });
}

try {
  await adminApi.login(email, adminPassword);
  await adminApi.perform("POST", "auth/register/patient", { email: patientEmail, password, profile: { fullName: "Synthetic Medical Patient" } });
  await adminApi.perform("POST", "auth/register/patient", { email: otherEmail, password, profile: { fullName: "Synthetic Unrelated Patient" } });
  await adminApi.perform("POST", "auth/register/doctor", { email: doctorEmail, password, profile: {
    fullName: "Synthetic Medical Doctor " + marker, specialization: "General Medicine", registrationNumber: "HB-MED-" + marker, experienceYears: 8,
  } });
  await Promise.all([patientApi.login(patientEmail), doctorApi.login(doctorEmail), otherApi.login(otherEmail),
    login(patient, patientEmail), login(doctor, doctorEmail), login(admin, email, adminPassword)]);
  await capture(doctor, "verified-doctor-dashboard", 1440);
  const appointment = await createVisit();
  const journey = base + "/doctor/appointments/" + appointment.id + "/records";
  const catalog = await patientApi.get("medical-records/categories");
  const category = catalog.find(item => item.code === "LAB_REPORT");
  const unrelated = await otherApi.perform("POST", "medical-records", {
    title: "Synthetic unrelated record", categoryId: category.id, recordDate: "2025-01-01",
  });

  await exact(patient, "link", "Medical records").click();
  await exact(patient, "button", "New medical record").click();
  await patient.getByLabel("Record title").fill(labTitle);
  await patient.getByLabel("Record category").selectOption(category.id);
  await exact(patient, "button", "Create record").click();
  await expect(exact(patient, "heading", labTitle)).toBeVisible();
  const record = new URL(patient.url()).pathname.split("/").pop();
  await patient.getByLabel("Choose a medical document").setInputFiles({
    name: "synthetic-lab.pdf", mimeType: "application/pdf", buffer: syntheticPdf(),
  });
  await exact(patient, "button", "Upload document").click();
  await expect(patient.getByText("Document available.", { exact: false })).toBeVisible();
  const [file] = await Promise.all([patient.waitForEvent("download"), exact(patient, "button", "Download document").click()]);
  expect(file.suggestedFilename()).toBe("synthetic-lab.pdf");
  const attachment = (await patientApi.get("medical-records/" + record + "/documents"))[0];

  await exact(patient, "link", "Back to records").click();
  await patient.getByLabel("Search by title").fill(marker);
  await patient.getByLabel("Category filter").selectOption(category.id);
  await exact(patient, "button", "Apply filters").click();
  await expect(exact(patient, "link", labTitle)).toBeVisible();

  await doctorApi.perform("GET", "medical-records/" + unrelated.record.id, undefined, 404);
  await doctorApi.perform("GET", "medical-records/" + record, undefined, 404);
  await doctor.goto(journey);
  await expect(exact(doctor, "heading", "Consultation records")).toBeVisible();
  await exact(doctor, "button", "Check in patient").click();
  await expect(doctor.getByText(/Checked in/)).toBeVisible();
  await exact(doctor, "button", "Request record access").click();
  await doctor.getByLabel("Patient-provided record reference").fill(record);
  await doctor.getByLabel("Access purpose").fill("Synthetic consultation review");
  await doctor.getByLabel("Requested scope").selectOption("DOWNLOAD");
  await exact(doctor, "button", "Send access request").click();
  await expect(doctor.getByText("Access request sent to the patient.")).toBeVisible();

  await patient.goto(base + "/notifications");
  await expect(patient.getByText("A clinician requested access")).toBeVisible();
  await patient.goto(base + "/medical-records/access");
  await exact(patient, "button", "Approve access").click();
  await exact(patient, "button", "Confirm access").click();
  await expect(patient.getByText("Access decision saved.")).toBeVisible();
  await doctor.goto(journey);
  await exact(doctor, "link", labTitle).click();
  await expect(exact(doctor, "heading", labTitle)).toBeVisible();
  await expect(exact(doctor, "button", "Download document")).toBeVisible();
  await doctor.goto(journey);
  await exact(doctor, "button", "Draft consultation note").click();
  await doctor.getByLabel("Consultation summary").fill("Synthetic clinical summary");
  await doctor.getByLabel("Clinical observations").fill("Educational fixture.");
  await exact(doctor, "button", "Save note draft").click();
  await expect(doctor.getByText("Synthetic clinical summary")).toBeVisible();
  await exact(doctor, "button", "Draft prescription").click();
  if (process.env.HEALTHBRIDGE_CAPTURE_UI === "1") {
    await exact(doctor, "heading", "Prescriptions").evaluate(heading =>
      window.scrollBy({ top: heading.getBoundingClientRect().top - 95, behavior: "instant" }));
  }
  await capture(doctor, "prescription");
  await doctor.getByLabel("Medication name").fill("Synthetic demonstration item");
  await doctor.getByLabel("Dosage", { exact: true }).fill("1");
  await doctor.getByLabel("Unit", { exact: true }).fill("demo unit");
  await doctor.getByLabel("Frequency").fill("Demonstration only");
  await doctor.getByLabel("Duration").fill("Demonstration only");
  await doctor.getByLabel("Route").fill("Demonstration only");
  await exact(doctor, "button", "Save prescription draft").click();
  await expect(doctor.getByText("Synthetic demonstration item")).toBeVisible();
  await expect.poll(() => Date.now(), { timeout: 300000, intervals: [500, 1000, 2000] }).toBeGreaterThan(Date.parse(appointment.startsAt));
  await exact(doctor, "button", "Complete consultation").click();
  await exact(doctor, "button", "Review and finalize note").click();
  await doctor.getByLabel("Publication reason").fill("Synthetic consultation complete");
  await exact(doctor, "button", "Finalize note").click();
  await expect(doctor.getByText("Consultation note finalized.")).toBeVisible();
  await exact(doctor, "button", "Review and issue prescription").click();
  await doctor.getByLabel("Publication reason").fill("Synthetic demonstration issued");
  await exact(doctor, "button", "Issue prescription").click();
  await expect(doctor.getByText("Prescription issued.")).toBeVisible();

  await patient.goto(base + "/medical-records/history");
  await expect(exact(patient, "heading", "Medical history")).toBeVisible();
  await expect(exact(patient, "link", "Consultation note")).toBeVisible();
  await capture(patient, "timeline", 390);
  await exact(patient, "link", "Consultation note").click();
  await expect(patient.getByText("Synthetic clinical summary").first()).toBeVisible();
  await patient.goto(base + "/medical-records/history");
  await exact(patient, "link", "Prescription").click();
  await expect(patient.getByText("Synthetic demonstration item").first()).toBeVisible();
  await patient.goto(base + "/medical-records/access");
  await expect(patient.getByText("Record viewed", { exact: true }).first()).toBeVisible();
  await exact(patient, "button", "Revoke access").click();
  await exact(patient, "button", "Confirm revocation").click();
  await expect(patient.getByText("Access revoked.", { exact: true })).toBeVisible();
  await doctor.goto(base + "/medical-records/shared");
  await expect(doctor.getByText("No records are currently shared with you.")).toBeVisible();
  const download = "medical-records/" + record + "/documents/" + attachment.id + "/download";
  await doctorApi.perform("GET", download, undefined, 404);

  await exact(admin, "link", "Medical record operations").click();
  await expect(exact(admin, "heading", "Medical records operations")).toBeVisible();
  await expect(admin.getByText("UP", { exact: true })).toBeVisible();
  await expect(admin.getByText("Available documents", { exact: true })).toBeVisible();
  await adminApi.perform("GET", download, undefined, 404);

  if (simulateStorageOutage) {
    const docker = (...args) => promisify(execFile)("docker", ["compose", "--profile", "medical", ...args],
      {cwd: resolve(import.meta.dirname, "../.."), timeout: 45000});
    if (!(await docker("ps", "-q", "minio")).stdout.trim()) throw new Error("The isolated local Compose MinIO is required.");
    await docker("pause", "minio");
    try {
      await doctorApi.perform("GET", download, undefined, 404);
      await patientApi.perform("GET", download, undefined, 503, {}, true);
    } finally { await docker("unpause", "minio"); }
    expect(await patientApi.perform("GET", download, undefined, 200, {}, true)).toEqual(syntheticPdf());
    console.log("The owner received HTTP 503 during the isolated MinIO outage and retrieved identical bytes after recovery.");
  }

  expect(errors).toEqual([]);
  expect(expectedDenials).toHaveLength(simulateStorageOutage ? 5 : 4);
  console.log("Stage 5 Chrome workflow passed: private upload/download, search, appointment notes, prescription, sharing and revocation, timeline, notifications, and administrator monitoring.");
  console.log(`Zero unexpected console errors or failed browser requests. ${expectedDenials.length} deliberate authorization denials returned HTTP 404.`);
} finally {
  if (errors.length) console.error(errors.join("\n"));
  await Promise.all([adminApi.close(), patientApi.close(), doctorApi.close(), otherApi.close(), browser.close()]);
}
