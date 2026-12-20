// @vitest-environment jsdom
import "../ui/testing/dialog";

import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import type { ReactNode } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { api } from "../account/client";
import { RecordAccess } from "./Access";
import { DoctorWorkspace } from "./DoctorRecords";
import { DocumentUpload } from "./DocumentUpload";
import { MedicalRecordDetail, PatientRecords } from "./PatientRecords";
import type { Card, Detail } from "./client";

const card: Card = {
  id: "record", title: "Synthetic laboratory report", categoryId: "cat", categoryCode: "LAB_REPORT", categoryName: "Laboratory report",
  description: "", recordDate: "2025-01-01", source: "PATIENT_UPLOADED", status: "ACTIVE", versionNumber: 1, documentCount: 1,
};
const doc = { id: "file", filename: "synthetic.pdf", fileSize: 120, contentType: "application/pdf", status: "AVAILABLE", canDownload: true };
const detail: Detail = {
  record: card, version: { id: "version", number: 1, title: card.title, description: "", recordDate: card.recordDate,
    status: "ACTIVE", createdBy: "patient", changeReason: "Initial record", createdAt: "2025-01-01T12:00:00Z" },
  documents: [doc], canEdit: false, canUpload: false, canDownload: true,
};
const wrapper = (child: ReactNode) => <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
  {child}
</QueryClientProvider>;
afterEach(() => { cleanup(); vi.restoreAllMocks(); });

