
import { chromium, expect, request } from "@playwright/test";
import { randomUUID } from "node:crypto";
import { mkdir, readFile } from "node:fs/promises";
import { resolve } from "node:path";
import { trackBrowserPost } from "./performance-summary.mjs";
import { splitMode, openSignIn, splitApiLogin } from "./split-auth.mjs";

const base = "http://127.0.0.1:5173";
const fixture = Object.fromEntries((await readFile(new URL("../../.env", import.meta.url), "utf8")).split(/\r?\n/).flatMap(line => {
  const match = /^([A-Z0-9_]+)=(.*)$/.exec(line);
  return match ? [[match[1], match[2].trim()]] : [];
}));
const secret = process.env.HEALTHBRIDGE_RESEARCH_DEMO_PASSWORD || fixture.HEALTHBRIDGE_RESEARCH_DEMO_PASSWORD;
if (!secret) throw new Error("The development research fixture password is required.");
const browser = await chromium.launch({channel:"chrome"});
const output = process.env.HEALTHBRIDGE_VISUAL_OUTPUT
  ? resolve(process.env.HEALTHBRIDGE_VISUAL_OUTPUT) : resolve(import.meta.dirname,"../../docs/screenshots/research");
await mkdir(output,{recursive:true});
const title = "Synthetic access lifecycle " + randomUUID().slice(0,8);
const errors = [];
const contexts = [];
const patientEmail = n => "research-patient-" + String(n).padStart(3,"0") + "@example.test";
const named = (page,role,name) => page.getByRole(role,{name,exact:true});
const button = (page,name) => named(page,"button",name);

async function page(width = 1440) {
  const instance = await browser.newPage({viewport:{width,height:width<500?850:1050},acceptDownloads:true});
  instance.on("pageerror",error => errors.push(error.message));
  instance.on("console",entry => { if (entry.type()==="error") errors.push(entry.text()+" "+(entry.location().url ? new URL(entry.location().url).pathname : "")); });
  instance.on("requestfailed",req => { if (req.failure()?.errorText !== "net::ERR_ABORTED") errors.push(new URL(req.url()).pathname); });
  instance.on("response",response => {
    const path = new URL(response.url()).pathname;
    if (response.status() >= 400) errors.push(response.status() + " " + path);
  });
  return instance;
}
async function signIn(page,email,password = secret) {
  await openSignIn(page,base);
  await page.getByLabel("Email",{exact:true}).fill(email);
  await page.getByLabel("Password",{exact:true}).fill(password);
  await button(page,"Sign in").click();
  await expect(page.getByRole("heading",{level:1})).toContainText("dashboard",{timeout:20000});
}
async function session(email,password = secret) {
  const client = await request.newContext({baseURL:base+"/api/v1/"});
  contexts.push(client);
  let token;
  async function call(path, method="GET", data, wanted=200) {
    const headers = token ? {Authorization:"Bearer "+token} : {};
    if (method!=="GET") headers["X-XSRF-TOKEN"]=(await (await client.get("auth/csrf")).json()).token;
    const response = await client.fetch(path,{method,headers,data});
    expect(response.status(),path).toBe(wanted);
    return response;
  }
  token = splitMode ? await splitApiLogin(browser,base,email,password) : (await (await call("auth/login","POST",{email,password})).json()).accessToken;
  return call;
}
async function capture(page,name) {
  for (const width of [360,390,768,1024,1440,1920]) {
    await page.setViewportSize({width,height:950});
    await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth-innerWidth)).toBeLessThanOrEqual(1);
  }
  const width = name.includes("mobile") ? 390 : 1440;
  await page.setViewportSize({width,height:950});
  await page.screenshot({path:resolve(output,name+".jpg"),type:"jpeg",quality:81});
}

