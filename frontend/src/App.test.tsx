// @vitest-environment jsdom
import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, expect, it } from "vitest";
import { App } from "./App";

afterEach(cleanup);

it("ends the public content after the care journey without operational diagnostics", () => {
  render(<App />);

  expect(screen.queryByRole("heading", { name: "System status" })).toBeNull();
  expect(screen.queryByRole("button", { name: "Refresh status" })).toBeNull();
  expect(screen.queryByRole("link", { name: "Check service status" })).toBeNull();
  expect(screen.getByRole("heading", { name: "How it works" }).closest("section"))
    .toBe(screen.getByRole("main").lastElementChild);
  expect(screen.getByRole("main").nextElementSibling).toBe(screen.getByRole("contentinfo"));
  expect(screen.getByRole("link", { name: "Record access" }).getAttribute("href"))
    .toBe("/medical-records/access");
});
