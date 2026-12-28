import { useMemo, useRef } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { api } from "../account/client";

/**
 * @typedef {"IN_PERSON" | "VIDEO"} Mode
 * @typedef {{ id: string; startsAt: string; endsAt: string; status: "AVAILABLE" | "BOOKED" | "BLOCKED" | "RESERVED_FOR_WAITLIST" }} Slot
 * @typedef {"CONFIRMED" | "CHECKED_IN" | "COMPLETED" | "CANCELLED" | "NO_SHOW"} Status
 * @typedef {{
 *   id: string; reference: string; affiliationId: string; slotId: string; startsAt: string; endsAt: string;
 *   mode: Mode; fee: number; currency: string; status: Status; patientName: string; doctorName: string;
 *   hospitalName: string; hospitalZone: string; reason?: string; cancellationReason?: string;
 * }} Appointment
 * @typedef {{
 *   doctorName: string; specialties: string; hospitalName: string; hospitalZone: string;
 *   mode: Mode | "BOTH"; fee: number; currency: string; slots: Slot[];
 * }} Availability
 */

export const APPOINTMENT_STATUSES = ["CONFIRMED", "CHECKED_IN", "COMPLETED", "CANCELLED", "NO_SHOW"];

export const modes = (mode) => mode === "BOTH" ? ["IN_PERSON", "VIDEO"] : [mode];
export const modeLabel = (mode) => mode === "VIDEO" ? "Video" : "In person";
export const statusLabel = (status) => String(status ?? "").toLowerCase().replaceAll("_", " ");
export const money = (fee, currency) => new Intl.NumberFormat(undefined, { style: "currency", currency }).format(fee);
export const zoned = (date, timeZone) => new Intl.DateTimeFormat(undefined, {
  dateStyle: "medium", timeStyle: "short", timeZone,
}).format(new Date(date));
export const time = (date, timeZone) => new Intl.DateTimeFormat(undefined, {
  timeStyle: "short", timeZone,
}).format(new Date(date));

export function today(timeZone) {
  const parts = new Intl.DateTimeFormat("en", { year: "numeric", month: "2-digit", day: "2-digit", timeZone })
    .formatToParts(new Date());
  return ["year", "month", "day"].map(type => parts.find(part => part.type === type)?.value).join("-");
}

export async function get(path, params) {
  return (await api.get(path, { params })).data;
}

export function useAppointmentAction(run) {
  const cache = useQueryClient();
  return useMutation({
    mutationFn: run,
    onSettled: () => cache.invalidateQueries({ queryKey: ["appointment"] }),
  });
}

/**
 * Generates and reuses an Idempotency-Key across retries of the same booking payload.
 */
export function useBookingAttempt() {
  const previous = useRef(undefined);
  return useMemo(() => ({
    submit: async (path, payload) => {
      const request = JSON.stringify([path, payload]);
      if (!previous.current || previous.current.request !== request) {
        previous.current = { request, key: crypto.randomUUID() };
      }
      return (await api.post(path, payload, {
        headers: { "Idempotency-Key": previous.current.key },
      })).data;
    },
  }), []);
}
