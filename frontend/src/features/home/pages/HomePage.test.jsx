import { render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { HomePage } from './HomePage'

import { useAuth } from '../../auth/context/useAuth'
vi.mock('../../auth/context/useAuth', () => ({
  useAuth: vi.fn(() => ({ user: null })),
}))
describe('HomePage', () => {
  it('describes the main Nexora workflow modules', () => {
    render(<HomePage />)

    expect(
      screen.getByRole('heading', { name: /Smarter Campus/ }),
    ).toBeInTheDocument()
    expect(screen.getByText('Demo Data')).toBeInTheDocument()
    expect(screen.getByRole('link', { name: /Get Started/ })).toHaveAttribute(
      'href',
      '/login',
    )
    expect(screen.getByText('Ticket workflow')).toBeInTheDocument()
    expect(screen.getByText('Dynamic forms')).toBeInTheDocument()
  })
})

it('offers the workspace to a signed-in visitor while keeping the preview public', () => {
  useAuth.mockReturnValueOnce({ user: { roles: ['ADMIN'] } })
  render(<HomePage />)
  expect(screen.getByRole('link', { name: /Get Started/ })).toHaveAttribute(
    'href',
    '/dashboard',
  )
  expect(screen.getByText('Demo Data')).toBeInTheDocument()
  for (const id of ['features', 'workflow', 'about'])
    expect(document.getElementById(id)).toBeInTheDocument()
})
