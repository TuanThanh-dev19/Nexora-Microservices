import { PRIORITY_LABELS } from '../constants/priorities'
export function PriorityBadge({ priority }) {
  return (
    <span className="badge priority-badge" data-priority={priority}>
      {PRIORITY_LABELS[priority] ?? priority}
    </span>
  )
}
