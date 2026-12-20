
/* @vitest-environment jsdom */
import "../ui/testing/dialog";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { MemoryRouter } from "react-router";
import { afterEach, expect, test, vi } from "vitest";
import { api } from "../account/client";
import { ResearchParticipation } from "./Participation";
import type { Participation } from "./client";

afterEach(() => { cleanup(); vi.restoreAllMocks(); });

test("research consent needs an affirmative decision and sends only selected categories", async () => {
  const invitation: Participation = {
    id: "request-1", projectId: "project-1", version: 2, status: "PENDING", title: "Synthetic study",
    purpose: "Educational aggregate analysis", researcher: { name: "Example Researcher", institution: "Example Institute", domain: "Health systems" },
    categories: ["AGE_GROUP","REGION"], exportAllowed: true, retentionDays: 14,
    projectEndsAt: "2099-02-10T00:00:00Z", expiresAt: "2099-02-01T00:00:00Z",
  };
  const receipt: Participation = {
    ...invitation,id:"consent-1",status:"GRANTED",categories:["AGE_GROUP"],exportAllowed:false,decidedAt:"2099-01-15T00:00:00Z",
  };
  vi.spyOn(api,"get").mockImplementation(async path => ({data:{
    items: path.includes("consent-requests") ? [invitation] : path.endsWith("/history") ? [] : [receipt],
    page:0,hasNext:false,
  }}));
  const post = vi.spyOn(api,"post").mockResolvedValue({data:receipt});
  const client = new QueryClient();
  render(<QueryClientProvider client={client}><MemoryRouter><ResearchParticipation /></MemoryRouter></QueryClientProvider>);
  fireEvent.click(await screen.findByRole("button",{name:"Review and grant consent"}));
  const dialog = within(screen.getByRole("dialog",{name:"Review research consent"}));
  const confirm = dialog.getByRole<HTMLButtonElement>("button",{name:"Confirm consent"});
  expect(confirm.disabled).toBe(true);
  expect(dialog.getByRole<HTMLInputElement>("checkbox",{name:"Age group"}).checked).toBe(false);
  fireEvent.click(dialog.getByRole("checkbox",{name:"Age group"}));
  expect(confirm.disabled).toBe(true);
  fireEvent.click(dialog.getByRole("checkbox",{name:"I voluntarily agree to the selected scope"}));
  fireEvent.click(confirm);
  expect(await screen.findByRole("dialog",{name:"Consent receipt and access history"})).toBeTruthy();
  expect(post).toHaveBeenCalledWith("/research/consent-requests/request-1/grant",
    {categories:["AGE_GROUP"],confirmed:true,exportAllowed:false});
});
