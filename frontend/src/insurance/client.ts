import { api } from "../account/client";
import type { Mode } from "../appointment/client";

export const disclaimer = "Insurance results are simulated estimates for demonstration purposes and do not guarantee actual coverage or claim approval.";
export const label = (value: string) => value.toLowerCase().replaceAll("_", " ").replace(/^./, char => char.toUpperCase());
export const dateTime = (value: string) => new Date(value).toLocaleString();

export type Page<T> = { items: T[]; page: number; size: number; hasNext: boolean };
export type Provider = { id: string; code: string; name: string; description: string; integrationType: string };
export type Plan = { id: string; providerId: string; code: string; name: string; description: string; coverageType: string };
export type Policy = {
  id: string; providerId: string; planId: string; providerName: string; planName: string; maskedPolicyNumber: string;
  policyholderName: string; relationship: string; validFrom: string; validUntil: string;
  policyStatus: string; policyVerificationStatus: string; primaryPolicy: boolean;
};
export type Selection = { policyId: string; eligibilityCheckId: string };
export type Context = { affiliationId: string; mode: Mode } | { hospitalId: string };
export type Breakdown = {
  coveragePercentage: number; deductibleAmount: number; copaymentPercentage: number;
  maximumCoverageAmount: number; remainingBenefit: number; calculation: string;
};
export type Check = {
  id: string; policyId: string; appointmentId: string | null; doctorName: string | null; hospitalName: string;
  providerName: string; planName: string; maskedPolicyNumber: string; serviceType: string;
  consultationFee: number | null; eligibilityStatus: string; networkStatus: string; policyVerificationStatus: string;
  preauthorizationStatus: string; estimatedCoveredAmount: number | null; estimatedPatientAmount: number | null;
  currency: string; checkedAt: string; expiresAt: string; failureCode: string | null; breakdown: Breakdown | null;
};
export type Comparison = { results: Check[]; recommendedCheckId: string | null; noPolicy: boolean; simulated: boolean };
export type Authorization = {
  id: string; eligibilityCheckId: string; appointmentId: string | null; status: string; providerReference: string; requestedAt: string;
};
export type AppointmentInsurance = {
  paymentPreference: "SELF_PAY" | "INSURANCE"; consultationFee: number; currency: string;
  providerName: string | null; planName: string | null; maskedPolicyNumber: string | null;
  eligibilityStatus: string | null; estimatedCoveredAmount: number | null; estimatedPatientAmount: number | null;
  preauthorizationStatus: string | null; checkedAt: string | null; expiresAt: string | null; invalidated: boolean;
};

export const insuranceGet = async <T>(path: string, signal?: AbortSignal, params?: object) =>
  (await api.get<T>("/insurance/" + path, { signal, params })).data;
export const comparison = async (context: Context, refresh: boolean, signal?: AbortSignal) =>
  (await api.post<Comparison>("/insurance/eligibility/check", { ...context, refresh }, { signal })).data;
export const selectable = (check: Check, now: number) =>
  new Date(check.expiresAt).getTime() > now && !check.appointmentId &&
  (["ELIGIBLE", "PARTIALLY_COVERED"].includes(check.eligibilityStatus) ||
    (check.eligibilityStatus === "PRE_AUTH_REQUIRED" && check.preauthorizationStatus === "APPROVED"));