describe("medical portal", () => {
  it("uses database-backed filters and renders the medical timeline", async () => {
    const get = vi.spyOn(api, "get").mockImplementation(async path => {
      if (path.endsWith("categories")) return { data: [{ id: "cat", name: "Laboratory report" }] };
      if (path.endsWith("/me")) return { data: { items: [card], hasNext: false } };
      return { data: {} };
    });
    render(wrapper(<PatientRecords timeline />));
    await screen.findByRole("heading", { name: "Medical history" });
    await screen.findByRole("option", { name: "Laboratory report" });
    fireEvent.change(screen.getByLabelText("Search by title"), { target: { value: "laboratory" } });
    fireEvent.change(screen.getByLabelText("Category filter"), { target: { value: "cat" } });
    fireEvent.change(screen.getByLabelText("From date"), { target: { value: "2025-01-01" } });
    fireEvent.submit(screen.getByRole("form", { name: "Filter records" }));
    await waitFor(() => expect(get.mock.calls.some(([path, config]) => {
      const params = config?.params as Record<string, unknown> | undefined;
      return path === "/medical-records/me" && params?.title === "laboratory" &&
        params.categoryId === "cat" && params.from === "2025-01-01";
    })).toBe(true));
    expect((await screen.findByRole("link", { name: card.title })).getAttribute("href")).toBe("/medical-records/record");
  });

  it("validates uploads and distinguishes progress from quarantined status", async () => {
    vi.spyOn(api, "get").mockResolvedValue({ data: { maxBytes: 1024, types: ["application/pdf"] } });
    let finish!: (value: { data: object }) => void;
    const post = vi.spyOn(api, "post").mockImplementation((_path, _data, parameters) => {
      parameters?.onUploadProgress?.({ loaded: 1, total: 2, progress: 0.5, bytes: 1, lengthComputable: true });
      return new Promise(resolve => { finish = resolve; });
    });
    render(wrapper(<DocumentUpload recordId="record" />));
    const input = screen.getByLabelText("Choose a medical document");
    fireEvent.change(input, { target: { files: [new File(["hello"], "fake.html", { type: "text/html" })] } });
    expect((await screen.findByRole("alert")).textContent).toContain("PDF, JPEG or PNG");
    fireEvent.change(input, { target: { files: [new File(["pdf"], "synthetic.pdf", { type: "application/pdf" })] } });
    const submit = screen.getByRole("button", { name: "Upload document" });
    await waitFor(() => expect((submit as HTMLButtonElement).disabled).toBe(false));
    fireEvent.click(submit);
    expect((await screen.findByRole("progressbar")).getAttribute("value")).toBe("50");
    expect(screen.queryByText("Document available.")).toBeNull();
    expect(post.mock.calls[0][0]).toBe("/medical-records/record/documents");
    await act(async () => finish({ data: { status: "QUARANTINED" } }));
    await screen.findByText("Document quarantined.");
  });

  it("surfaces storage failure and refuses to show an unauthorized record", async () => {
    vi.spyOn(api, "get").mockImplementation(async path => {
      if (path.endsWith("upload-limits")) return { data: { maxBytes: 1024, types: ["application/pdf"] } };
      throw { isAxiosError: true, response: { status: 404, data: { detail: "Medical record resource not found." } } };
    });
    vi.spyOn(api, "post").mockRejectedValue({
      isAxiosError: true, response: { status: 503, data: { detail: "Medical document storage is temporarily unavailable." } },
    });
    render(wrapper(<><DocumentUpload recordId="record" /><MedicalRecordDetail id="missing" patient={false} /></>));
    await screen.findByRole("heading", { name: "Medical record unavailable" });
    fireEvent.change(screen.getByLabelText("Choose a medical document"), {
      target: { files: [new File(["pdf"], "synthetic.pdf", { type: "application/pdf" })] },
    });
    fireEvent.click(screen.getByRole("button", { name: "Upload document" }));
    await screen.findByText("Medical document storage is temporarily unavailable.");
    expect(screen.queryByRole("button", { name: "Download document" })).toBeNull();
  });

  it("requests an authorized blob download and renders recorded versions", async () => {
    const previous = URL.createObjectURL;
    const revoke = URL.revokeObjectURL;
    URL.createObjectURL = vi.fn(() => "blob:demo");
    URL.revokeObjectURL = vi.fn();
    vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(() => {});
    const get = vi.spyOn(api, "get").mockImplementation(async path => {
      if (path.endsWith("/versions")) return { data: { items: [detail.version], hasNext: false } };
      if (path.endsWith("/download")) return { data: new Blob(["PDF"], { type: "application/pdf" }) };
      return { data: detail };
    });
    try {
      render(wrapper(<MedicalRecordDetail id="record" patient={false} />));
      await screen.findByText(/Version 1 · Active/);
      fireEvent.click(await screen.findByRole("button", { name: "Download document" }));
      await waitFor(() => expect(get.mock.calls.some(([path, config]) =>
        path === "/medical-records/record/documents/file/download" && config?.responseType === "blob")).toBe(true));
      await waitFor(() => expect(URL.createObjectURL).toHaveBeenCalled());
    } finally {
      URL.createObjectURL = previous;
      URL.revokeObjectURL = revoke;
    }
  });

  it("submits doctor-entered notes and structured prescription items without suggesting values", async () => {
    vi.spyOn(api, "get").mockResolvedValue({ data: {
      appointment: { id: "appointment", patientName: "Synthetic patient", reference: "HB-EXAMPLE", status: "CHECKED_IN", date: "2025-01-01" },
      authored: [], shared: [],
    } });
    const post = vi.spyOn(api, "post").mockResolvedValue({ data: {} });
    render(wrapper(<DoctorWorkspace id="appointment" />));
    fireEvent.click(await screen.findByRole("button", { name: "Draft consultation note" }));
    fireEvent.change(screen.getByLabelText("Consultation summary"), { target: { value: "Synthetic note" } });
    fireEvent.submit(screen.getByRole("form", { name: "Consultation note editor" }));
    await waitFor(() => expect(post.mock.calls[0]?.[1]).toMatchObject({ summary: "Synthetic note" }));
    fireEvent.click(screen.getByRole("button", { name: "Draft prescription" }));
    const form = screen.getByRole("form", { name: "Prescription builder" });
    expect((within(form).getByLabelText("Medication name") as HTMLInputElement).value).toBe("");
    for (const [field, value] of [["Medication name", "Synthetic item"], ["Dosage", "1"], ["Unit", "demo"],
      ["Frequency", "demo"], ["Duration", "demo"], ["Route", "demo"]]) {
      fireEvent.change(within(form).getByLabelText(field, { exact: true }), { target: { value } });
    }
    fireEvent.submit(form);
    await waitFor(() => expect(post.mock.calls[1]?.[1]).toMatchObject({ items: [{ name: "Synthetic item", dosage: "1" }] }));
  });

  it("approves narrow scopes, rejects requests, and revokes grants through the real API routes", async () => {
    const request = { id: "request", recordId: "record", recordTitle: card.title, appointmentId: "visit", doctorName: "Dr. Example",
      hospitalName: "Example Hospital", scope: "DOWNLOAD", purpose: "Synthetic review", status: "PENDING", requestedAt: "2025-01-01" };
    const grant = { id: "grant", recordId: "record", recordTitle: card.title, doctorName: "Dr. Example", scope: "READ",
      status: "ACTIVE", approvedVersion: 1, expiresAt: "2025-01-02" };
    vi.spyOn(api, "get").mockImplementation(async path => {
      if (path.endsWith("/durations")) return { data: [1, 7, 30] };
      if (path.includes("/access-requests/")) return { data: { items: [request] } };
      if (path.includes("/access-grants/")) return { data: { items: [grant] } };
      return { data: { items: [] } };
    });
    const post = vi.spyOn(api, "post").mockResolvedValue({ data: {} });
    render(wrapper(<RecordAccess />));
    await screen.findByRole("option", { name: "7 days" });
    fireEvent.change(screen.getByLabelText("Access duration"), { target: { value: "7" } });
    fireEvent.change(screen.getByLabelText("Access scope"), { target: { value: "READ" } });
    fireEvent.submit(screen.getByRole("form", { name: /Decide access/ }));
    fireEvent.click(screen.getByRole("button", { name: "Confirm access" }));
    await waitFor(() => expect(post.mock.calls[0]).toEqual([
      "/medical-records/access-requests/request/approve", { durationDays: 7, scope: "READ" },
    ]));
    fireEvent.click(screen.getByRole("button", { name: "Reject access" }));
    fireEvent.click(screen.getByRole("button", { name: "Confirm rejection" }));
    await waitFor(() => expect(post.mock.calls[1]?.[0]).toBe("/medical-records/access-requests/request/reject"));
    fireEvent.click(screen.getByRole("button", { name: "Revoke access" }));
    fireEvent.click(screen.getByRole("button", { name: "Confirm revocation" }));
    await screen.findByText("Access revoked.");
    expect(post.mock.calls[2]?.[0]).toBe("/medical-records/access-grants/grant/revoke");
  });
});
