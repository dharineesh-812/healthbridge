import { chromium, expect } from "@playwright/test";
import { readFileSync } from "node:fs";

const base = process.env.HEALTHBRIDGE_SPLIT_TEST_URL || "http://127.0.0.1:5173";
const local = Object.fromEntries(readFileSync(new URL("../../.env", import.meta.url),"utf8")
  .split(/\r?\n/).filter(line => line.includes("=")).map(line => [line.slice(0,line.indexOf("=")),line.slice(line.indexOf("=")+1)]));
const browser = await chromium.launch({channel:"chrome"});
const page = await browser.newPage();
try {
  await page.goto(`${base}/login`);
  await page.getByRole("link",{name:"Sign in securely"}).click();
  await page.getByLabel("Email",{exact:true}).fill(local.HEALTHBRIDGE_ADMIN_EMAIL);
  await page.getByLabel("Password",{exact:true}).fill(local.HEALTHBRIDGE_ADMIN_PASSWORD);
  await page.getByRole("button",{name:"Sign in"}).click();
  await expect(page.getByRole("heading",{name:"Admin dashboard"})).toBeVisible({timeout:30000});
  const verified = await page.evaluate(async () => {
    const csrf=await (await fetch("/api/v1/auth/csrf")).json();
    const response=await fetch("/api/v1/auth/refresh",{method:"POST",headers:{"X-XSRF-TOKEN":csrf.token}});
    if (!response.ok) return false;
    const {accessToken}=await response.json();
    const me=await fetch("/api/v1/auth/me",{headers:{Authorization:`Bearer ${accessToken}`}});
    const identity=await me.json();
    const admin=await fetch("/api/v1/admin/verifications",{headers:{Authorization:`Bearer ${accessToken}`}});
    const users=await fetch("/api/v1/auth/admin/users");
    return me.ok && identity.role==="ADMIN" && admin.ok && users.ok;
  });
  expect(verified).toBe(true);
  console.log("Previously migrated administrator credentials and both service authorization boundaries passed.");
} finally {
  await browser.close();
}
