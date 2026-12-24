import { Table } from 'react-bootstrap'

export function DataTable({ label, ...props }) {
  return (
    <div
      className="table-responsive"
      role="region"
      aria-label={label}
      tabIndex={0}
    >
      <Table aria-label={label} {...props} />
    </div>
  )
}
