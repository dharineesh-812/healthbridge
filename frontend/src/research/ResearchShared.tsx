
import type { ReactNode } from "react";
import { message } from "../account/client";
import { EmptyState, ErrorState, LoadingState, StatusBadge, statusTone } from "../ui/primitives";
import { date, label, labels, type Audit, type Category, type Summary } from "./client";

export function ResearchNotice() {
  return <p className="research-notice">Synthetic educational research data. Participation is voluntary and does not affect care.</p>;
}
export function ResearchStatus({ value }: { value: string }) {
  const tone = ["APPROVED", "ACTIVE", "AVAILABLE", "GRANTED", "COMPLETED"].includes(value) ? "success" :
    ["SUSPENDED", "INVALIDATED", "WITHDRAWN", "DECLINED"].includes(value) ? "danger" :
      ["SUBMITTED", "CHANGES_REQUESTED", "GENERATING"].includes(value) ? "warning" : statusTone(value);
  return <StatusBadge tone={tone}>{label(value)}</StatusBadge>;
}
export function QueryState({ pending, error, retry, children }: {
  pending: boolean; error: unknown; retry?: () => unknown; children?: ReactNode;
}) {
  if (pending) return <LoadingState label="Loading research information…" />;
  if (error) return <ErrorState message={message(error)} retry={retry ? () => void retry() : undefined} />;
  return <>{children}</>;
}
export function Scope({ value }: { value: Category[] }) {
  return <ul className="research-scope">{value.map(category => <li key={category}>{labels[category]}</li>)}</ul>;
}
export function SummaryCards({ summary }: { summary: Summary }) {
  return <dl className="research-metrics">{([
    ["Eligible cohort", summary.eligible], ["Invitations", summary.invited], ["Active consents", summary.participating],
  ] as const).map(([name, value]) => <div className="surface" key={name}><dt>{name}</dt>
    <dd>{value ?? "Suppressed for privacy"}</dd></div>)}</dl>;
}
export function AuditList({ items }: { items: Audit[] }) {
  return items.length ? <ul className="research-list">{items.map((item, index) => <li key={item.occurredAt + index}>
    <strong>{label(item.event)}</strong> <ResearchStatus value={item.outcome} />
    <time dateTime={item.occurredAt}>{date(item.occurredAt)}</time>
    {item.correlationId && <details><summary>Audit references</summary><dl className="research-facts">
      <div><dt>Actor</dt><dd>{item.actorId ?? "System"}</dd></div><div><dt>Project</dt><dd>{item.projectId ?? "—"}</dd></div>
      <div><dt>Resource</dt><dd>{item.resourceId ?? "—"}</dd></div><div><dt>Correlation</dt><dd>{item.correlationId}</dd></div>
    </dl></details>}</li>)}</ul> :
    <EmptyState title="No research activity to show" />;
}
