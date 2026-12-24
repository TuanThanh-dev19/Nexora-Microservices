import { NavLink, useLocation } from 'react-router'
import {
  FiGrid,
  FiTag,
  FiPlusCircle,
  FiTool,
  FiUser,
  FiUsers,
  FiPackage,
  FiBarChart2,
  FiLayers,
  FiMapPin,
  FiCpu,
  FiBriefcase,
} from 'react-icons/fi'
const icons = {
  grid: FiGrid,
  tag: FiTag,
  plus: FiPlusCircle,
  tool: FiTool,
  user: FiUser,
  '/technicians': FiBriefcase,
  '/assets': FiPackage,
  '/reports/tickets': FiBarChart2,
  '/categories': FiLayers,
  '/administration/users': FiUsers,
  '/administration/locations': FiMapPin,
  '/administration/equipment-types': FiCpu,
}
export function Sidebar({ links, close }) {
  const { pathname } = useLocation()
  return (
    <nav aria-label="Menu chính">
      {['Không gian làm việc', 'Quản lý', 'Quản trị'].map((title, i) => {
        const items = links.filter((item) => {
          if (!item.group) return i === 0
          const admin =
            item.path.startsWith('/administration') ||
            item.path === '/categories'
          return i === (admin ? 2 : 1)
        })
        return (
          items.length > 0 && (
            <section key={title}>
              <p>{title}</p>
              {items.map((item) => {
                const Icon = icons[item.icon ?? item.path] ?? FiGrid
                return (
                  <NavLink
                    key={item.path}
                    title={item.label}
                    aria-label={item.label}
                    to={item.path}
                    onClick={close}
                    end={
                      item.end &&
                      ['/tickets/new', '/technicians/me'].includes(pathname)
                    }
                  >
                    <Icon aria-hidden="true" />
                    <span>{item.label}</span>
                  </NavLink>
                )
              })}
            </section>
          )
        )
      })}
    </nav>
  )
}
