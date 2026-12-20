import { chromium, expect } from "@playwright/test";
import { randomBytes, randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";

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
const run = randomUUID();
const password = randomBytes(24).toString("hex");
const browser = await chromium.launch({ channel: "chrome" });
const page = await browser.newPage();
async function login(email, secret) {
  await page.goto(base + "/login");
  await page.getByLabel("Email", { exact: true }).fill(email);
    await page.getByLabel("Password", { exact: true }).fill(secret);
  await page.getByRole("button", { name: "Sign in" }).click();
  await expect(page.getByRole("heading", { level: 1 })).toContainText(
    "dashboard",
    { timeout: 20000 },
  );
}
try {
  await page.goto(base + "/dashboard");
  await expect(page).toHaveURL(/\/login$/);
  for (const role of ["patient", "doctor", "researcher"]) {
    const email = role + "-" + run + "@example.test";
    await page.goto(base + "/register");
    await page
      .getByRole("link", { name: new RegExp("^" + role + "$", "i") })
      .click();
    await page
      .getByLabel("Full Name", { exact: true })
      .fill("Synthetic " + role);
    await page.getByLabel("Email", { exact: true }).fill(email);
    await page.getByLabel("Password", { exact: true }).fill(password);
    if (role === "doctor") {
      await page.getByLabel("Registration Number").fill(run);
      await page.getByLabel("Specialization").fill("General Medicine");
      await page.getByLabel("Experience Years").fill("5");
    }
    if (role === "researcher") {
      await page.getByLabel("Institution").fill("Example Institute");
      await page.getByLabel("Research Domain").fill("Population health");
    }
    await page.getByRole("button", { name: "Create account" }).click();
    await expect(page).toHaveURL(/registered=1/);
    await login(email, password);
    await expect(page.getByRole("heading", { level: 1 })).toHaveText(
      new RegExp(role, "i"),
    );
    if (role !== "patient")
      await expect(
        page.getByText(/Your verification status is PENDING/),
      ).toBeVisible();
    await page.getByRole("link", { name: "Manage your profile" }).click();
    await page.getByLabel("Full Name").fill("Synthetic edited " + role);
    await page.getByRole("button", { name: "Save profile" }).click();
    await expect(page.getByRole("status")).toHaveText("Profile saved.");
    await page.locator(".account-menu summary").click();
    await page.getByRole("button", { name: "Sign out" }).click();
    await expect(page).toHaveURL(/\/login$/);
  }
  await login(
    local.HEALTHBRIDGE_ADMIN_EMAIL,
    local.HEALTHBRIDGE_ADMIN_PASSWORD,
  );
  await page.getByRole("link", { name: "Accounts & verification" }).click();
  for (const role of ["doctor", "researcher"]) {
    await page.getByRole("searchbox", {name: "Search accounts"}).fill(role + "-" + run + "@example.test");
    await page.getByRole("button", {name: "Search", exact: true}).click();
    const card = page
      .locator("article")
      .filter({ hasText: role + "-" + run + "@example.test" });
    await card.getByRole("button", { name: "APPROVED" }).click();
    await expect(card).toHaveCount(0);
  }
  console.log(
    "Verified registration, authentication, four dashboards, profile updates, approval and logout.",
  );
} finally {
  await browser.close();
}
