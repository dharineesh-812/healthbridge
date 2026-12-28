import { useState } from "react";
import { Link } from "react-router";
import { ArrowRight, Building2, CalendarDays, FileHeart, LockKeyhole, Menu, Search, ShieldCheck, Stethoscope } from "lucide-react";
import { dashboardRoute, useAuth } from "./account/AuthContext";
import { PublicAccountControls, PublicAccountDrawerItems } from "./account/PublicNav";
import { Brand } from "./ui/Brand";
import { Button, Dialog, IconButton } from "./ui/primitives";

const links = [
  { title: "Find Doctors", href: "/discovery/doctors" },
  { title: "Hospitals", href: "/discovery/hospitals" },
  { title: "How It Works", href: "#how-it-works" },
  { title: "Features", href: "#features" },
];
const features = [
  { title: "Find the right provider", description: "Filter verified doctors by specialty, location, consultation fee, and availability.", href: "/discovery/doctors", icon: Stethoscope },
  { title: "Explore hospitals", description: "See hospital details, affiliated doctors, and where each doctor consults.", href: "/discovery/hospitals", icon: Building2 },
  { title: "Book and manage visits", description: "Select an available time, then manage your appointment or join a waiting list.", href: "/appointments", icon: CalendarDays },
  { title: "Check insurance eligibility", description: "Compare simulated coverage estimates and choose insurance or self-pay.", href: "/insurance", icon: ShieldCheck },
  { title: "Manage medical records", description: "Upload documents and view finalized notes and prescriptions in one place.", href: "/medical-records", icon: FileHeart },
  { title: "Control who can access records", description: "Approve limited access for a doctor and revoke it from your workspace.", href: "/medical-records/access", icon: LockKeyhole },
];
const journey = [
  ["Find a doctor", "Search by specialty or match by care preferences."],
  ["Check eligibility", "Review your simulated insurance estimate."],
  ["Book an appointment", "Choose a hospital, date, and time."],
  ["Manage your records", "Keep documents, notes, and access decisions together."],
];

export function App() {
  const [menu, setMenu] = useState(false);
  const { status, user, refresh } = useAuth();
  return <div className="landing">
    <a className="skip-link" href="#main">Skip to content</a>
    <header className="site-header landing-header">
      <div className="shell header-content">
        <Brand />
        <nav className="header-nav" aria-label="Main navigation">
          {links.map(link => <a key={link.href} className="header-link" href={link.href}>{link.title}</a>)}
        </nav>
        <div className="public-actions">
          <PublicAccountControls />
          <IconButton className="public-menu" icon={Menu} label="Open navigation" variant="quiet"
            aria-expanded={menu} onClick={() => setMenu(true)} />
        </div>
      </div>
    </header>
    {menu && <Dialog title="Navigation" drawer close={() => setMenu(false)}>
      <nav className="public-drawer-links" aria-label="Main navigation">
        {links.map(link => <a key={link.href} href={link.href} onClick={() => setMenu(false)}>{link.title}</a>)}
        <PublicAccountDrawerItems close={() => setMenu(false)} />
      </nav>
    </Dialog>}
    <main id="main" tabIndex={-1}>
      <section className="shell hero" aria-labelledby="hero-title">
        <div>
          <p className="demo-label">Portfolio demonstration · Synthetic data only</p>
          <h1 id="hero-title">Find and manage your care</h1>
          <p className="hero-copy">Search the provider directory, compare simulated insurance estimates, and manage appointments and medical records in your workspace.</p>
          <div className="hero-actions">
            {status === "loading" && (
              <span className="hero-cta-loading" role="status" aria-label="Checking session" />
            )}
            {status === "authenticated" && user && (
              <Link className="button button-outline" to={dashboardRoute(user.role)}>Go to Dashboard <ArrowRight size={17} aria-hidden="true" /></Link>
            )}
            {status === "unauthenticated" && (
              <a className="button button-outline" href="/login">Sign in to your workspace <ArrowRight size={17} aria-hidden="true" /></a>
            )}
            {status === "error" && (
              <div className="hero-session-error" role="status">
                <span>Unable to verify your session.</span>
                <Button variant="outline" onClick={() => void refresh()}>Retry</Button>
              </div>
            )}
          </div>
        </div>
        <section className="hero-search" aria-labelledby="provider-search-title">
          <h2 id="provider-search-title">Find a doctor</h2>
          <form action="/discovery/doctors" role="search" aria-label="Provider directory">
            <label htmlFor="provider-name">Doctor name</label>
            <div className="hero-search-controls">
              <input id="provider-name" name="name" type="search" maxLength={120} placeholder="Enter a name" />
              <button className="button button-primary"><Search size={17} aria-hidden="true" /> Search</button>
            </div>
          </form>
          <div className="hero-search-links"><a href="/discovery/doctors">Browse all doctors</a><a href="/discovery/hospitals">Browse hospitals</a></div>
        </section>
      </section>
      <section className="landing-band" id="features" aria-labelledby="features-title">
        <div className="shell">
          <h2 id="features-title">What you can do with HealthBridge</h2>
          <ul className="feature-grid">
            {features.map(({ title, description, href, icon: Icon }) => <li className="feature-card" key={title}>
              <span className="feature-icon"><Icon size={21} aria-hidden="true" /></span>
              <h3><a href={href}>{title}</a></h3><p>{description}</p>
            </li>)}
          </ul>
        </div>
      </section>
      <section className="shell landing-section" id="how-it-works" aria-labelledby="journey-title">
        <h2 id="journey-title">How it works</h2>
        <ol className="journey">{journey.map(([title, detail]) => <li key={title}>
          <h3>{title}</h3><p>{detail}</p>
        </li>)}</ol>
      </section>
    </main>
    <footer className="site-footer">
      <div className="shell footer-inner">
        <div id="about"><Brand /><p>HealthBridge is an educational demonstration of healthcare coordination. Use synthetic information and documents.</p></div>
        <div><h2>Explore</h2><nav aria-label="Product navigation"><a href="/discovery/doctors">Find doctors</a>
          <a href="/discovery/hospitals">Hospitals</a>{status === "authenticated" && user
            ? <Link to={dashboardRoute(user.role)}>Dashboard</Link>
            : <a href="/dashboard">My account</a>}</nav></div>
        <div id="privacy"><h2>Privacy and support</h2><p>Patients manage access through their record workspace.</p>
          <nav aria-label="Privacy and support"><a href="/medical-records/access">Record access</a></nav></div>
      </div>
    </footer>
  </div>;
}
