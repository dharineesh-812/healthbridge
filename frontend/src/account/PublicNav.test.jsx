// @vitest-environment jsdom
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { AxiosError, AxiosHeaders } from "axios";
import { MemoryRouter } from "react-router";
import { afterEach, expect, it, vi } from "vitest";
import { App } from "../App";
import { AuthProvider } from "./AuthContext";
import * as client from "./client";

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

function renderLanding() {
  return render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <MemoryRouter initialEntries={["/"]}>
        <AuthProvider>
          <App />
        </AuthProvider>
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

function httpError(status) {
  return new AxiosError(`HTTP ${status}`, "ERR_BAD_RESPONSE", undefined, undefined, {
    status, statusText: "Error", headers: {}, config: { headers: new AxiosHeaders() }, data: {},
  });
}

it("shows a neutral loading state while checking session without flashing Login or Get started", () => {
  vi.spyOn(client, "readSession").mockImplementation(() => new Promise(() => {}));
  renderLanding();
  expect(screen.getAllByRole("status", { name: "Checking session" }).length).toBeGreaterThan(0);
  expect(screen.queryByRole("link", { name: "Login" })).toBeNull();
  expect(screen.queryByRole("link", { name: "Get started" })).toBeNull();
  expect(screen.queryByRole("link", { name: /Sign in to your workspace/i })).toBeNull();
});

it("distinguishes backend connectivity errors from unauthenticated state", async () => {
  vi.spyOn(client, "readSession").mockRejectedValue(httpError(503));
  renderLanding();
  expect(await screen.findByText("Session unavailable")).toBeTruthy();
  expect(screen.getByText("Unable to verify your session.")).toBeTruthy();
  expect(screen.queryByRole("link", { name: "Login" })).toBeNull();
  expect(screen.queryByRole("link", { name: "Get started" })).toBeNull();
  expect(screen.getAllByRole("button", { name: "Retry" }).length).toBe(2);
});

it("renders Dashboard, user avatar, role dropdown, and Go to Dashboard for authenticated patient and returns to guest on logout", async () => {
  const patient = {
    id: "11111111-1111-1111-1111-111111111111",
    email: "patient1@example.test",
    role: "PATIENT",
    status: "ACTIVE",
    profile: { full_name: "Asha Rao" },
  };
  vi.spyOn(client, "readSession").mockResolvedValue(patient);
  const postSpy = vi.spyOn(client.api, "post").mockResolvedValue({ data: {} });
  renderLanding();

  const header = within(screen.getByRole("banner"));
  expect((await header.findAllByRole("link", { name: "Dashboard" }))[0].getAttribute("href")).toBe("/dashboard");
  expect(screen.getByRole("link", { name: /Go to Dashboard/i }).getAttribute("href")).toBe("/dashboard");
  expect(screen.queryByRole("link", { name: "Login" })).toBeNull();
  expect(screen.queryByRole("link", { name: "Get started" })).toBeNull();
  expect(screen.queryByRole("link", { name: /Sign in to your workspace/i })).toBeNull();

  const summary = header.getByLabelText("Account menu for Asha Rao");
  const details = summary.closest("details");
  expect(details).not.toBeNull();
  expect(details.open).toBe(false);
  fireEvent.click(summary);
  expect(details.open).toBe(true);
  const popover = within(details);
  expect(popover.getAllByText("Asha Rao").length).toBeGreaterThan(0);
  expect(popover.getAllByText("Patient").length).toBeGreaterThan(0);
  expect(popover.getByRole("link", { name: "My Profile" }).getAttribute("href")).toBe("/profile");
  expect(popover.getByRole("link", { name: "My appointments" }).getAttribute("href")).toBe("/appointments");
  expect(popover.getByRole("link", { name: "My insurance" }).getAttribute("href")).toBe("/insurance");

  fireEvent.click(popover.getByRole("button", { name: "Logout" }));
  await waitFor(() => expect(postSpy).toHaveBeenCalledWith("/auth/logout"));
  expect(await header.findByRole("link", { name: "Login" })).toBeTruthy();
  expect(header.getByRole("link", { name: "Get started" })).toBeTruthy();
  expect(screen.getByRole("link", { name: /Sign in to your workspace/i })).toBeTruthy();
});

it("renders role-specific dropdown items for approved doctor, approved researcher, and administrator", async () => {
  const cases = [
    {
      user: {
        id: "22222222-2222-2222-2222-222222222222",
        email: "doctor1@example.test",
        role: "DOCTOR",
        status: "ACTIVE",
        profile: { full_name: "Dr. Vikram Sen", verification_status: "APPROVED" },
      },
      expected: ["My Profile", "Schedule & affiliations", "Shared records"],
      absent: ["Accounts & verification"],
    },
    {
      user: {
        id: "33333333-3333-3333-3333-333333333333",
        email: "research1@example.test",
        role: "RESEARCHER",
        status: "ACTIVE",
        profile: { full_name: "Dr. Meera Iyer", verification_status: "APPROVED" },
      },
      expected: ["My Profile", "Research projects", "Datasets", "Analytics"],
      absent: ["My insurance"],
    },
    {
      user: {
        id: "44444444-4444-4444-4444-444444444444",
        email: "admin@example.test",
        role: "ADMIN",
        status: "ACTIVE",
        profile: {},
      },
      expected: ["Accounts & verification", "Provider directory", "System operations"],
      absent: ["My Profile"],
    },
  ];

  for (const item of cases) {
    cleanup();
    vi.spyOn(client, "readSession").mockResolvedValue(item.user);
    renderLanding();
    const name = String(item.user.profile.full_name || item.user.email);
    const header = within(screen.getByRole("banner"));
    await header.findAllByRole("link", { name: "Dashboard" });
    fireEvent.click(header.getByLabelText(`Account menu for ${name}`));
    for (const label of item.expected) {
      expect(header.getByRole("link", { name: label })).toBeTruthy();
    }
    for (const label of item.absent) {
      expect(header.queryByRole("link", { name: label })).toBeNull();
    }
  }
});

it("switches to guest navigation immediately when healthbridge:session-expired fires", async () => {
  vi.spyOn(client, "readSession").mockResolvedValue({
    id: "55555555-5555-5555-5555-555555555555",
    email: "patient2@example.test",
    role: "PATIENT",
    status: "ACTIVE",
    profile: { full_name: "Rohan Nair" },
  });
  renderLanding();
  const header = within(screen.getByRole("banner"));
  expect((await header.findAllByRole("link", { name: "Dashboard" })).length).toBeGreaterThan(0);
  window.dispatchEvent(new Event("healthbridge:session-expired"));
  expect(await header.findByRole("link", { name: "Login" })).toBeTruthy();
  expect(header.getByRole("link", { name: "Get started" })).toBeTruthy();
});
