import { useState } from "react";
import { message } from "../account/client";
import { Button, ErrorState } from "./primitives";

export function ActionForm({ children, onSubmit, submit, variant = "primary" }) {
  const [busy, loading] = useState(false);
  const [error, fail] = useState("");
  async function send(event) {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    loading(true);
    fail("");
    try { await onSubmit(data); }
    catch (e) { fail(message(e)); }
    finally { loading(false); }
  }
  return <form onSubmit={send} aria-busy={busy}>
    {children}
    {error && <ErrorState message={error} />}
    <Button type="submit" variant={variant} disabled={busy}>{busy ? "Working…" : submit}</Button>
  </form>;
}
