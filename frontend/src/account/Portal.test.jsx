// @vitest-environment jsdom
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { cleanup, render, screen } from "@testing-library/react";
import { AxiosError, AxiosHeaders } from "axios";
import { MemoryRouter } from "react-router";
import { afterEach, expect, it, vi } from "vitest";

vi.stubEnv("VITE_HEALTHBRIDGE_TWO_SERVICE", "1");

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  window.history.replaceState({}, "", "/");
});

function unauthorized() {
  return new AxiosError("Unauthorized", "ERR_BAD_REQUEST", undefined, undefined, {
    status: 401, statusText: "Unauthorized", headers: {}, config: { headers: new AxiosHeaders() }, data: {},
  });
}

it("displays an error alert when redirected to /login?error in two-service mode", async () => {
  window.history.replaceState({}, "", "/login?error");
  const client = await import("./client");
  vi.spyOn(client, "readSession").mockRejectedValue(unauthorized());
  const { AuthProvider } = await import("./AuthContext");
  const { Portal } = await import("./Portal");
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <MemoryRouter initialEntries={["/login?error"]}>
        <AuthProvider>
          <Portal path="/login" />
        </AuthProvider>
      </MemoryRouter>
    </QueryClientProvider>,
  );
  expect(screen.getByRole("alert").textContent).toContain("Sign in could not be completed");
  expect(screen.getByRole("link", { name: /Sign in securely/i }).getAttribute("href")).toBe("/api/v1/auth/start");
});

it("displays registration confirmation when redirected to /login?registered=1 in two-service mode", async () => {
  window.history.replaceState({}, "", "/login?registered=1");
  const client = await import("./client");
  vi.spyOn(client, "readSession").mockRejectedValue(unauthorized());
  const { AuthProvider } = await import("./AuthContext");
  const { Portal } = await import("./Portal");
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <MemoryRouter initialEntries={["/login?registered=1"]}>
        <AuthProvider>
          <Portal path="/login" />
        </AuthProvider>
      </MemoryRouter>
    </QueryClientProvider>,
  );
  expect(screen.getByRole("status").textContent).toContain("Your account is ready");
});
