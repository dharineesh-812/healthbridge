import { Activity, Building2, Compass, HeartPulse, Stethoscope } from 'lucide-react';
import { HealthPanel } from './health/HealthPanel';

const discoveryFeatures = [
  {
    title: 'Find doctors',
    description: 'Search by specialty, city, consultation fee, and planned availability.',
    icon: Stethoscope,
  },
  {
    title: 'Find hospitals',
    description: 'Explore verified hospitals by location and the specialties available there.',
    icon: Building2,
  },
  {
    title: 'Match by preference',
    description: 'Compare doctors against your care preferences and see why each result appears.',
    icon: Compass,
  },
];

export function App() {
  return (
    <>
      <header className="site-header" id="top">
        <a className="skip-link" href="#main">Skip to content</a>
        <div className="shell header-content">
          <a href="#top" className="wordmark">
            <span className="brand-icon"><HeartPulse size={23} aria-hidden="true" /></span>
            Health<span>Bridge</span>
          </a>
          <nav className="header-nav" aria-label="Main navigation">
            <a className="header-link" href="/dashboard">My account</a>
            <a className="header-link" href="/discovery/doctors">Care discovery</a>
            <a className="button button-outline" href="#system-status">
              <Activity size={16} aria-hidden="true" /> System status
            </a>
          </nav>
        </div>
      </header>

      <main id="main" tabIndex={-1}>
        <section className="shell hero" aria-labelledby="hero-title">
          <div className="hero-content">
            <p className="eyebrow">Healthcare coordination</p>
            <h1 id="hero-title">A clearer path <em>to better care.</em></h1>
            <p className="hero-copy">
              HealthBridge is building a simpler way to find doctors and hospitals, compare consultation options, and plan your next step.
            </p>
            <div className="hero-actions">
              <a href="/discovery/doctors" className="button button-primary">Explore care discovery</a>
            </div>
          </div>
          <img className="hero-image" src="/care-consultation.jpg" width={1448} height={1086}
            fetchPriority="high" alt="A physician speaking with a patient during a clinic consultation" />
        </section>

        <section className="discovery-section" id="discovery" aria-labelledby="discovery-title">
          <div className="shell">
            <div className="section-heading">
              <div>
                <p className="eyebrow">Provider directory</p>
                <h2 id="discovery-title">Explore care options</h2>
              </div>
              <p>Compare providers by the details that matter when choosing where to seek care.</p>
            </div>
            <ul className="feature-grid">
              {discoveryFeatures.map(({ title, description, icon: Icon }) => (
                <li className="feature-card" key={title}>
                  <div className="feature-icon" aria-hidden="true"><Icon size={24} strokeWidth={1.8} /></div>
                  <h3><a href={title === 'Find doctors' ? '/discovery/doctors' : title === 'Find hospitals' ? '/discovery/hospitals' : '/discovery/match'}>{title}</a></h3>
                  <p>{description}</p>
                </li>
              ))}
            </ul>
            <p className="roadmap-note">Book consultations with verified providers through the doctor directory.</p>
          </div>
        </section>

        <div className="shell"><HealthPanel /></div>
      </main>

      <footer className="site-footer">
        <div className="shell footer-inner">
          <a href="#top" className="wordmark footer-wordmark">
            <span className="brand-icon"><HeartPulse size={18} aria-hidden="true" /></span>
            Health<span>Bridge</span>
          </a>
          <p>Healthcare coordination</p>
        </div>
      </footer>
    </>
  );
}
