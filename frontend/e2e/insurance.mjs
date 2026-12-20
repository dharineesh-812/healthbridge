import { chromium, expect, request } from "@playwright/test";
import { randomBytes } from "node:crypto";
import { mkdirSync, readFileSync } from "node:fs";
import { resolve } from "node:path";
import { trackBrowserPost } from "./performance-summary.mjs";
import { splitMode, openSignIn, splitApiLogin } from "./split-auth.mjs";

const base = "http://127.0.0.1:5173";
const local = Object.fromEntries(readFileSync(new URL("../../.env", import.meta.url), "utf8").split(/\r?\n/)
  .flatMap(line => /^([A-Za-z_][A-Za-z_0-9]*)=(.*)$/.test(line) ? [[line.split("=")[0], line.slice(line.indexOf("=") + 1).trim()]] : []));
const adminEmail = process.env.HEALTHBRIDGE_ADMIN_EMAIL || local.HEALTHBRIDGE_ADMIN_EMAIL;
const adminPassword = process.env.HEALTHBRIDGE_ADMIN_PASSWORD || local.HEALTHBRIDGE_ADMIN_PASSWORD;
const marker = randomBytes(6).toString("hex").toUpperCase();
const email = "stage4-" + marker.toLowerCase() + "@example.test";
const password = randomBytes(20).toString("hex");
const browser = await chromium.launch({ channel: "chrome" });
const api = await request.newContext({ baseURL: base + "/api/v1/" });
const patient = await browser.newPage();
const admin = await browser.newPage();
const errors = [];
const reportEligibility = trackBrowserPost(patient, /\/insurance\/eligibility\/check$/, "insurance eligibility (browser HTTP)");

for (const page of [patient, admin]) {
  page.setDefaultTimeout(10000);
  page.on("pageerror", error => errors.push(error.message));
  page.on("console", message => { if (message.type() === "error") errors.push(message.text()); });
  page.on("requestfailed", req => {
    if (req.failure()?.errorText !== "net::ERR_ABORTED") errors.push("Failed request " + new URL(req.url()).pathname);
  });
  page.on("response", response => {
    if (new URL(response.url()).pathname.startsWith("/api/") && response.status() >= 400)
      errors.push(response.status() + " " + new URL(response.url()).pathname);
  });
}
const exact = (page, role, name) => page.getByRole(role, { name, exact: true });

async function login(page, account, secret) {
  await openSignIn(page,base);
  await page.getByLabel("Email", { exact: true }).fill(account);
  await page.getByLabel("Password", { exact: true }).fill(secret);
  await exact(page, "button", "Sign in").click();
  await expect(page.getByRole("heading", { level: 1 })).toContainText("dashboard", { timeout: 20000 });
}

async function registerPolicy(provider, plan, number) {
  await exact(patient, "button", "Add insurance policy").click();
  const form = patient.getByRole("form", { name: "Add insurance policy" });
  await form.getByLabel("Insurance provider").selectOption({ label: provider });
  await form.getByLabel("Plan", { exact: true }).selectOption({ label: plan });
  await form.getByLabel("Synthetic policy number").fill(number);
  await form.getByLabel("Policyholder name").fill("Insurance Browser Example");
  await form.getByLabel("Declared start date").fill("2020-01-01");
  await form.getByLabel("Declared end date").fill("2099-12-31");
  await exact(form, "button", "Save policy").click();
  await expect(patient.getByText("Policy saved.", { exact: true })).toBeVisible();
  await expect(patient.getByText(number, { exact: true })).toHaveCount(0);
}

async function chooseAvailableSlot(page) {
  const dates = page.getByLabel("Published consultation dates");
  await expect(dates).toBeVisible();
  const options = dates.locator("option").filter({ hasText: /available/ });
  await expect(options.first()).toBeAttached();
  await dates.selectOption(await options.first().getAttribute("value"));
  await page.getByRole("group", { name: "Consultation times" }).getByRole("button", { name: /available/i }).first().click();
  await exact(page, "button", "Review appointment").click();
  await exact(page, "button", "Confirm appointment").click();
  await expect(exact(page, "heading", "Appointment confirmed")).toBeVisible();
}

