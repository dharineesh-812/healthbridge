import { expect } from "@playwright/test";

export const splitMode = process.env.HEALTHBRIDGE_TEST_TWO_SERVICE === "1";

export async function openSignIn(page,base) {
  await page.goto(base+"/login");
  if (splitMode) await page.getByRole("link",{name:"Sign in securely"}).click();
}

export async function splitApiLogin(browser,base,email,password,profile,role) {
  const page=await browser.newPage();
  try {
    await openSignIn(page,base);
    await page.getByLabel("Email",{exact:true}).fill(email);
    await page.getByLabel("Password",{exact:true}).fill(password);
    await page.getByRole("button",{name:"Sign in",exact:true}).click();
    await expect(page).toHaveURL(/\/dashboard$/, {timeout:30000});
    const csrf=await (await page.request.get(base+"/api/v1/auth/csrf")).json();
    const session=await page.request.post(base+"/api/v1/auth/refresh",{headers:{"X-XSRF-TOKEN":csrf.token}});
    expect(session.status()).toBe(200);
    const {accessToken}=await session.json();
    const headers={Authorization:`Bearer ${accessToken}`};
    await expect.poll(async()=> (await page.request.get(base+"/api/v1/auth/me",{headers})).status(),{timeout:30000}).toBe(200);
    if (profile) {
      const token=await (await page.request.get(base+"/api/v1/auth/csrf")).json();
      const response=await page.request.put(base+"/api/v1/"+role+"s/me",{headers:{...headers,"X-XSRF-TOKEN":token.token},data:profile});
      expect(response.ok()).toBe(true);
    }
    return accessToken;
  } finally { await page.close(); }
}
