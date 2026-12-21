
import { chromium, expect, request } from "@playwright/test";
import { mkdir, readFile } from "node:fs/promises";
import { resolve } from "node:path";
import { randomUUID } from "node:crypto";
import { execFile, spawn } from "node:child_process";
import { promisify } from "node:util";
import { reportPerformance } from "./performance-summary.mjs";
import { splitMode, openSignIn, splitApiLogin } from "./split-auth.mjs";

const base="http://127.0.0.1:5173";
const root=resolve(import.meta.dirname,"../..");
const fixture=Object.fromEntries((await readFile(resolve(root,".env"),"utf8")).split(/\r?\n/).flatMap(line => {
  const match=/^([A-Z0-9_]+)=(.*)$/.exec(line);
  return match ? [[match[1],match[2].trim()]] : [];
}));
const browser=await chromium.launch({channel:"chrome"});
const contexts=[];
const errors=[];
const output=resolve(root,"docs/screenshots/operations");
await mkdir(output,{recursive:true});
const restart=process.env.HEALTHBRIDGE_SIMULATE_STAGE7_RESTART==="1";
const simulate=restart || process.env.HEALTHBRIDGE_SIMULATE_STAGE7_OUTAGES==="1";
const docker=(...args) => promisify(execFile)("docker",["compose","--profile","reliability",...args],{cwd:root,timeout:40000});
function devScript(file,...args) {
  return new Promise((done, fail) => {
    const child=spawn("pwsh",["-NoProfile","-File",resolve(root,file),...args],
      {cwd:root,stdio:"ignore",windowsHide:true,timeout:240000});
    child.once("error",fail);
    child.once("exit",(code, signal) => code===0 ? done() : fail(new Error(`${file} exited with ${code ?? signal}`)));
  });
}
async function session(email,password) {
  const context=await request.newContext({baseURL:base+"/api/v1/"});
  contexts.push(context);
  let token;
  async function call(path,method="GET",data,status=200) {
    const headers=token ? {Authorization:"Bearer "+token} : {};
    if (method!=="GET") headers["X-XSRF-TOKEN"]=(await (await context.get("auth/csrf")).json()).token;
    const response=await context.fetch(path,{method,data,headers,timeout:18000});
    expect(response.status(),path).toBe(status);
    return response;
  }
  token=splitMode ? await splitApiLogin(browser,base,email,password) : (await (await call("auth/login","POST",{email,password})).json()).accessToken;
  return call;
}

async function draft(researcher, purpose) {
  const proposal={
    title:`Synthetic ${purpose} ${randomUUID().slice(0,7)}`,description:"Synthetic operations exercise.",
    objectives:"Verify durable event delivery.",purpose:"Demonstrate asynchronous local processing.",
    outcomes:"A recipient notification.",privacy:"Only aggregate synthetic records.",categories:["AGE_GROUP"],
    criteria:{minAge:18,maxAge:29,region:null},durationDays:30,retentionDays:14,exportRequested:false,
  };
  return (await (await researcher("research/projects","POST",proposal,201)).json()).project;
}

