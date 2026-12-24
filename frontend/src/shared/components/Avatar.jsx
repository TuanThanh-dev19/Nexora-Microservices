export function Avatar({ name }) {
  return (
    <span className="account-avatar" aria-hidden="true">
      {name?.trim().charAt(0).toUpperCase() || '•'}
    </span>
  )
}
