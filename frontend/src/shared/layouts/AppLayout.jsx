import { Avatar } from '../components/Avatar'
import { useState } from 'react'
import { Dropdown, Navbar, Container, Offcanvas } from 'react-bootstrap'
import { NavLink, Outlet, useLocation } from 'react-router'
import {
  FiMenu,
  FiSidebar,
  FiChevronDown,
  FiLogOut,
  FiChevronRight,
} from 'react-icons/fi'
import { useAuth } from '../../features/auth/context/useAuth'
import { navigationForRoles } from '../constants/navigation'
import { SessionCheckingSpinner } from '../components/SessionCheckingSpinner'
import { NotificationBell } from '../../features/notifications/components/NotificationBell'
import { Sidebar } from './Sidebar'

function Brand({ close }) {
  return (
    <NavLink to="/" className="brand" onClick={close}>
      <span className="brand-mark">
        <img src="/logo.jpg" alt="Nexora Logo" />
      </span>
      <span className="brand-name">Nexora</span>
    </NavLink>
  )
}

function PublicHeader({ user, isChecking }) {
  const [open, setOpen] = useState(false)
  const close = () => setOpen(false)
  const home = useLocation().pathname === '/'
  return (
    <Navbar
      expand="lg"
      className="public-header"
      expanded={open}
      onToggle={setOpen}
    >
      <Container>
        <Brand close={close} />
        <Navbar.Toggle
          aria-controls="public-navigation"
          label="Mở hoặc đóng điều hướng"
          aria-expanded={open}
        />
        <Navbar.Collapse id="public-navigation">
          <nav
            lang="en"
            aria-label="Main navigation"
            className="public-links mx-auto"
          >
            {['Home', 'Features', 'How It Works', 'About'].map((label, i) => (
              <a
                key={label}
                href={i ? '/#' + ['', 'features', 'workflow', 'about'][i] : '/'}
                onClick={close}
              >
                {label}
              </a>
            ))}
          </nav>
          {isChecking ? (
            <SessionCheckingSpinner />
          ) : (
            <NavLink
              className="btn btn-primary"
              to={user ? '/dashboard' : '/login'}
              onClick={close}
            >
              {user ? 'Dashboard' : home ? 'Sign In' : 'Đăng nhập'}
            </NavLink>
          )}
        </Navbar.Collapse>
      </Container>
    </Navbar>
  )
}

function Topbar({ user, links, logout, compact, collapse, open, show }) {
  const { pathname } = useLocation()
  const match = links
    .filter(
      (item) => pathname === item.path || pathname.startsWith(item.path + '/'),
    )
    .sort((a, b) => b.path.length - a.path.length)[0]
  const name = user.fullName ?? user.displayName ?? user.email ?? 'Tài khoản'
  return (
    <header className="workspace-bar">
      <button
        className="icon-control d-lg-none"
        aria-label="Mở hoặc đóng điều hướng"
        aria-expanded={open}
        aria-controls="sidebar"
        onClick={show}
      >
        <FiMenu />
      </button>
      <button
        className="icon-control d-none d-lg-grid"
        aria-label={compact ? 'Mở rộng thanh bên' : 'Thu gọn thanh bên'}
        aria-expanded={!compact}
        onClick={collapse}
      >
        <FiSidebar />
      </button>
      <nav aria-label="Đường dẫn" className="crumbs">
        <span className="d-none d-md-inline">
          Nexora <FiChevronRight />
        </span>
        {match && match.path !== pathname ? (
          <>
            <NavLink to={match.path}>{match.label}</NavLink>
            <FiChevronRight />
            {pathname.endsWith('/new') ? 'Tạo mới' : 'Chi tiết'}
          </>
        ) : (
          (match?.label ?? 'Trang hiện tại')
        )}
      </nav>
      <NotificationBell />
      <Dropdown align="end">
        <Dropdown.Toggle
          variant="light"
          className="account-menu"
          aria-label={'Tài khoản ' + name}
        >
          <Avatar name={name} />
          <span className="account-details d-none d-md-flex">
            <strong>{name}</strong>
            <small>{user.roles.join(' · ')}</small>
          </span>
          <FiChevronDown />
        </Dropdown.Toggle>
        <Dropdown.Menu>
          <Dropdown.Header>
            <span className="d-md-none">
              Tài khoản {name}
              <br />
            </span>
            {user.roles.join(' · ')}
          </Dropdown.Header>
          <Dropdown.Item as="button" onClick={logout}>
            <FiLogOut /> Đăng xuất
          </Dropdown.Item>
        </Dropdown.Menu>
      </Dropdown>
    </header>
  )
}

export function AppLayout() {
  const { user, isChecking, logout } = useAuth()
  const { pathname } = useLocation()
  const [compact, setCompact] = useState(false)
  const [open, setOpen] = useState(false)
  const close = () => setOpen(false)
  const workspace =
    user && !isChecking && pathname !== '/' && pathname !== '/login'
  const links = workspace ? navigationForRoles(user.roles) : []
  return (
    <div
      className={
        workspace ? 'workspace' + (compact ? ' compact' : '') : 'app-shell'
      }
    >
      <a className="skip-link" href="#main-content">
        Đến nội dung chính
      </a>
      {workspace ? (
        <Offcanvas
          responsive="lg"
          id="sidebar"
          className="side-panel"
          show={open}
          onHide={close}
          aria-label="Điều hướng"
        >
          <Offcanvas.Header closeButton closeLabel="Đóng điều hướng">
            <Brand close={close} />
          </Offcanvas.Header>
          <Offcanvas.Body>
            <div className="d-none d-lg-block">
              <Brand />
            </div>
            <Sidebar links={links} close={close} />
          </Offcanvas.Body>
        </Offcanvas>
      ) : null}
      <div className="workspace-content">
        {workspace ? (
          <Topbar
            {...{ user, links, logout, compact, open }}
            show={() => setOpen(true)}
            collapse={() => setCompact(!compact)}
          />
        ) : (
          <PublicHeader {...{ user, isChecking }} />
        )}
        <main id="main-content" className="app-main" tabIndex={-1}>
          <Outlet />
        </main>
        <footer className="app-footer">
          <Container>
            <span>
              <strong>Nexora</strong> · Campus care
            </span>
            <span>
              {pathname === '/'
                ? 'Connected campus operations.'
                : 'Kết nối để chăm sóc không gian chung.'}
            </span>
          </Container>
        </footer>
      </div>
    </div>
  )
}
