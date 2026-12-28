// @vitest-environment jsdom
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { cleanup, render, screen } from "@testing-library/react";
import { AxiosError, AxiosHeaders } from "axios";
import { MemoryRouter } from "react-router";
import { afterEach, expect, it, vi } from "vitest";
import * as client from "./account/client";
import { AuthProvider } from "./account/AuthContext";
import { App } from "./App";

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

it("ends the public content after the care journey without operational diagnostics", async () => {
  vi.spyOn(client, "readSession").mockRejectedValue(
    new AxiosError("Unauthorized", "ERR_BAD_REQUEST", undefined, undefined, {
      status: 401, statusText: "Unauthorized", headers: {}, config: { headers: new AxiosHeaders() }, data: {},
    }),
  );
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <MemoryRouter>
        <AuthProvider>
          <App />
        </AuthProvider>
      </MemoryRouter>
    </QueryClientProvider>,
  );

  expect(screen.queryByRole("heading", { name: "System status" })).toBeNull();
  expect(screen.queryByRole("button", { name: "Refresh status" })).toBeNull();
  expect(screen.queryByRole("link", { name: "Check service status" })).toBeNull();
  expect(screen.getByRole("heading", { name: "How it works" }).closest("section"))
    .toBe(screen.getByRole("main").lastElementChild);
  expect(screen.getByRole("main").nextElementSibling).toBe(screen.getByRole("contentinfo"));
  expect(screen.getByRole("link", { name: "Record access" }).getAttribute("href"))
    .toBe("/medical-records/access");
  expect((await screen.findByRole("link", { name: "Login" })).getAttribute("href")).toBe("/login");
  expect(screen.getByRole("link", { name: "Get started" }).getAttribute("href")).toBe("/register");
  expect(screen.getByRole("link", { name: /Sign in to your workspace/i }).getAttribute("href")).toBe("/login");
});
