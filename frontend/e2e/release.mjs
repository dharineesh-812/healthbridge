import { chromium, expect } from "@playwright/test";
import { readFile } from "node:fs/promises";

const baseURL = process.env.HEALTHBRIDGE_RELEASE_URL ?? "http://127.0.0.1:18080";
const local = ["127.0.0.1", "localhost"].includes(new URL(baseURL).hostname);
if (!local || !process.env.HEALTHBRIDGE_RELEASE_TEST_ENV) throw new Error("Supply the isolated loopback preview settings.");
const settings = Object.fromEntries((await readFile(process.env.HEALTHBRIDGE_RELEASE_TEST_ENV, "utf8"))
  .split(/\r?\n/).filter(line => line.includes("=")).map(line => [line.slice(0,line.indexOf("=")), line.slice(line.indexOf("=")+1)]));
const ignoreHTTPSErrors = process.env.HEALTHBRIDGE_RELEASE_LOCAL_CA === "1";
const browser = await chromium.launch({channel: process.env.HEALTHBRIDGE_BROWSER_CHANNEL});
try {
  const page = await browser.newPage({baseURL, ignoreHTTPSErrors, viewport: {width: 390, height: 860}});
  const errors = [];
  page.on("pageerror", error => errors.push(error.message));
  page.on("console", entry => { if (entry.type() === "error" && !entry.text().includes("401")) errors.push(entry.text()); });
  await page.goto(baseURL);
  await expect(page.getByRole("heading", {name: "Find and manage your care"})).toBeVisible();
  await page.getByLabel("Doctor name").fill("Example");
  await page.getByRole("search", {name: "Provider directory"}).getByRole("button", {name: "Search"}).click();
  await expect(page).toHaveURL(/\/discovery\/doctors\?name=Example$/);
  await expect(page.getByLabel("Name", {exact: true})).toHaveValue("Example");
  expect(await page.evaluate(() => document.documentElement.scrollWidth-innerWidth)).toBeLessThanOrEqual(1);
  await page.goto(baseURL+"/login");
  await page.getByLabel("Email", {exact: true}).fill(settings.HEALTHBRIDGE_ADMIN_EMAIL);
  await page.getByLabel("Password", {exact: true}).fill(settings.HEALTHBRIDGE_ADMIN_PASSWORD);
  await page.getByRole("button", {name: "Sign in", exact: true}).click();
  await expect(page.getByRole("heading", {level: 1})).toContainText("dashboard", {timeout: 20000});
  const refresh = (await page.context().cookies()).find(cookie => cookie.name === "hb_refresh");
  expect(refresh).toMatchObject({secure: true, httpOnly: true, sameSite: "Strict", path: "/api/v1/auth"});
  await page.goto(baseURL+"/admin/system");
  await expect(page.getByRole("heading", {name: "System operations", exact: true})).toBeVisible();
  const health = page.locator("section").filter({has: page.getByRole("heading", {name: "Service health", exact: true})});
  for (const name of ["PostgreSQL", "Redis", "RabbitMQ", "MinIO"]) await expect(health.getByText(name, {exact: true})).toBeVisible();

  const csrf = (await (await page.request.get("/api/v1/auth/csrf")).json()).token;
  const login = await page.request.post("/api/v1/auth/login", {headers: {"X-XSRF-TOKEN": csrf},
    data: {email: settings.HEALTHBRIDGE_ADMIN_EMAIL, password: settings.HEALTHBRIDGE_ADMIN_PASSWORD}});
  expect(login.ok()).toBe(true);
  const {accessToken} = await login.json();
  const auth = {"X-XSRF-TOKEN": csrf, Authorization: "Bearer " + accessToken};
  const registration = await page.request.post("/api/v1/auth/register/patient", {
    headers: auth, data: {email: "blocked-registration@example.test", password: "synthetic-fixture-only",
      profile: {fullName: "Synthetic Example"}},
  });
  expect(registration.status()).toBe(403);
  const blockedAdminWrite = await page.request.post("/api/v1/admin/appointment-slots/generate", {headers: auth});
  expect(blockedAdminWrite.status()).toBe(403);
  await page.locator(".account-menu summary").click();
  await page.getByRole("button", {name: "Sign out", exact: true}).click();
  await expect(page).toHaveURL(/\/login$/);
  expect((await page.context().cookies()).some(cookie => cookie.name === "hb_refresh")).toBe(false);
  expect(errors).toEqual([]);
  console.log("Release browser passed mobile search, secure cookies, refresh on navigation, administrator operations, read-only registration and logout.");
} finally {
  await browser.close();
}
