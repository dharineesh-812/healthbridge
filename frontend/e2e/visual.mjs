import { chromium, expect, request } from "@playwright/test";
import { randomBytes } from "node:crypto";
import { mkdir, readFile } from "node:fs/promises";
import { resolve } from "node:path";
import { createRequire } from "node:module";

const axePath = createRequire(import.meta.url).resolve("axe-core/axe.min.js");

const baseURL = process.env.HEALTHBRIDGE_UI_URL ?? "http://127.0.0.1:5173";
const phase = process.argv[2] ?? "after";
if (!["before", "after"].includes(phase)) throw new Error("Expected before or after.");
const output = process.env.HEALTHBRIDGE_VISUAL_OUTPUT
  ? resolve(process.env.HEALTHBRIDGE_VISUAL_OUTPUT)
  : resolve(import.meta.dirname, "../../docs/screenshots/frontend");
await mkdir(output, { recursive: true });
const browser = await chromium.launch({ channel: "chrome" });
const api = await request.newContext({ baseURL });
const tag = randomBytes(6).toString("hex");
const password = randomBytes(20).toString("hex");
const roles = {
  patient: { fullName: "Avery Morgan" },
  doctor: { fullName: "Dr. Riley Example", registrationNumber: "HB-VIS-" + tag, specialization: "General Medicine", experienceYears: 8 },
  researcher: { fullName: "Jordan Example", institution: "Example Institute", researchDomain: "Healthcare systems" },
};
const env = Object.fromEntries((await readFile(new URL("../../.env", import.meta.url), "utf8")).split(/\r?\n/).flatMap(line => {
  const pair = /^([A-Z][A-Z_0-9]*)=(.*)$/.exec(line);
  return pair ? [[pair[1], pair[2].trim()]] : [];
}));
async function create(role) {
  const email = "visual-" + role + "-" + tag + "@example.test";
  const csrf = await (await api.get("/api/v1/auth/csrf")).json();
  const response = await api.post("/api/v1/auth/register/" + role, {
    data: { email, password, profile: roles[role] }, headers: { "X-XSRF-TOKEN": csrf.token },
  });
  expect(response.status()).toBe(201);
  return email;
}
async function signIn(page, email, secret = password) {
  await page.goto(baseURL + "/login");
  await page.getByLabel("Email", { exact: true }).fill(email);
  await page.getByLabel("Password", { exact: true }).fill(secret);
  await page.getByRole("button", { name: "Sign in", exact: true }).click();
  await page.waitForURL("**/dashboard");
  await expect(page.getByRole("heading", { level: 1 })).toBeVisible();
}
async function show(page, url, accountAware = false) {
  const session = accountAware ? page.waitForResponse(response => response.url().endsWith("/api/v1/auth/me") && response.ok()) : null;
  await page.goto(baseURL + url);
  await expect(page).toHaveURL(baseURL + url);
  await expect(page.locator("main h1").first()).toBeVisible();
  if (session) await session;
  await expect(page.locator("main .loading-state")).toHaveCount(0, { timeout: 20000 });
  await page.evaluate(() => document.fonts.ready);
  await expect.poll(() => page.locator("main img:not([loading=lazy])").evaluateAll(images =>
    images.every(image => image.complete && image.naturalWidth > 0))).toBe(true);
}
async function capture(page, name, width) {
  await page.setViewportSize({ width, height: width < 768 ? 860 : 1000 });
  await page.screenshot({ path: resolve(output, phase + "-" + name + "-" + width + ".jpg"), type: "jpeg", quality: 80 });
}
async function checkAccessibility(page, name) {
  await page.addScriptTag({path: axePath});
  const result = await page.evaluate(() => window.axe.run({runOnly: {type: "tag", values: ["wcag2a", "wcag2aa", "wcag21a", "wcag21aa"]}}));
  const violations = result.violations.map(({id, impact, nodes}) => ({id, impact, targets: nodes.map(node => node.target)}));
  expect(violations, `Accessibility findings on ${name}`).toEqual([]);
}
const errors = [];
const record = page => {
  page.on("pageerror", error => errors.push(error.message));
  page.on("console", entry => {
    if (entry.type() === "error" && !entry.text().startsWith("Failed to load resource:")) errors.push(entry.text());
  });
  page.on("requestfailed", req => {
    const failure = req.failure()?.errorText;
    if (failure !== "net::ERR_ABORTED") errors.push(failure + " " + new URL(req.url()).pathname);
  });
  page.on("response", response => {
    const path = new URL(response.url()).pathname;
    if (path.startsWith("/api/") && response.status() >= 400 && !(response.status() === 401 && path === "/api/v1/auth/refresh"))
      errors.push(response.status() + " " + path);
  });
};
try {
  const patient = await browser.newPage({ viewport: { width: 1440, height: 1000 } });
  const visitor = await browser.newPage({ viewport: { width: 1440, height: 1000 } });
  record(patient);
  record(visitor);
  for (const [path, name] of [["/", "landing"], ["/login", "login"], ["/discovery/doctors", "discovery"]]) {
    await show(visitor, path);
    await capture(visitor, name, 1440);
    if (phase === "after") await checkAccessibility(visitor, name);
    if (phase === "after" && name === "discovery") await capture(visitor, name, 2560);
  }
  if (phase === "after") {
    await show(visitor, "/");
    await capture(visitor, "landing", 390);
    await visitor.getByLabel("Doctor name", {exact: true}).fill("Example");
    await visitor.getByRole("search", {name: "Provider directory"}).getByRole("button", {name: "Search"}).click();
    await expect(visitor).toHaveURL(/\/discovery\/doctors\?name=Example$/);
    await expect(visitor.getByLabel("Name", {exact: true})).toHaveValue("Example");
  }
  const patientEmail = await create("patient");
  await signIn(patient, patientEmail);
  await capture(patient, "patient", 1440);
  if (phase === "after") {
    await checkAccessibility(patient, "patient dashboard");
    await capture(patient, "patient", 2560);
    await show(patient, "/medical-records");
    await capture(patient, "medical", 1440);
  }
  await show(patient, "/dashboard");
  await capture(patient, "patient", 390);
  if (phase === "after") {
    const checks = [
      [visitor, ["/", "/login", "/register", "/register/patient", "/register/doctor", "/register/researcher",
        "/discovery/doctors", "/discovery/hospitals", "/discovery/match"]],
      [patient, ["/dashboard", "/profile", "/appointments", "/waitlist", "/insurance", "/insurance/history",
        "/medical-records", "/medical-records/history", "/medical-records/access", "/research/participation", "/notifications"]],
    ];
    const doctors = await (await api.get("/api/v1/doctors?size=1")).json();
    if (doctors[0]) {
      const doctor = "/discovery/doctors/" + doctors[0].doctor_id;
      const booking = "/booking/" + doctors[0].affiliation_id;
      checks[1][1].push(doctor, "/discovery/hospitals/" + doctors[0].hospital_id, booking);
      await show(patient, doctor, true);
      await capture(patient, "doctor-profile", 1440);
      await patient.locator(`a[href="${booking}"]`).click();
      await expect(patient).toHaveURL(baseURL + booking);
      await expect(patient.getByRole("heading", {name: "Book appointment", exact: true})).toBeVisible();
      await capture(patient, "booking", 1440);
      await checkAccessibility(patient, "appointment booking");
    }
    const admin = await browser.newPage({ viewport: { width: 1440, height: 1000 } });
    record(admin);
    if (!env.HEALTHBRIDGE_ADMIN_EMAIL || !env.HEALTHBRIDGE_ADMIN_PASSWORD) throw new Error("Local administrator is required for this check.");
    await signIn(admin, env.HEALTHBRIDGE_ADMIN_EMAIL, env.HEALTHBRIDGE_ADMIN_PASSWORD);
    await capture(admin, "admin", 1440);
    await show(admin, "/admin/system");
    await capture(admin, "operations", 1440);
    await checkAccessibility(admin, "system operations");
    checks.push([admin, ["/dashboard", "/admin/accounts", "/admin/providers", "/appointments", "/admin/insurance", "/admin/medical-records", "/admin/research", "/admin/system", "/notifications", "/profile"]]);
    for (const role of ["doctor", "researcher"]) {
      const page = await browser.newPage({ viewport: { width: 1440, height: 1000 } });
      record(page);
      const email = await create(role);
      await signIn(page, email);
      await show(page, "/verification");
      await show(admin, "/admin/accounts");
      await admin.getByRole("searchbox", { name: "Search accounts" }).fill(email);
      await admin.getByRole("button", { name: "Search", exact: true }).click();
      const card = admin.locator("article").filter({ hasText: email });
      await card.getByRole("button", { name: "APPROVED" }).click();
      await expect(card).toHaveCount(0);
      await show(page, "/dashboard");
      await capture(page, role, 1440);
      const routes = role === "doctor" ? ["/appointments", "/doctor/schedule", "/medical-records/shared"] :
        ["/research/projects", "/research/projects/new", "/research/cohorts", "/research/datasets", "/research/analytics"];
      checks.push([page, ["/dashboard", "/profile", "/notifications", ...routes]]);
    }
    let passed = 0;
    for (const [page, routes] of checks) {
      await page.setViewportSize({ width: 1440, height: 1000 });
      for (const route of routes) {
        await show(page, route, /^\/discovery\/(doctors|hospitals)\//.test(route));
        for (const width of [360, 390, 768, 1024, 1280, 1440, 1920, 2560]) {
          await page.setViewportSize({ width, height: 900 });
          await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth - innerWidth),
            { message: "Horizontal overflow at " + width + "px on " + route }).toBeLessThanOrEqual(1);
          const gutter = width < 640 ? 16 : width < 1024 ? 20 : width < 1536 ? 24 : 32;
          await expect.poll(() => page.evaluate(gutter => {
            const width = document.documentElement.clientWidth;
            const main = document.querySelector(".workspace-main");
            const shell = document.querySelector(".site-header .shell");
            if (main) {
              const bounds = main.getBoundingClientRect();
              const header = document.querySelector(".workspace-header").getBoundingClientRect();
              return Math.abs(bounds.right - width) <= 1 && Math.abs(bounds.left - header.left) <= 1 &&
                parseFloat(getComputedStyle(main).paddingLeft) === gutter;
            }
            if (shell) return Math.abs(shell.getBoundingClientRect().left - gutter) <= 1 &&
              Math.abs(shell.getBoundingClientRect().right - width + gutter) <= 1;
            return true;
          }, gutter), { message: "Fluid layout at " + width + "px on " + route }).toBe(true);
          passed++;
        }
      }
    }
    await patient.setViewportSize({ width: 1440, height: 1000 });
    await show(patient, "/dashboard");
    const expanded = await patient.locator(".workspace-main").evaluate(element => element.getBoundingClientRect().width);
    await patient.getByRole("button", { name: "Collapse sidebar" }).click();
    await expect.poll(() => patient.locator(".workspace-main").evaluate(element => element.getBoundingClientRect().width)).toBeGreaterThan(expanded);
    await patient.getByRole("button", { name: "Expand sidebar" }).click();
    const mobile = await browser.newPage({ viewport: { width: 390, height: 860 }, isMobile: true, hasTouch: true });
    record(mobile);
    await signIn(mobile, patientEmail);
    const toggle = mobile.getByRole("button", { name: "Open navigation" });
    await expect(toggle).toBeVisible();
    await toggle.focus();
    await mobile.keyboard.press("Enter");
    await expect(mobile.getByRole("dialog", { name: "Navigation" })).toBeVisible();
    await mobile.keyboard.press("Escape");
    await expect(toggle).toBeFocused();
    await toggle.tap();
    await mobile.getByRole("dialog", { name: "Navigation" }).getByRole("link", { name: "My insurance" }).tap();
    await expect(mobile.getByRole("heading", { name: "My insurance", exact: true })).toBeVisible();
    await expect(mobile.locator("main")).toBeFocused();
    await show(mobile, "/discovery/doctors");
    const filters = mobile.getByRole("button", { name: "Filters", exact: true });
    await filters.tap();
    await expect(mobile.getByRole("dialog", { name: "Filters" })).toBeVisible();
    await mobile.getByRole("dialog", { name: "Filters" }).getByLabel("City", { exact: true }).fill("Pune");
    await mobile.getByRole("button", { name: "Apply filters" }).tap();
    await expect(mobile.getByRole("button", { name: "Remove City filter" })).toBeVisible();
    await mobile.getByRole("button", { name: "Remove City filter" }).tap();
    await expect(mobile.getByRole("button", { name: "Remove City filter" })).toHaveCount(0);
    console.log(passed + " route-width checks and six accessibility scans passed. Mobile navigation and provider filters passed keyboard and touch checks.");
  }
  expect(errors).toEqual([]);
  console.log("Captured " + phase + " screenshots. No unexpected API errors or uncaught page errors.");
} finally {
  await api.dispose();
  await browser.close();
}
