/* @vitest-environment jsdom */
import "../ui/testing/dialog";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, expect, test, vi } from "vitest";
import { api } from "../account/client";
import { SystemOperations } from "./SystemOperations";

afterEach(() => { cleanup(); vi.restoreAllMocks(); });

test("shows a degraded service and confirms a replay before sending it", async () => {
  const failure = {
    id: "fixture-event", type: "BOOKING", source: "notifications", attempts: 4,
    failedAt: "2026-12-08T10:00:00Z", reason: "RETRY_EXHAUSTED", replayable: true,
  };
  vi.spyOn(api, "get").mockImplementation(async path => {
    if (path.endsWith("/health")) return { data: { postgres: "UP", redis: "DOWN" } };
    if (path.endsWith("/outbox/statistics")) return { data: { states: { PENDING: 3 }, oldestPendingSeconds: 20, deadLetters: { notifications: 1 } } };
    if (path.endsWith("/cache/statistics")) return { data: { hitRatio: 0.8, hits: 80, misses: 20, failures: 1, bypassed: 0 } };
    if (path.endsWith("/events/failed")) return { data: { items: [failure], page: 0, hasNext: false } };
    if (path.endsWith("/outbox")) return { data: { items: [], page: 0, hasNext: false } };
    return { data: [] };
  });
  const post = vi.spyOn(api, "post").mockResolvedValue({ status: 202 });
  render(<QueryClientProvider client={new QueryClient()}><SystemOperations /></QueryClientProvider>);
  expect(await screen.findByText(/Some services are degraded/)).toBeTruthy();
  fireEvent.click(await screen.findByRole("button", { name: "Review replay" }));
  expect(post).not.toHaveBeenCalled();
  fireEvent.click(within(screen.getByRole("dialog", { name: "Replay this event?" })).getByRole("button", { name: "Replay event" }));
  expect(await screen.findByText("The event was queued for replay.")).toBeTruthy();
  expect(post).toHaveBeenCalledWith("/admin/system/events/fixture-event/replay");
});
