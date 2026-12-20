import { beforeEach, vi } from "vitest";

// jsdom exposes HTMLDialogElement without its native modal methods.
beforeEach(() => {
  if (typeof HTMLDialogElement.prototype.showModal !== "function") {
    Object.defineProperties(HTMLDialogElement.prototype, {
      showModal: { configurable: true, value: vi.fn(function(this: HTMLDialogElement) { this.setAttribute("open", ""); }) },
      close: { configurable: true, value: vi.fn(function(this: HTMLDialogElement) { this.removeAttribute("open"); }) },
    });
  }
});
