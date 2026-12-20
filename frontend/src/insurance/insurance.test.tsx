// @vitest-environment jsdom
import "../ui/testing/dialog";

import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import type { ReactNode } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { api } from "../account/client";
import { AppointmentCoverage } from "./AppointmentCoverage";
import { InsurancePanel } from "./InsurancePanel";
import { InsuranceHistory, MyInsurance } from "./MyInsurance";
import type { Check } from "./client";

const check = (overrides: Partial<Check> = {}): Check => ({
  id: "check", policyId: "policy", appointmentId: null, doctorName: "Dr. Example", hospitalName: "Example Hospital",
  providerName: "CareShield Insurance", planName: "Essential", maskedPolicyNumber: "•••• 1234", serviceType: "CONSULTATION",
  consultationFee: 500, eligibilityStatus: "PARTIALLY_COVERED", networkStatus: "IN_NETWORK", policyVerificationStatus: "VALID",
  preauthorizationStatus: "NOT_REQUIRED", estimatedCoveredAmount: 400, estimatedPatientAmount: 100, currency: "INR",
  checkedAt: new Date().toISOString(), expiresAt: new Date(Date.now()+900_000).toISOString(), failureCode: null,
  breakdown: null, ...overrides,
});
const comparisonResponse = (...results: Check[]) => ({ data: { results, noPolicy: !results.length, simulated: true } });
const wrap = (children: ReactNode, client = new QueryClient({ defaultOptions: { queries: { retry: false } } })) =>
  <QueryClientProvider client={client}>{children}</QueryClientProvider>;
afterEach(() => { cleanup(); vi.restoreAllMocks(); });

