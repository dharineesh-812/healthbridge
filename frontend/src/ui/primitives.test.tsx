// @vitest-environment jsdom
import "./testing/dialog";
import { useState } from "react";
import { act, cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { ConfirmationDialog, Pagination, StatusBadge, StepIndicator, SuccessToast } from "./primitives";

afterEach(cleanup);

describe("shared workspace components", () => {
  it("restores focus when dismissing a confirmation", () => {
    function Example() {
      const [open, setOpen] = useState(false);
      return <><button onClick={() => setOpen(true)}>Review</button>
        {open && <ConfirmationDialog title="Revoke record access?" description="Future access will end."
          action="Confirm revocation" onClose={() => setOpen(false)} onConfirm={() => setOpen(false)} />}</>;
    }
    render(<Example />);
    const trigger = screen.getByRole("button", { name: "Review" });
    trigger.focus();
    fireEvent.click(trigger);
    const dialog = screen.getByRole("dialog", { name: "Revoke record access?" });
    fireEvent.click(within(dialog).getByRole("button", { name: "Go back" }));
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(document.activeElement).toBe(trigger);
  });

  it("exposes page limits through disabled native buttons", () => {
    const onPage = vi.fn();
    render(<Pagination page={0} next onPage={onPage} />);
    expect((screen.getByRole("button", { name: "Previous page" }) as HTMLButtonElement).disabled).toBe(true);
    fireEvent.click(screen.getByRole("button", { name: "Next page" }));
    expect(onPage).toHaveBeenCalledWith(1);
  });

  it("keeps progress and statuses readable without color", () => {
    render(<><StepIndicator steps={["Provider", "Date and time", "Review"]} current={1} />
      <StatusBadge tone="warning">Waiting list</StatusBadge></>);
    expect(screen.getByText("Date and time").getAttribute("aria-current")).toBe("step");
    expect(screen.getByText("Waiting list").textContent).toBe("Waiting list");
  });

  it("announces success and removes the toast after its display time", () => {
    vi.useFakeTimers();
    try {
      const view = render(<SuccessToast text="" />);
      view.rerender(<SuccessToast text="Profile saved." />);
      const toast = within(screen.getByRole("status")).getByText("Profile saved.");
      expect(toast.hidden).toBe(false);
      act(() => vi.advanceTimersByTime(7500));
      expect(toast.hidden).toBe(true);
    } finally {
      vi.useRealTimers();
    }
  });
});
