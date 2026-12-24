import { TICKET_STATUS_LABELS } from '../constants/ticketStatuses'
export function TicketStatusBadge({ status }) {
  const label = TICKET_STATUS_LABELS[status] ?? status ?? 'Không xác định'
  return (
    <span className="badge ticket-status status-badge" data-status={status}>
      {label}
    </span>
  )
}
