import { Link, NavLink, Outlet } from 'react-router'

export function Layout() {
  return (
    <div className="min-h-svh bg-background">
      <header className="border-b">
        <div className="mx-auto flex max-w-5xl items-center gap-6 px-4 py-3">
          <Link to="/" className="text-lg font-semibold tracking-tight">
            Budgeteer
          </Link>
          <nav aria-label="Main" className="flex items-center gap-4 text-sm">
            <NavLink
              to="/bills"
              className={({ isActive }) =>
                isActive
                  ? 'font-medium text-foreground underline underline-offset-4'
                  : 'text-muted-foreground hover:text-foreground'
              }
            >
              Bills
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