try {
  const researcher = await page();
  const reportDatasetSubmission = trackBrowserPost(researcher, /\/datasets\/generate$/, "dataset job submission (browser HTTP)");
  const admin = await page();
  const patient = await page(390);
  const decline = await page();
  await signIn(researcher,"research-demo@example.test");
  if (process.env.HEALTHBRIDGE_VISUAL_OUTPUT) await capture(researcher,"verified-researcher-dashboard");
  await named(researcher,"link","Create proposal").first().click();
  await expect(named(researcher,"heading","Create research proposal")).toBeVisible();
  await researcher.getByLabel("Research title (required)").fill(title);
  await researcher.getByLabel("Research description (required)").fill("Synthetic educational verification of consent.");
  await button(researcher,"Next").click();
  await researcher.getByLabel("Research objectives (required)").fill("Verify aggregate release from a synthetic cohort.");
  await researcher.getByLabel("Intended data usage (required)").fill("Demonstrate purpose-limited educational access.");
  await researcher.getByLabel("Expected outcomes (required)").fill("Aggregate count bands.");
  await button(researcher,"Next").click();
  await researcher.getByLabel("Age group",{exact:true}).check();
  await button(researcher,"Next").click();
  await researcher.getByLabel("Minimum age").fill("18");
  await researcher.getByLabel("Maximum age").fill("29");
  await button(researcher,"Next").click();
  await researcher.getByLabel("Privacy and ethical considerations (required)").fill("Synthetic data and fixed dimensions only.");
  await researcher.getByLabel("Request aggregate CSV export").check();
  await button(researcher,"Next").click();
  await button(researcher,"Save draft").click();
  await expect(researcher).toHaveURL(/\/research\/projects\/[\da-f-]+$/i,{timeout:20000});
  await expect(named(researcher,"heading",title)).toBeVisible({timeout:15000});
  const projectPath = new URL(researcher.url()).pathname;
  const project = projectPath.split("/").at(-1);
  await button(researcher,"Submit proposal").click();
  await button(researcher,"Submit project").click();
  await expect(researcher.getByText("Submitted",{exact:true})).toBeVisible();
  await capture(researcher,"proposal-desktop");

  await signIn(admin,fixture.HEALTHBRIDGE_ADMIN_EMAIL,fixture.HEALTHBRIDGE_ADMIN_PASSWORD);
  await admin.goto(base+"/admin/research");
  await admin.getByRole("searchbox",{name:"Search projects"}).fill(title);
  await button(admin,"Search").click();
  await expect(admin.getByRole("table",{name:"Research proposals"}).getByRole("row")).toHaveCount(2);
  await capture(admin,"administration-mobile");
  await admin.setViewportSize({width:1440,height:1050});
  await named(admin,"link",title).click();
  await expect(named(admin,"heading",title)).toBeVisible({timeout:15000});
  await button(admin,"Approve").click();
  await admin.getByLabel("Age group",{exact:true}).check();
  await admin.getByLabel("Allow aggregate CSV with patient permission").check();
  await admin.getByLabel("Review notes (required)").fill("Synthetic aggregate scope, retention, and export reviewed.");
  await button(admin,"Confirm approve").click();
  await expect(admin.getByText("Approved categories",{exact:true})).toBeVisible();
  await capture(admin,"administrator-desktop");

  await researcher.reload();
  await button(researcher,"Preview eligible cohort").click();
  await expect(researcher.getByText("30–39",{exact:true})).toBeVisible();
  await button(researcher,"Start recruitment").click();
  await button(researcher,"Confirm recruitment").click();
  await expect(researcher.getByText("Active",{exact:true})).toBeVisible();

  const ownApi = await session("research-demo@example.test");
  const otherResearcher = await session("research-demo-1@example.test");
  await otherResearcher("research/projects/"+project,"GET",undefined,404);
  await ownApi("medical-records/"+randomUUID(),"GET",undefined,404);
  const researcherActivity = await (await ownApi("research/projects/"+project+"/activity")).json();
  expect(researcherActivity.items.every(event => event.event !== "CONSENT_REQUESTED")).toBe(true);

  await signIn(patient,patientEmail(1));
  await patient.getByRole("button",{name:/Notifications/}).click();
  const notice = patient.getByRole("dialog",{name:"Notifications"}).getByRole("article")
    .filter({hasText:"A voluntary research participation request is available."}).first();
  await named(notice,"link","View update").click();
  await expect(patient).toHaveURL(/\/research\/participation\/[\da-f-]+$/i);
  await expect(named(patient,"heading",title)).toBeVisible();
  await patient.goto(base+"/research/participation");
  const grantCard = patient.getByRole("article").filter({has:named(patient,"heading",title)});
  await button(grantCard,"Review and grant consent").click();
  await expect(button(patient,"Confirm consent")).toBeDisabled();
  await expect(patient.getByLabel("I voluntarily agree to the selected scope")).not.toBeChecked();
  await patient.getByLabel("Age group",{exact:true}).check();
  await patient.getByLabel("Allow use in aggregate CSV exports").check();
  await patient.getByLabel("I voluntarily agree to the selected scope").check();
  await capture(patient,"consent-mobile");
  await button(patient,"Confirm consent").click();
  await expect(named(patient,"dialog","Consent receipt and access history")).toBeVisible();
  await patient.keyboard.press("Escape");

  await signIn(decline,patientEmail(14));
  await decline.goto(base+"/research/participation");
  const declineCard = decline.getByRole("article").filter({has:named(decline,"heading",title)});
  await button(declineCard,"Decline participation").click();
  await button(decline,"Confirm decline").click();
  await expect(declineCard.getByText("Declined",{exact:true})).toBeVisible();

  // One browser grants explicitly and the remaining synthetic fixtures use the same authenticated API.
  for (let i=2;i<=13;i++) {
    const fixturePatient = await session(patientEmail(i));
    const {items} = await (await fixturePatient("research/consent-requests/me")).json();
    const invitation = items.find(item => item.projectId===project);
    expect(invitation).toBeDefined();
    await fixturePatient("research/consent-requests/"+invitation.id+"/grant","POST",
      {categories:["AGE_GROUP"],confirmed:true,exportAllowed:true});
  }

  await button(researcher,"Generate dataset").click();
  const openAnalytics = named(researcher,"link","View analytics");
  await expect(openAnalytics).toBeVisible({timeout:30000});
  await openAnalytics.click();
  await expect(named(researcher,"heading","Age group")).toBeVisible({timeout:15000});
  const dataset = new URL(researcher.url()).pathname.split("/").at(-1);
  await researcher.getByLabel("Analytics dimension").selectOption("AGE_GROUP");
  await expect(researcher.getByText("18–29",{exact:true})).toBeVisible();
  await capture(researcher,"analytics-desktop");
  const download = researcher.waitForEvent("download");
  await button(researcher,"Export aggregate CSV").click();
  await button(researcher,"Download CSV").click();
  expect((await download).suggestedFilename()).toBe("healthbridge-synthetic-research.csv");
  await otherResearcher("research/datasets/"+dataset+"/analytics","GET",undefined,404);
  const ticket = await (await ownApi("research/datasets/"+dataset+"/exports","POST",undefined,201)).json();
  await named(patient,"button","Active consents").click();
  const receipt = patient.getByRole("article").filter({has:named(patient,"heading",title)});
  await button(receipt,"Withdraw consent").click();
  await button(patient,"Confirm withdrawal").click();
  await expect(named(patient,"dialog","Consent receipt and access history")).toBeVisible();
  await expect(named(patient,"dialog","Consent receipt and access history").getByText("Withdrawn",{exact:true})).toBeVisible();
  await ownApi("research/exports/"+ticket.id+"/download","GET",undefined,403);

  await researcher.goto(base+projectPath);
  await expect(researcher.getByText("Invalidated",{exact:true})).toBeVisible();
  await button(researcher,"Regenerate dataset").click();
  await expect(researcher.getByText("Dataset version 2",{exact:true})).toBeVisible();
  await expect(named(researcher,"link","View analytics")).toBeVisible({timeout:30000});
  await admin.goto(base+"/admin/research");
  await expect(named(admin,"heading","Research audit")).toBeVisible();
  await expect(admin.getByText("Dataset exported",{exact:true}).first()).toBeVisible();
  expect(errors).toEqual([]);
  reportDatasetSubmission();
  console.log("Stage 6 Chrome passed proposal creation, review, recruitment, grant and decline, analytics and filtering, CSV export, withdrawal, denied reuse, regeneration, admin audit, and six viewport widths.");
} finally {
  for (const connection of contexts) await connection.dispose();
  await browser.close();
}
