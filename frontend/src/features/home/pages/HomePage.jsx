import {
  FiArrowRight,
  FiLayers,
  FiPackage,
  FiClipboard,
  FiBarChart2,
} from 'react-icons/fi'
import { DashboardPreview } from '../components/DashboardPreview'
import { useAuth } from '../../auth/context/useAuth'

const features = [
  [
    FiClipboard,
    'Ticket workflow',
    'Follow each incident from the first report to the final fix.',
  ],
  [
    FiPackage,
    'Equipment',
    'Find assets by location and review changes to their status.',
  ],
  [
    FiLayers,
    'Dynamic forms',
    'Collect the right details for each type of incident.',
  ],
  [
    FiBarChart2,
    'Dashboard',
    'See open tickets and spot approaching SLA deadlines.',
  ],
]
export function HomePage() {
  const { user } = useAuth()
  return (
    <div lang="en" className="landing">
      <div className="landing-intro">
        <div className="container">
          <h1>
            Smarter Campus.
            <br />
            <em>Better Operations.</em>
          </h1>
          <p>
            Streamline campus incident reporting, maintenance workflows, and
            asset management with one unified platform.
          </p>
          <div className="d-flex justify-content-center flex-wrap gap-2">
            <a
              className="btn btn-primary"
              href={user ? '/dashboard' : '/login'}
            >
              Get Started <FiArrowRight />
            </a>
            <a className="btn btn-outline-secondary bg-white" href="#features">
              Explore Features
            </a>
          </div>
          <DashboardPreview />
        </div>
      </div>
      <div className="container landing-sections">
        <section id="features">
          <p className="eyebrow">Features</p>
          <h2>One workspace for campus care.</h2>
          <div className="feature-grid">
            {features.map(([Icon, title, body]) => (
              <article key={title}>
                <Icon />
                <h3>{title}</h3>
                <p>{body}</p>
              </article>
            ))}
          </div>
        </section>
        <section id="workflow">
          <p className="eyebrow">How it works</p>
          <h2>From report to repair.</h2>
          <ol>
            {[
              'Report an issue with its location and photos.',
              'Review the ticket and assign a technician.',
              'Record the work, verify the result and close the ticket.',
            ].map((text, i) => (
              <li key={text}>
                <strong>0{i + 1}</strong>
                {text}
              </li>
            ))}
          </ol>
        </section>
        <section id="about">
          <p className="eyebrow">About Nexora</p>
          <h2>Built for shared spaces.</h2>
          <p>
            Nexora connects students, staff and maintenance teams so everyone
            can follow the progress of repairs across campus.
          </p>
          <a href="/tickets">
            View tickets <FiArrowRight />
          </a>{' '}
          <a className="ms-4" href="/dashboard">
            Dashboard <FiArrowRight />
          </a>
        </section>
      </div>
    </div>
  )
}