async function noticeArrived(admin, project) {
  return (await (await admin("notifications?size=50")).json()).items
    .some(notice => notice.resourceId===project.id && notice.type==="RESEARCH_PROPOSAL_SUBMITTED");
}
try {
  const page=await browser.newPage({viewport:{width:1440,height:1000}});
  page.on("pageerror",error => errors.push(error.message));
  page.on("console",entry => {if(entry.type()==="error") errors.push(entry.text()+" "+(entry.location().url ? new URL(entry.location().url).pathname : ""));});
  page.on("requestfailed",req => {if(req.failure()?.errorText!=="net::ERR_ABORTED") errors.push(req.failure()?.errorText);});
  page.on("response",response => {
    if(response.status()>=400) errors.push(response.status()+" "+new URL(response.url()).pathname);
  });
  await openSignIn(page,base);
  await page.getByLabel("Email",{exact:true}).fill(fixture.HEALTHBRIDGE_ADMIN_EMAIL);
  await page.getByLabel("Password",{exact:true}).fill(fixture.HEALTHBRIDGE_ADMIN_PASSWORD);
  await page.getByRole("button",{name:"Sign in",exact:true}).click();
  await expect(page.getByRole("heading",{level:1})).toContainText("dashboard",{timeout:20000});
  await page.getByRole("link",{name:"System operations",exact:true}).click();
  await expect(page.getByRole("heading",{name:"System operations",exact:true})).toBeVisible();
  const health=page.locator("section").filter({has:page.getByRole("heading",{name:"Service health",exact:true})});
  for(const name of ["PostgreSQL","Redis","RabbitMQ","MinIO"]) await expect(health.getByText(name,{exact:true})).toBeVisible({timeout:20000});

  const admin=await session(fixture.HEALTHBRIDGE_ADMIN_EMAIL,fixture.HEALTHBRIDGE_ADMIN_PASSWORD);
  const researcher=await session("research-demo@example.test",fixture.HEALTHBRIDGE_RESEARCH_DEMO_PASSWORD);
  await researcher("admin/system/health","GET",undefined,403);
  const healthy=await (await admin("admin/system/health")).json();
  expect(healthy).toMatchObject({application:"UP",postgres:"UP",redis:"UP",rabbitmq:"UP",minio:"UP"});
  const baseline=await (await admin("admin/system/cache/statistics")).json();
  const url="doctors?size=6&sort=experience";
  const first=await (await admin(url)).json();
  expect(await (await admin(url)).json()).toEqual(first);
  const next=await (await admin("admin/system/cache/statistics")).json();
  expect(next.hits).toBeGreaterThan(baseline.hits);
  for(const width of [360,390,768,1024,1440,1920]) {
    await page.setViewportSize({width,height:950});
    await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth-innerWidth)).toBeLessThanOrEqual(1);
    if(width===390 || width===1440) await page.screenshot({path:resolve(output,"system-"+width+".jpg"),type:"jpeg",quality:82});
  }
  if(simulate) {
    const redisId=(await docker("ps","-q","redis")).stdout.trim();
    const brokerId=(await docker("ps","-q","rabbitmq")).stdout.trim();
    if(!redisId || !brokerId) throw new Error("Failure checks require HealthBridge Compose containers.");
    try {
      await docker("pause","redis");
      await expect.poll(async () => (await (await admin("admin/system/health")).json()).redis,{timeout:20000}).toBe("DOWN");
      expect(await (await admin(url)).json()).toEqual(first);
      expect((await (await admin("health/readiness")).json()).status).toBe("UP");
    } finally { await docker("unpause","redis"); }
    await expect.poll(async () => (await (await admin("admin/system/health")).json()).redis,{timeout:20000}).toBe("UP");

    let project;
    let queued;
    try {
      await docker("exec","-T","rabbitmq","rabbitmqctl","stop_app");
      const before=new Set((await (await admin("admin/system/outbox")).json()).items.map(item => item.id));
      project=await draft(researcher,"outage research");
      await researcher("research/projects/"+project.id+"/submit","POST",{expectedVersion:project.version});
      queued=(await (await admin("admin/system/outbox")).json()).items
        .find(item => item.type==="RESEARCH_PROPOSAL_SUBMITTED" && !before.has(item.id));
      expect(["PENDING","PROCESSING"]).toContain(queued?.state);
      console.log("Redis fallback and RabbitMQ outage durability passed.");
    } finally {
      if(restart) {
        await page.goto("about:blank");
        try {
          await devScript("scripts/stop-dev.ps1");
          // The launcher intentionally retains previously running containers.
          // Stop the test broker explicitly so its paused Erlang application restarts.
          await docker("stop", "rabbitmq");
        }
        finally { await devScript("scripts/start-dev.ps1","-NoBrowser"); }
      } else await docker("exec","-T","rabbitmq","rabbitmqctl","start_app");
    }
    await expect.poll(() => noticeArrived(admin, project),{timeout:45000}).toBe(true);
    await expect.poll(async () => (await (await admin("admin/system/outbox")).json()).items
      .find(item => item.id===queued.id)?.state,{timeout:20000}).toBe("PUBLISHED");
    expect(await (await admin("admin/system/health")).json()).toMatchObject(healthy);
    console.log(restart ? "The same outbox event published after a full local application restart."
      : "The durable notification arrived after RabbitMQ recovered.");
  }
  const phase=process.env.HEALTHBRIDGE_WORKFLOW_BENCHMARK;
  if (phase) {
    const samples=[];
    for (let index=0;index<10;index++) {
      const project=await draft(researcher,"notification benchmark");
      const start=performance.now();
      await researcher("research/projects/"+project.id+"/submit","POST",{expectedVersion:project.version});
      let ok;
      do {
        ok=await noticeArrived(admin,project);
        if (!ok) await new Promise(resolve => setTimeout(resolve,100));
      } while (!ok && performance.now()-start<15000);
      if (index>=2) samples.push({ms:performance.now()-start,ok});
    }
    reportPerformance(phase,"notification submit to recipient visibility",samples,
      samples.reduce((total,sample) => total+sample.ms,0),1);
    expect(samples.every(sample => sample.ok)).toBe(true);
  }
  expect(errors).toEqual([]);
  console.log("Operations dashboard and role protection passed in Chrome at six viewport widths. Redis cache hits were observed.");
} finally {
  for(const context of contexts) await context.dispose();
  await browser.close();
}