describe("patient insurance", () => {
  it("loads plans for the selected provider, shows validation errors, and renders only the masked number", async () => {
    const masked = {
      id: "policy", providerId: "provider", planId: "plan", providerName: "CareShield Insurance", planName: "Essential",
      maskedPolicyNumber: "•••• 1234", policyholderName: "Synthetic Member", relationship: "SELF",
      validFrom: "2020-01-01", validUntil: "2099-12-31", policyStatus: "PENDING_VERIFICATION", policyVerificationStatus: "UNKNOWN",
    };
    let saved = false;
    vi.spyOn(api, "get").mockImplementation(async path => {
      if (path === "/insurance/providers") return { data: [{ id: "provider", name: "CareShield Insurance", code: "CARESHIELD" }] };
      if (path === "/insurance/providers/provider/plans") return { data: [{ id: "plan", name: "Essential" }] };
      return { data: { items: saved ? [masked] : [] } };
    });
    const post = vi.spyOn(api, "post").mockRejectedValueOnce({
      isAxiosError: true, response: { status: 400, data: { detail: "Enter a synthetic policy number." } },
    }).mockImplementation(async () => { saved = true; return { data: masked }; });
    render(wrap(<MyInsurance />));
    fireEvent.click(screen.getByRole("button", { name: "Add insurance policy" }));
    await screen.findByRole("option", { name: "CareShield Insurance" });
    fireEvent.change(screen.getByLabelText("Insurance provider"), { target: { value: "provider" } });
    await screen.findByRole("option", { name: "Essential" });
    fireEvent.change(screen.getByLabelText("Plan", { exact: true }), { target: { value: "plan" } });
    fireEvent.change(screen.getByLabelText("Synthetic policy number"), { target: { value: "CS-OK-DEMO1234" } });
    fireEvent.change(screen.getByLabelText("Policyholder name"), { target: { value: "Synthetic Member" } });
    fireEvent.change(screen.getByLabelText("Declared start date"), { target: { value: "2020-01-01" } });
    fireEvent.change(screen.getByLabelText("Declared end date"), { target: { value: "2099-12-31" } });
    const form = screen.getByRole("form", { name: "Add insurance policy" });
    fireEvent.submit(form);
    expect((await screen.findByRole("alert")).textContent).toBe("Enter a synthetic policy number.");
    fireEvent.submit(form);
    await screen.findByText(/Essential · •••• 1234/);
    expect(screen.queryByDisplayValue("CS-OK-DEMO1234")).toBeNull();
    expect(post.mock.calls[1][1]).toMatchObject({ providerId: "provider", planId: "plan", primaryPolicy: false });
  });

  it("automatically compares independently, displays unknown amounts, and allows insurance or self-pay", async () => {
    const failure = check({ id: "timeout", policyId: "failed-policy", providerName: "HealthGuard Insurance",
      eligibilityStatus: "UNKNOWN", networkStatus: "UNKNOWN", policyVerificationStatus: "UNKNOWN",
      estimatedCoveredAmount: null, estimatedPatientAmount: null, failureCode: "PROVIDER_TIMEOUT" });
    const other = check({ id: "medi", policyId: "other", providerName: "MediSecure Insurance", estimatedPatientAmount: 190 });
    const post = vi.spyOn(api, "post").mockResolvedValue(comparisonResponse(check(), other, failure));
    const select = vi.fn();
    render(wrap(<InsurancePanel context={{ affiliationId: "one", mode: "VIDEO" }} onSelect={select} />));
    await screen.findByText("The provider timed out.");
    expect(post).toHaveBeenCalledTimes(1);
    const cards = screen.getAllByRole("article");
    expect(within(cards[0]).getByText("Lowest estimated patient expense")).toBeTruthy();
    expect(within(cards[2]).getAllByText("Unknown").length).toBeGreaterThanOrEqual(2);
    fireEvent.click(within(cards[0]).getByRole("button", { name: "Select insurance" }));
    expect(select).toHaveBeenLastCalledWith({ policyId: "policy", eligibilityCheckId: "check" });
    fireEvent.click(screen.getByRole("button", { name: "Continue as self-pay" }));
    expect(select).toHaveBeenLastCalledWith();
    fireEvent.click(screen.getByRole("button", { name: "Refresh eligibility" }));
    await waitFor(() => expect(post.mock.calls[1]?.[1]).toMatchObject({ affiliationId: "one", refresh: true }));
  });

  it("discards the previous affiliation result when an older request resolves last", async () => {
    let finishFirst!: (value: ReturnType<typeof comparisonResponse>) => void;
    const first = new Promise<ReturnType<typeof comparisonResponse>>(resolve => { finishFirst = resolve; });
    vi.spyOn(api, "post").mockImplementationOnce(() => first)
      .mockResolvedValueOnce(comparisonResponse(check({ id: "new", providerName: "New hospital policy" })));
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    const { rerender } = render(wrap(<InsurancePanel context={{ affiliationId: "old", mode: "VIDEO" }} />, client));
    await screen.findByText("Checking insurance eligibility…");
    rerender(wrap(<InsurancePanel context={{ affiliationId: "new", mode: "VIDEO" }} />, client));
    await screen.findByText("New hospital policy");
    finishFirst(comparisonResponse(check({ providerName: "Old hospital policy" })));
    await waitFor(() => expect(screen.queryByText("Old hospital policy")).toBeNull());
  });

  it("requests simulated preauthorization using an idempotency key and displays the resolved status", async () => {
    const initial = check({ eligibilityStatus: "PRE_AUTH_REQUIRED", preauthorizationStatus: "REQUIRED" });
    const post = vi.spyOn(api, "post").mockResolvedValueOnce(comparisonResponse(initial))
      .mockResolvedValueOnce({ data: { status: "REQUESTED" } });
    vi.spyOn(api, "get").mockResolvedValue({ data: { ...initial, preauthorizationStatus: "APPROVED" } });
    render(wrap(<InsurancePanel context={{ affiliationId: "one", mode: "IN_PERSON" }} onSelect={vi.fn()} />));
    fireEvent.click(await screen.findByRole("button", { name: "Request preauthorization" }));
    await screen.findByText("Approved", { exact: true });
    expect(post.mock.calls[1]).toMatchObject([
      "/insurance/preauthorizations", { eligibilityCheckId: "check" }, { headers: { "Idempotency-Key": expect.any(String) } },
    ]);
    expect(screen.getByRole("button", { name: "Select insurance" })).toBeTruthy();
  });

  it("shows insured appointment details and links historical checks to the appointment", async () => {
    vi.spyOn(api, "get").mockImplementation(async path => {
      if (path === "/appointments/booked/insurance") return { data: {
        paymentPreference: "INSURANCE", consultationFee: 500, currency: "INR", providerName: "CareShield Insurance",
        planName: "Essential", maskedPolicyNumber: "•••• 1234", eligibilityStatus: "PARTIALLY_COVERED",
        estimatedCoveredAmount: 400, estimatedPatientAmount: 100, preauthorizationStatus: "NOT_REQUIRED",
        checkedAt: new Date().toISOString(), invalidated: false,
      } };
      if (path === "/insurance/eligibility/me") return { data: { items: [check({ appointmentId: "booked" })], hasNext: true } };
      return { data: { items: [] } };
    });
    render(wrap(<><AppointmentCoverage appointmentId="booked" /><InsuranceHistory /></>));
    await screen.findByText("Eligibility at booking");
    const link = await screen.findByRole("link", { name: "View appointment" });
    expect(link.getAttribute("href")).toBe("/appointments/booked");
    expect(screen.getByRole("button", { name: "Next page" })).toBeTruthy();
  });
});
