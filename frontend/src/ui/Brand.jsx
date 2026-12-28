import { HeartPulse } from "lucide-react";
import { Link } from "react-router";

export function Brand() {
  return <Link to="/" className="wordmark"><span className="brand-icon"><HeartPulse size={20} aria-hidden="true" /></span>
    Health<span>Bridge</span></Link>;
}
