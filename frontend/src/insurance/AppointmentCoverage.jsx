import { useQuery } from "@tanstack/react-query";
import { message } from "../account/client";
import { get } from "../appointment/client";
import { dateTime, disclaimer, label } from "./client";
import { estimate } from "./InsurancePanel";

export function AppointmentCoverage({ appointmentId }) {
  const coverage = useQuery({
    queryKey: ["appointment", "insurance", appointmentId],
    queryFn: () => get("/appointments/" + appointmentId + "/insurance"),
  });
  if (coverage.isPending) return <p role="status">Loading payment preference…</p>;
  if (coverage.isError) return <p role="alert">{message(coverage.error)}</p>;
  const item = coverage.data;
  if (!item || item.paymentPreference === "SELF_PAY") return <p>Self-pay · {estimate(item?.consultationFee, item?.currency ?? "INR")}</p>;
  return <div>
    <p><strong>{item.providerName}</strong> · {item.planName} · {item.maskedPolicyNumber}</p>
    {item.invalidated && <p role="status">Rescheduling invalidated this estimate. The amounts below are from the original booking.</p>}
    <dl className="insurance-facts">
      <div><dt>Consultation fee</dt><dd>{estimate(item.consultationFee, item.currency)}</dd></div>
      <div><dt>Eligibility at booking</dt><dd>{item.eligibilityStatus ? label(item.eligibilityStatus) : "Unknown"}</dd></div>
      <div><dt>Estimated insurer contribution</dt><dd>{estimate(item.estimatedCoveredAmount, item.currency)}</dd></div>
      <div><dt>Estimated patient expense</dt><dd>{estimate(item.estimatedPatientAmount, item.currency)}</dd></div>
      <div><dt>Preauthorization at booking</dt><dd>{item.preauthorizationStatus ? label(item.preauthorizationStatus) : "Unknown"}</dd></div>
      <div><dt>Verified</dt><dd>{item.checkedAt ? dateTime(item.checkedAt) : "—"}</dd></div>
    </dl>
    <p>{disclaimer}</p>
  </div>;
}
