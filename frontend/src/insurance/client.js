import { api } from "../account/client";

export const disclaimer = "Insurance results are simulated estimates for demonstration purposes and do not guarantee actual coverage or claim approval.";
export const label = (value) => String(value ?? "").toLowerCase().replaceAll("_", " ").replace(/^./, char => char.toUpperCase());
export const dateTime = (value) => new Date(value).toLocaleString();

/**
 * Fetches simulated insurance data from the Core Service.
 * @param {string} path
 * @param {AbortSignal} [signal]
 * @param {object} [params]
 */
export const insuranceGet = async (path, signal, params) =>
  (await api.get("/insurance/" + path, { signal, params })).data;

/**
 * Requests an insurance eligibility comparison across the patient's registered policies.
 * @param {{ affiliationId: string; mode: string } | { hospitalId: string }} context
 * @param {boolean} refresh
 * @param {AbortSignal} [signal]
 */
export const comparison = async (context, refresh, signal) =>
  (await api.post("/insurance/eligibility/check", { ...context, refresh }, { signal })).data;

/**
 * Returns whether an eligibility check can be selected for booking at the given timestamp.
 * @param {{ expiresAt: string; appointmentId: string | null; eligibilityStatus: string; preauthorizationStatus: string }} check
 * @param {number} now
 */
export const selectable = (check, now) =>
  Boolean(check) &&
  new Date(check.expiresAt).getTime() > now && !check.appointmentId &&
  (["ELIGIBLE", "PARTIALLY_COVERED"].includes(check.eligibilityStatus) ||
    (check.eligibilityStatus === "PRE_AUTH_REQUIRED" && check.preauthorizationStatus === "APPROVED"));
