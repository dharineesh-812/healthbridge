import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api } from "../account/client";

export const root = "/medical-records";
export type Page<T> = { items: T[]; page: number; size: number; hasNext: boolean };
export type Category = { id: string; code: string; name: string; description: string; active: boolean };
export type Card = {
  id: string; categoryId: string; categoryCode: string; categoryName: string; title: string; description: string;
  recordDate: string; source: "PATIENT_UPLOADED" | "DOCTOR_CREATED"; status: string; versionNumber: number;
  appointmentId?: string; appointmentReference?: string; doctorName?: string; documentCount: number; supplementedRecordId?: string;
};
export type Document = {
  id: string; filename: string; contentType: string; fileSize: number; status: string; scanStatus?: string; failureCode?: string;
  canDownload: boolean;
};
export type Version = {
  id: string; number: number; title: string; description: string; recordDate: string; status: string;
  clinicalContent?: ClinicalContent; createdBy: string; changeReason: string; createdAt: string;
};
export type Detail = {
  record: Card; version: Version; documents: Document[]; canEdit: boolean; canDownload: boolean; canUpload: boolean;
};
export type Audit = {
  id: string; actorName?: string; recordId?: string; type: string; outcome: string; purpose: string; occurredAt: string;
};
export type Scope = "READ" | "DOWNLOAD";
export type Request = {
  id: string; recordId: string; recordTitle?: string; appointmentId: string; doctorName: string;
  hospitalName: string; scope: Scope; purpose: string; status: string; requestedAt: string;
};
export type Grant = {
  id: string; recordId: string; recordTitle: string; doctorName: string; scope: Scope; status: string;
  approvedVersion: number; expiresAt: string; revokedAt?: string;
};
export type Medication = {
  name: string; dosage: string; unit: string; frequency: string; duration: string; route: string; instructions: string;
};
export type Note = { kind: "NOTE"; summary: string; observations: string; diagnosis: string; treatment: string; followUp: string };
export type Prescription = { kind: "PRESCRIPTION"; instructions: string; followUp: string; items: Medication[]; issuedAt?: string };
export type ClinicalContent = Note | Prescription;
export type Clinical = { id: string; recordId: string; appointmentId: string; version: number; status: string; content: ClinicalContent };
export type ClinicalAppointment = {
  appointment: { id: string; patientName: string; reference: string; status: string; date: string };
  authored: Clinical[]; shared: Card[];
};
export const label = (text: string) => text.toLowerCase().replaceAll("_", " ").replace(/^./, first => first.toUpperCase());
export const dateTime = (value: string) => new Date(value).toLocaleString();
export const fileSize = (value: number) => value >= 1024 * 1024 ? (value / (1024 * 1024)).toFixed(1) + " MB" :
  Math.max(1, Math.round(value / 1024)) + " KB";
export const scopeLabel = (scope: Scope) => scope === "READ" ? "Read record and document metadata" : "Read and download documents";

export function useMedicalQuery<T>(path: string, params?: object, enabled = true) {
  return useQuery({
    queryKey: ["medical", path, params], enabled, retry: false, refetchOnWindowFocus: true,
    queryFn: async ({ signal }) => (await api.get<T>(path, { params, signal })).data,
  });
}

export function useMedicalAction<Input, Output>(action: (input: Input) => Promise<Output>, completed?: (output: Output) => void) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: action,
    onSuccess: output => {
      completed?.(output);
      void client.invalidateQueries({ queryKey: ["medical"] });
      void client.invalidateQueries({ queryKey: ["appointment", "unread"] });
    },
  });
}

export async function downloadDocument(recordId: string, document: Document) {
  return (await api.get<Blob>(root + "/" + recordId + "/documents/" + document.id + "/download", { responseType: "blob" })).data;
}