try {
  const csrf = await (await api.get("auth/csrf")).json();
  const registration = await api.post("auth/register/patient", {
    headers: { "X-XSRF-TOKEN": csrf.token },
    data: { email, password, ...(!splitMode ? {profile:{fullName:"Insurance Browser Example"}} : {}) },
  });
  expect(registration.ok()).toBe(true);
  if (splitMode) await splitApiLogin(browser,base,email,password,{fullName:"Insurance Browser Example"},"patient");
  await login(patient, email, password);
  await exact(patient, "link", "My insurance").click();
  await expect(exact(patient, "heading", "My insurance")).toBeVisible();
  await registerPolicy("CareShield Insurance", "Essential", "CS-OK-" + marker);
  await registerPolicy("MediSecure Insurance", "Standard", "MS-OK-" + marker);
  await registerPolicy("HealthGuard Insurance", "Preauthorization", "HG-OK-" + marker);
  await registerPolicy("HealthGuard Insurance", "Preauthorization", "HG-TIMEOUT-" + marker);
  await expect(patient.locator(".insurance-card")).toHaveCount(4);

  await patient.goto(base + "/discovery/doctors");
  await patient.getByLabel("Name", { exact: true }).fill("Dr. Mira Example");
  await exact(patient, "button", "Search").click();
  await exact(patient, "link", "Dr. Mira Example").first().click();
  await patient.getByLabel("Hospital for insurance verification").selectOption({ label: "Example Community Hospital" });
  const panel = patient.getByRole("region", { name: "Insurance eligibility" });
  await expect(panel.getByText("Lowest estimated patient expense")).toBeVisible();
  await expect(panel.getByText("The provider timed out.")).toBeVisible();
  const needsAuth = panel.locator("article").filter({ hasText: "Pre auth required" });
  await expect(needsAuth.getByText("Pre auth required", { exact: true })).toBeVisible();
  await exact(needsAuth, "button", "Request preauthorization").click();
  await expect(needsAuth.getByText("Approved", { exact: true })).toBeVisible({ timeout: 25000 });
  if (process.env.HEALTHBRIDGE_CAPTURE_UI === "1") {
    const screenshotFolder = process.env.HEALTHBRIDGE_VISUAL_OUTPUT ?? resolve(import.meta.dirname, "../../docs/screenshots/frontend");
    mkdirSync(screenshotFolder, {recursive: true});
    await patient.setViewportSize({ width: 1440, height: 1000 });
    await panel.screenshot({ path: resolve(screenshotFolder, "after-insurance-1440.jpg"),
      type: "jpeg", quality: 82 });
  }
  await exact(patient, "link", "Book Appointment at Example Community Hospital").click();

  await expect(panel.getByText("The provider timed out.")).toBeVisible();
  const care = panel.locator("article").filter({ hasText: "CareShield Insurance" });
  await exact(care, "button", "Select insurance").click();
  await chooseAvailableSlot(patient);
  await expect(patient.getByText("Eligibility at booking")).toBeVisible();
  await expect(patient.getByText("CareShield Insurance", { exact: true })).toBeVisible();
  const reference = await patient.getByText(/^HB-[\da-f-]+$/i).innerText();
  await exact(patient, "link", "My appointments").last().click();
  const booked = patient.locator("article").filter({ hasText: reference });
  await exact(booked, "button", "Appointment details").click();
  await expect(booked.getByText("CareShield Insurance", { exact: true })).toBeVisible();

  await patient.goto(base + "/discovery/doctors");
  await patient.getByLabel("Name", { exact: true }).fill("Dr. Mira Example");
  await exact(patient, "button", "Search").click();
  await exact(patient, "link", "Dr. Mira Example").first().click();
  await exact(patient, "link", "Book Appointment at Example Riverside Hospital").click();
  await expect(panel.getByText("Out of network", { exact: true }).first()).toBeVisible();
  await expect(panel.getByText("The provider timed out.")).toBeVisible();
  await exact(panel, "button", "Continue as self-pay").click();
  await chooseAvailableSlot(patient);
  await expect(patient.getByText(/^Self-pay ·/)).toBeVisible();
  await patient.goto(base + "/insurance/history");
  await expect(exact(patient, "heading", "Insurance history")).toBeVisible();
  await expect(patient.getByText("CareShield Insurance", { exact: false }).first()).toBeVisible();
  await expect(patient.getByText("Approved", { exact: false }).first()).toBeVisible();
  await expect(exact(patient, "link", "View appointment").first()).toBeVisible();
  const search = patient.getByRole("searchbox", { name: "Search eligibility history" });
  await search.fill("Riverside");
  await exact(patient, "button", "Search").click();
  await expect(patient.getByText("Example Riverside Hospital", { exact: false }).first()).toBeVisible();
  await expect(patient.getByText("Example Community Hospital", { exact: false })).toHaveCount(0);

  await login(admin, adminEmail, adminPassword);
  await exact(admin, "link", "Insurance administration").click();
  await expect(exact(admin, "heading", "Verification activity")).toBeVisible();
  const provider = admin.locator("article").filter({ has: admin.getByRole("button", { name: "Deactivate provider" }) })
    .filter({ hasText: "CareShield Insurance" });
  await exact(provider, "button", "Edit configuration").click();
  await expect(admin.getByLabel("Adapter code")).toHaveValue("CARESHIELD");
  await exact(admin, "button", "Save configuration").click();
  await expect(admin.getByText("Insurance configuration saved.")).toBeVisible();
  await admin.getByLabel("Manage", { exact: true }).selectOption("coverage-rules");
  await exact(admin, "button", "Edit configuration").first().click();
  await expect(admin.getByLabel("Coverage percentage")).toBeVisible();
  await exact(admin, "button", "Save configuration").click();
  await expect(admin.getByText("Insurance configuration saved.")).toBeVisible();

  expect(errors).toEqual([]);
  reportEligibility();
  console.log("Stage 4 Chrome workflow passed: four policies, comparison, timeout, preauthorization, insured and self-pay bookings, history, and administrator changes. Zero console errors or failed API requests.");
} finally {
  if (errors.length) console.error(errors.join("\n"));
  await api.dispose();
  await browser.close();
}
