import { useEffect, useId, useRef, type ButtonHTMLAttributes, type ReactNode } from "react";
import { ArrowRight, CheckCircle2, Inbox, X, type LucideIcon } from "lucide-react";

type ButtonProps = ButtonHTMLAttributes<HTMLButtonElement> & { variant?: "primary" | "outline" | "danger" | "quiet" };
export function Button({ variant = "outline", className = "", type = "button", ...props }: ButtonProps) {
  return <button type={type} className={`button button-${variant} ${className}`} {...props} />;
}
export function IconButton({ icon: Icon, label, ...props }: Omit<ButtonProps, "children"> & { icon: LucideIcon; label: string }) {
  return <Button {...props} className={`icon-button ${props.className ?? ""}`} aria-label={label} title={label}>
    <Icon size={19} aria-hidden="true" />
  </Button>;
}
export function PageHeader({ title, description, actions }: { title: string; description?: string; actions?: ReactNode }) {
  return <div className="page-heading"><div><h1>{title}</h1>{description && <p>{description}</p>}</div>{actions}</div>;
}
export function SectionHeader({ title, action }: { title: string; action?: ReactNode }) {
  return <div className="section-title"><h2>{title}</h2>{action}</div>;
}
export function Avatar({ name, icon: Icon }: { name: string; icon?: LucideIcon }) {
  const initials = name.trim().replace(/^dr\.\s+/i, "").split(/\s+/).slice(0, 2).map(word => word[0]).join("").toUpperCase();
  return <span className="avatar" aria-hidden="true">{Icon ? <Icon size={20} /> : initials || "HB"}</span>;
}

export function StatusBadge({ children, tone = "neutral" }: { children: ReactNode; tone?: "neutral" | "success" | "warning" | "danger" | "info" }) {
  return <span className="status-badge" data-tone={tone}>{children}</span>;
}
export function statusTone(status: string) {
  if (["ACTIVE", "AVAILABLE", "VALID", "ELIGIBLE", "IN_NETWORK", "APPROVED", "CONFIRMED", "COMPLETED", "PASSED"].includes(status)) return "success";
  if (["PENDING", "WAITING", "REQUESTED", "REQUIRED", "PARTIALLY_COVERED", "PRE_AUTH_REQUIRED", "QUARANTINED", "OFFERED"].includes(status)) return "warning";
  if (["REJECTED", "INVALID", "FAILED", "INELIGIBLE", "OUT_OF_NETWORK", "CANCELLED", "REVOKED"].includes(status)) return "danger";
  if (["CHECKED_IN", "UPLOADING", "DRAFT"].includes(status)) return "info";
  return "neutral";
}
export function EmptyState({ title, detail, action, icon: Icon = Inbox }: { title: string; detail?: string; action?: ReactNode; icon?: LucideIcon }) {
  return <div className="empty-state"><span className="empty-icon"><Icon size={21} aria-hidden="true" /></span>
    <div><strong>{title}</strong>{detail && <p>{detail}</p>}{action}</div>
  </div>;
}
export function LoadingState({ label = "Loading…" }: { label?: string }) {
  return <div className="loading-state" role="status"><span>{label}</span><span aria-hidden="true" /><span aria-hidden="true" /></div>;
}
export function ErrorState({ message, retry }: { message: string; retry?: () => void }) {
  return <div className="error-state" role="alert">{message}{retry && <Button onClick={retry}>Try again</Button>}</div>;
}
export function SuccessToast({ text }: { text: string }) {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const toast = ref.current;
    if (!toast || !text) return;
    toast.hidden = false;
    const timeout = window.setTimeout(() => { toast.hidden = true; }, 7500);
    return () => window.clearTimeout(timeout);
  }, [text]);
  return <div className="toast-status" role="status" aria-live="polite">
    <div className="success-toast" ref={ref} hidden={!text}>
      <CheckCircle2 size={20} aria-hidden="true" />{text}
    </div>
  </div>;
}
export function MetricCard({ label, value, href, icon: Icon }: { label: string; value: ReactNode; href: string; icon: LucideIcon }) {
  return <a className="metric-card" href={href}><span className="metric-icon"><Icon size={19} aria-hidden="true" /></span>
    <span className="metric-value">{value}</span><span>{label}</span><ArrowRight className="metric-arrow" size={16} aria-hidden="true" />
  </a>;
}
export function Pagination({ page, next, onPage }: { page: number; next?: boolean; onPage: (next: number) => void }) {
  if (!page && !next) return null;
  return <nav className="pagination" aria-label="Pagination">
    <Button disabled={!page} onClick={() => onPage(page - 1)}>Previous page</Button>
    <span>Page {page + 1}</span>
    <Button disabled={!next} onClick={() => onPage(page + 1)}>Next page</Button>
  </nav>;
}
export function Dialog({ title, children, close, drawer = false }: {
  title: string; children: ReactNode; close: () => void; drawer?: boolean;
}) {
  const heading = useId();
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    const previous = document.activeElement;
    dialog.showModal();
    return () => {
      dialog.close();
      if (previous instanceof HTMLElement && previous.isConnected) previous.focus();
    };
  }, []);
  return <dialog ref={ref} className={drawer ? "ui-dialog ui-drawer" : "ui-dialog"} aria-labelledby={heading}
    onCancel={event => { event.preventDefault(); close(); }} onClick={event => { if (event.target === event.currentTarget) close(); }}>
    <div className="dialog-inner">
      <div className="dialog-heading"><h2 id={heading}>{title}</h2><IconButton icon={X} label="Close" variant="quiet" onClick={close} /></div>
      {children}
    </div>
  </dialog>;
}
export function ConfirmationDialog({ title, description, action, onConfirm, onClose, danger = false, busy, error }: {
  title: string; description: string; action: string; onConfirm: () => void; onClose: () => void;
  danger?: boolean; busy?: boolean; error?: string;
}) {
  return <Dialog title={title} close={onClose}><p>{description}</p>{error && <ErrorState message={error} />}<div className="dialog-actions">
    <Button onClick={onClose}>Go back</Button>
    <Button disabled={busy} variant={danger ? "danger" : "primary"} onClick={onConfirm}>{action}</Button>
  </div></Dialog>;
}
export function StepIndicator({ steps, current, label = "Booking progress" }: { steps: string[]; current: number; label?: string }) {
  return <ol className="step-list" aria-label={label}>{steps.map((step, index) => (
    <li key={step} aria-current={current === index ? "step" : undefined} data-complete={index < current}>
      <span aria-hidden="true">{index + 1}</span>{step}
    </li>
  ))}</ol>;
}
