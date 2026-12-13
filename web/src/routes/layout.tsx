import { Link, NavLink, Outlet, useLocation } from 'react-router'
import { cn } from '@/lib/utils'

function navClass(isActive: boolean) {
  return isActive
    ? 'font-medium text-foreground underline underline-offset-4'
    : 'text-muted-foreground hover:text-foreground'
}

export function Layout() {
  const { pathname } = useLocation()
  // Month is the home page and every /months/:ym screen.
  const onMonth = pathname === '/' || pathname.startsWith('/months/')

  return (
    <div className="min-h-svh bg-background">
      <header className="border-b">
        <div className="mx-auto flex max-w-5xl items-center gap-6 px-4 py-3">
          <Link to="/" className="text-lg font-semibold tracking-tight">
            Budgeteer
          </Link>
          <nav aria-label="Main" className="flex items-center gap-4 text-sm">
            <Link to="/" aria-current={onMonth ? 'page' : undefined} className={cn(navClass(onMonth))}>
              Month
            </Link>
            <NavLink to="/history" className={({ isActive }) => navClass(isActive)}>
              History
            </NavLink>
            <NavLink to="/bills" className={({ isActive }) => navClass(isActive)}>
              Bills
            </NavLink>
            <NavLink to="/status" className={({ isActive }) => navClass(isActive)}>
              Status
            </NavLink>
          </nav>
        </div>
      </header>
      <main className="mx-auto max-w-5xl px-4 py-8">
        <Outlet />
      </main>
    </div>
  )
}
