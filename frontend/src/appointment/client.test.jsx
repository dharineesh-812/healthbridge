// @vitest-environment jsdom

import { renderHook } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { api } from "../account/client";
import { useBookingAttempt } from "./client";

afterEach(() => vi.restoreAllMocks());

describe("booking requests", () => {
  it("reuses the attempt key when the response is lost and changes it for a new request", async () => {
    const confirmation = { id: "appointment", reference: "HB-synthetic" };
    const post = vi.spyOn(api, "post")
      .mockRejectedValueOnce(new Error("Connection closed before the response"))
      .mockResolvedValue({ data: confirmation });
    const { result, rerender } = renderHook(() => useBookingAttempt());
    const booking = { slotId: "slot-a", mode: "VIDEO" };
    await expect(result.current.submit("/appointments", booking)).rejects.toThrow("Connection closed");
    rerender();
    await expect(result.current.submit("/appointments", { ...booking })).resolves.toEqual(confirmation);
    await result.current.submit("/appointments", { ...booking, slotId: "slot-b" });

    const keys = post.mock.calls.map(([, , config]) => config?.headers?.["Idempotency-Key"]);
    expect(keys[0]).toEqual(expect.any(String));
    expect(keys[1]).toBe(keys[0]);
    expect(keys[2]).not.toBe(keys[0]);
  });
});
