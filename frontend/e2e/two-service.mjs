import { chromium, expect } from "@playwright/test";
import { randomUUID, randomBytes } from "node:crypto";
import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";

const base = process.env.HEALTHBRIDGE_SPLIT_TEST_URL || "http://127.0.0.1:5173";
const email = `split-${randomUUID()}@example.test`;
const password = randomBytes(24).toString("hex");
const localPin=process.env.HEALTHBRIDGE_TEST_CERT_PIN;
const browser = await chromium.launch({...(process.env.CI ? {} : {channel:"chrome"}),
  ...(localPin ? {args:[`--ignore-certificate-errors-spki-list=${localPin}`]} : {})});
const page = await browser.newPage();
try {
  await page.setViewportSize({ width: 320, height: 800 });
  await page.goto(base);
  await expect(page.getByRole("heading", { name: "Find and manage your care" })).toBeVisible();
  await expect(page.getByRole("heading", { name: "System status" })).toHaveCount(0);
  await expect(page.getByRole("button", { name: "Open navigation" })).toBeVisible();
  await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)).toBe(0);
  await page.setViewportSize({ width: 1280, height: 720 });
  await page.goto(`${base}/register/patient`);
  await page.getByLabel("Email", { exact: true }).fill(email);
  await page.getByLabel("Password", { exact: true }).fill(password);
  await page.getByRole("button", { name: "Create account" }).click();
  await expect(page).toHaveURL(/\/login\?registered=1$/);
  await page.getByRole("link", { name: "Sign in securely" }).click();
  await expect(page).toHaveURL(/\/oauth\/sign-in/);
  await page.getByLabel("Email", { exact: true }).fill(email);
  await page.getByLabel("Password", { exact: true }).fill(password);
  await page.getByRole("button", { name: "Sign in" }).click();
  await expect(page).toHaveURL(/\/dashboard$/, { timeout: 30000 });
  await expect(page.getByRole("heading", {name: "Complete your healthcare profile"})).toBeVisible({timeout: 30000});
  await page.getByLabel("Full Name", {exact:true}).fill("Synthetic Split Patient");
  await page.getByRole("button", {name:"Save profile"}).click();
  await expect(page.getByRole("heading", {name:"Patient dashboard"})).toBeVisible({timeout:20000});
  await page.reload();
  await expect(page.getByRole("heading", {name:"Patient dashboard"})).toBeVisible({timeout:20000});
  if (base.startsWith("https://")) {
    const session=(await page.context().cookies()).find(cookie=>cookie.name==="HB_OAUTH_SESSION");
    expect(session?.secure).toBe(true);
    expect(session?.httpOnly).toBe(true);
  }
  const outageContainer = process.env.HEALTHBRIDGE_TEST_OAUTH_OUTAGE_CONTAINER;
  if (outageContainer) {
    if (!/^healthbridge-two-service-(?:tls-preview|hardened|preview)-oauth-service-1$/.test(outageContainer)) {
      throw new Error("The outage target must be an isolated HealthBridge preview OAuth container.");
    }
    const accessToken = await page.evaluate(async () => {
      const csrf = await (await fetch("/api/v1/auth/csrf")).json();
      const response = await fetch("/api/v1/auth/refresh", { method: "POST", headers: { "X-XSRF-TOKEN": csrf.token } });
      if (!response.ok) throw new Error("Session refresh failed");
      return (await response.json()).accessToken;
    });
    const protectedStatus = path => page.evaluate(async ({ path, accessToken }) => {
      const response = await fetch(path, { headers: { Authorization: `Bearer ${accessToken}` } });
      return response.status;
    }, { path, accessToken });
    expect(await protectedStatus("/api/v1/auth/me")).toBe(200);
    execFileSync("docker", ["stop", outageContainer], { stdio: "ignore" });
    try {
      expect(await protectedStatus("/api/v1/auth/me")).toBe(200);
      expect(await protectedStatus("/api/v1/medical-records/me")).toBe(503);
    } finally {
      execFileSync("docker", ["start", outageContainer], { stdio: "ignore" });
    }
    await expect.poll(async () => page.evaluate(async () => (await fetch("/oauth-readyz")).status), { timeout: 120000 }).toBe(200);
    // The in-memory browser session needs a new authorization after the OAuth restart.
    await page.goto(`${base}/login`);
    await page.getByRole("link", { name: "Sign in securely" }).click();
    await page.getByLabel("Email", { exact: true }).fill(email);
    await page.getByLabel("Password", { exact: true }).fill(password);
    await page.getByRole("button", { name: "Sign in" }).click();
    await expect(page.getByRole("heading", {name:"Patient dashboard"})).toBeVisible({timeout:30000});
    console.log("OAuth outage preserved locally validated Core access, denied sensitive access, and recovered after restart.");
  }
  const status = await page.evaluate(async () => {
    const sessionPost = async (path) => {
      const csrf = await (await fetch("/api/v1/auth/csrf")).json();
      return fetch(path, {method:"POST", headers:{"X-XSRF-TOKEN":csrf.token}});
    };
    const refreshed = await sessionPost("/api/v1/auth/refresh");
    if (!refreshed.ok) return {refresh:refreshed.status};
    const {accessToken} = await refreshed.json();
    const protectedRequest = (path, token) => fetch(path, {headers:{Authorization:`Bearer ${token}`}});
    const me = await protectedRequest("/api/v1/auth/me",accessToken);
    const invalid = await protectedRequest("/api/v1/auth/me",accessToken.replace(/\.[^.]+$/, ".invalid"));
    const denied = await protectedRequest("/api/v1/admin/verifications",accessToken);
    const records = await protectedRequest("/api/v1/medical-records/me",accessToken);
    const logout = await sessionPost("/api/v1/auth/logout");
    const after = await sessionPost("/api/v1/auth/refresh");
    return {refresh:refreshed.status,me:me.status,invalid:invalid.status,denied:denied.status,records:records.status,logout:logout.status,after:after.status};
  });
  expect(status).toEqual({refresh:200,me:200,invalid:401,denied:403,records:200,logout:204,after:401});
  await page.goto(`${base}/login`);
  await page.getByRole("link", {name:"Sign in securely"}).click();
  await page.getByLabel("Email",{exact:true}).fill(email);
  await page.getByLabel("Password",{exact:true}).fill(password);
  await page.getByRole("button",{name:"Sign in"}).click();
  await expect(page.getByRole("heading",{name:"Patient dashboard"})).toBeVisible({timeout:30000});
  await page.goto(`${base}/account-security`);
  const nextPassword=randomBytes(24).toString("hex");
  await page.getByLabel("Current password").fill(password);
  await page.getByLabel("New password").fill(nextPassword);
  await page.getByRole("button",{name:"Change password"}).click();
  await expect(page).toHaveURL(/\/login$/);
  await page.getByRole("link",{name:"Sign in securely"}).click();
  await page.getByLabel("Email",{exact:true}).fill(email);
  await page.getByLabel("Password",{exact:true}).fill(nextPassword);
  await page.getByRole("button",{name:"Sign in"}).click();
  await expect(page.getByRole("heading",{name:"Patient dashboard"})).toBeVisible({timeout:30000});
  console.log("Two-service browser registration, PKCE sign-in, profile onboarding, session restoration, JWT rejection, role and clinical authorization, logout and password change passed.");
  const adminEnvironment=process.env.HEALTHBRIDGE_SPLIT_ADMIN_ENV;
  if (adminEnvironment) {
    const config=Object.fromEntries(readFileSync(adminEnvironment,"utf8").split(/\r?\n/)
      .filter(line=>line.includes("=")).map(line=>[line.slice(0,line.indexOf("=")),line.slice(line.indexOf("=")+1)]));
    const admin=await browser.newPage();
    await admin.goto(`${base}/login`);
    await admin.getByRole("link",{name:"Sign in securely"}).click();
    await admin.getByLabel("Email",{exact:true}).fill(config.HEALTHBRIDGE_ADMIN_EMAIL);
    await admin.getByLabel("Password",{exact:true}).fill(config.HEALTHBRIDGE_ADMIN_PASSWORD);
    await admin.getByRole("button",{name:"Sign in"}).click();
    await expect(admin.getByRole("heading",{name:"Admin dashboard"})).toBeVisible({timeout:30000});
    await admin.goto(`${base}/admin/system`);
    await expect(admin.getByText("OAuth service",{exact:true})).toBeVisible();
    await expect(admin.getByText("MySQL",{exact:true})).toBeVisible();
    await expect(admin.getByText("Published identity events",{exact:true})).toBeVisible();
    console.log("Administrator identity operations and health metrics are visible.");
  }
} finally {
  await browser.close();
}
