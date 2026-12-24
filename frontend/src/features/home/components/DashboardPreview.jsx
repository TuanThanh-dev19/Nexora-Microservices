import { FiInbox, FiClock, FiTool, FiCheckCircle, FiGrid } from 'react-icons/fi'

const metrics = [
  ['Total Tickets', 248, FiInbox],
  ['Pending Review', 18, FiClock],
  ['In Progress', 36, FiTool],
  ['Resolved Tickets', 194, FiCheckCircle],
]
const incidents = [
  ['Projector connection', 'Lecture Hall A', 'In progress'],
  ['Leaking faucet', 'Science Center', 'Pending'],
  ['Reading light', 'Main Library', 'Resolved'],
]

export function DashboardPreview() {
  return (
    <section className="demo-board" aria-label="Campus dashboard demo">
      <header>
        <FiGrid /> Campus overview <span>Demo Data</span>
      </header>
      <div className="demo-metrics">
        {metrics.map(([label, count, Icon]) => (
          <div key={label}>
            <Icon aria-hidden="true" />
            {label}
            <strong>{count}</strong>
          </div>
        ))}
      </div>
      <div className="demo-panels">
        <article>
          <h3>Recent Incidents</h3>
          {incidents.map(([title, location, status]) => (
            <div key={title} className="demo-row">
              <div>
                {title}
                <small>{location}</small>
              </div>
              <span>{status}</span>
            </div>
          ))}
        </article>
        <article>
          <h3>Maintenance Activity</h3>
          <div className="demo-bars" aria-label="Completed tasks by day">
            {[8, 12, 9, 16, 14, 6, 4].map((n, i) => (
              <div key={i}>
                <b>{n}</b>
                <i style={{ height: n * 6 }} />
                {'MTWTFSS'[i]}
              </div>
            ))}
          </div>
        </article>
        <article>
          <h3>SLA Overview</h3>
          <div className="demo-ring">96%</div>Within target
        </article>
      </div>
    </section>
  )
}
