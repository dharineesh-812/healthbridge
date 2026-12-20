import { chromium, expect } from "@playwright/test";
import { randomBytes, randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
import { splitMode, openSignIn, splitApiLogin } from "./split-auth.mjs";
const base = "http://127.0.0.1:5173";
const local = Object.fromEntries(
  readFileSync(new URL("../../.env", import.meta.url), "utf8")
    .split(/\r?\n/)
    .filter((line) => line.includes("="))
    .map((line) => [
      line.slice(0, line.indexOf("=")),
      line.slice(line.indexOf("=") + 1),
    ]),
);
const tag = randomUUID().slice(0, 12),
  email = "discovery-" + tag + "@example.test",
  password = randomBytes(24).toString("hex");
const name = "Synthetic Doctor " + tag,
  hospital = "Synthetic Hospital " + tag;
const browser = await chromium.launch({ channel: "chrome" });
const doc = await browser.newPage(),
  admin = await browser.newPage(),
  patient = await browser.newPage();
async function login(page, email, password) {
  await openSignIn(page,base);
  await page.getByLabel("Email", { exact: true }).fill(email);
  await page.getByLabel("Password", { exact: true }).fill(password);
  await page.getByRole("button", { name: "Sign in" }).click();
  await expect(page.getByRole("heading", { level: 1 })).toContainText(
    "dashboard",
    { timeout: 20000 },
  );
}
const card = (page, text) => page.locator("article").filter({ hasText: text });
async function providerCard(page, text) {
  await expect(page.getByText("Loading…", { exact: true })).not.toBeVisible({ timeout: 15000 });
  const match = card(page, text);
  const next = page.getByRole("button", { name: "Next", exact: true });
  for (let pageNumber = 0; pageNumber < 60; pageNumber++) {
    if (await match.count()) return match;
    if (await next.isDisabled()) break;
    const first = page.locator("article").first();
    const previous = await first.innerText();
    await next.click();
    await expect(first).not.toHaveText(previous, { timeout: 15000 });
  }
  await expect(match).toBeVisible({ timeout: 15000 });
  return match;
}
const doctors = async () => {
  const r = await patient.request.get(
    base + "/api/v1/doctors?name=" + encodeURIComponent(name),
  );
  expect(r.status()).toBe(200);
  return r.json();
};
try {
  await doc.goto(base + "/register/doctor");
  const fields={Email:email,Password:password,...(!splitMode ? {"Full Name":name,"Registration Number":tag,Specialization:"General Medicine","Experience Years":"7"} : {})};
  for (const [label, v] of Object.entries(fields))
    await doc.getByLabel(label, { exact: true }).fill(v);
  await doc.getByRole("button", { name: "Create account" }).click();
  await expect(doc).toHaveURL(/registered=1/);
  if (splitMode) await splitApiLogin(browser,base,email,password,{fullName:name,registrationNumber:tag,specialization:"General Medicine",experienceYears:7},"doctor");
  await login(
    admin,
    local.HEALTHBRIDGE_ADMIN_EMAIL,
    local.HEALTHBRIDGE_ADMIN_PASSWORD,
  );
  await admin.getByRole("link", { name: "Accounts & verification" }).click();
  await admin.getByRole("searchbox", {name: "Search accounts"}).fill(email);
  await admin.getByRole("button", {name: "Search", exact: true}).click();
  await card(admin, email)
    .getByRole("button", { name: "APPROVED", exact: true })
    .click();
  await admin.getByRole("link", { name: "Provider directory", exact: true }).click();
  await admin.getByLabel("Name", { exact: true }).fill(hospital);
  await admin.getByLabel("City", { exact: true }).fill("Test City");
  await admin.getByLabel("Address", { exact: true }).fill("Synthetic Street");
  const createdHospital = admin.waitForResponse(response =>
    new URL(response.url()).pathname === "/api/v1/admin/hospitals" && response.request().method() === "POST");
  await admin.getByRole("button", { name: "Add hospital" }).click();
  expect((await createdHospital).ok()).toBe(true);
  await expect(admin.getByLabel("Name", { exact: true })).toHaveValue("", { timeout: 15000 });
  const hospitalReview = await providerCard(admin, hospital);
  await expect(hospitalReview).toContainText("PENDING");
  expect(
    await (
      await patient.request.get(
        base + "/api/v1/hospitals?name=" + encodeURIComponent(hospital),
      )
    ).json(),
  ).toHaveLength(0);
  await hospitalReview
    .getByRole("button", { name: "Approve", exact: true })
    .click();
  await expect(hospitalReview).toContainText("APPROVED");
  await login(doc, email, password);
  await doc.getByRole("link", { name: "Schedule & affiliations", exact: true }).click();
  await doc
    .getByLabel("Hospital", { exact: true })
    .selectOption({ label: hospital });
  await doc.getByLabel("Consultation fee (INR)").fill("450");
  await doc.getByRole("button", { name: "Request affiliation" }).click();
  await expect(card(doc, hospital).first()).toContainText("PENDING");
  expect(await doctors()).toHaveLength(0);
  await admin.getByLabel("Manage providers").selectOption("affiliations");
  const affiliationReview = await providerCard(admin, hospital);
  await affiliationReview
    .getByRole("button", { name: "Approve", exact: true })
    .click();
  await expect(affiliationReview).toContainText("APPROVED");
  await doc.reload();
  await doc
    .getByLabel("Verified affiliation")
    .selectOption({ label: hospital });
  await doc.getByRole("button", { name: "Create schedule" }).click();
  await expect(
    doc.getByRole("button", { name: "Edit schedule" }),
  ).toBeVisible();
  await doc.getByLabel("First day of leave").fill("2030-01-07");
  await doc.getByLabel("Last day of leave").fill("2030-01-07");
  await doc.getByRole("button", { name: "Add leave" }).click();
  await expect(doc.getByRole("button", { name: "Remove leave" })).toBeVisible();
  const visible = await doctors();
  expect(visible).toHaveLength(1);
  expect(
    await (
      await patient.request.get(
        base +
          "/api/v1/doctors?date=2030-01-07&name=" +
          encodeURIComponent(name),
      )
    ).json(),
  ).toHaveLength(0);
  await patient.goto(base + "/discovery/doctors");
  await patient.getByLabel("Name", { exact: true }).fill(name);
  await patient.getByRole("button", { name: "Search", exact: true }).click();
  await patient.getByRole("link", { name, exact: true }).click();
  await expect(
    patient.getByRole("heading", { name: "Consultation schedules" }),
  ).toBeVisible();
  await expect(patient.getByText(/Leave: 2030-01-07/)).toBeVisible();
  await patient.getByRole("link", { name: hospital, exact: true }).click();
  await expect(patient.getByRole("heading", { name: hospital })).toBeVisible();
  await patient.getByRole("link", { name: "Match preferences" }).click();
  await patient.getByLabel("Required city").fill("Test City");
  await patient.getByLabel("Preferred city").fill("Test City");
  await patient.getByRole("button", { name: "Find matches" }).click();
  await expect(
    patient.getByText("100% preference match").first(),
  ).toBeVisible();
  await doc.getByRole("button", { name: "Remove leave" }).click();
  await expect(doc.getByRole("button", { name: "Remove leave" })).toHaveCount(
    0,
  );
  console.log(
    "Verified hospital and affiliation review, visibility, schedule, leave, doctor and hospital details, filters and explained ranking in Chrome.",
  );
} catch (error) {
  for (const page of [doc, admin, patient]) {
    console.error(page.url(), await page.locator("[role=alert]").allTextContents(), await page.locator("h1,h2").allTextContents());
  }
  throw error;
} finally {
  await browser.close();
}
