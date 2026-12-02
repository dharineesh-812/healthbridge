import { useMemo, useRef } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { api } from "../account/client";

export type Mode = "IN_PERSON" | "VIDEO";
export type Slot = { id: string; startsAt: string; endsAt: string; status: "AVAILABLE" | "BOOKED" | "BLOCKED" | "RESERVED_FOR_WAITLIST" };
export type Status = "CONFIRMED" | "CHECKED_IN" | "COMPLETED" | "CANCELLED" | "NO_SHOW";
export type Appointment = {
  id: string; reference: string; affiliationId: string; slotId: string; startsAt: string; endsAt: string;
  mode: Mode; fee: number; currency: string; status: Status; patientName: string; doctorName: string;
  hospitalName: string; hospitalZone: string; reason?: string; cancellationReason?: string;
};
export type Availability = {
  doctorName: string; specialties: string; hospitalName: string; hospitalZone: string;
  mode: Mode | "BOTH"; fee: number; currency: string; slots: Slot[];
};
export type Page<T> = { items: T[]; page: number; size: number; hasNext: boolean };

export const modes = (mode: Availability["mode"]): Mode[] => mode === "BOTH" ? ["IN_PERSON", "VIDEO"] : [mode];
export const modeLabel = (mode: Mode) => mode === "VIDEO" ? "Video" : "In person";
export const statusLabel = (status: string) => status.toLowerCase().replaceAll("_", " ");
export const money = (fee: number, currency: string) => new Intl.NumberFormat(undefined, { style: "currency", currency }).format(fee);
export const zoned = (date: string, timeZone: string) => new Intl.DateTimeFormat(undefined, {
  dateStyle: "medium", timeStyle: "short", timeZone,
}).format(new Date(date));
export const time = (date: string, timeZone: string) => new Intl.DateTimeFormat(undefined, {
  timeStyle: "short", timeZone,
}).format(new Date(date));

export function today(timeZone?: string) {
  const parts = new Intl.DateTimeFormat("en", { year: "numeric", month: "2-digit", day: "2-digit", timeZone })
    .formatToParts(new Date());
  return ["year", "month", "day"].map(type => parts.find(part => part.type === type)?.value).join("-");
}

export async function get<T>(path: string, params?: object): Promise<T> {
  return (await api.get<T>(path, { params })).data;
}

export function useAppointmentAction<T, Input>(run: (input: Input) => Promise<T>) {
  const cache = useQueryClient();
  return useMutation({
    mutationFn: run,
    onSettled: () => cache.invalidateQueries({ queryKey: ["appointment"] }),
  });
}

export function useBookingAttempt() {
  const previous = useRef<{ request: string; key: string } | undefined>(undefined);
  return useMemo(() => ({
    submit: async (path: string, payload: object) => {
      const request = JSON.stringify([path, payload]);
      if (!previous.current || previous.current.request !== request) {
        previous.current = { request, key: crypto.randomUUID() };
      }
      return (await api.post<Appointment>(path, payload, {
        headers: { "Idempotency-Key": previous.current.key },
      })).data;
    },
  }), []);
}
