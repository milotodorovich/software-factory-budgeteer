import { Link } from 'react-router'

/** Fallback for unknown client routes (not a screen of its own). */
export function NotFoundPage() {
  return (
    <div className="space-y-2 text-center">
      <p className="font-medium">Page not found.</p>
      <Link to="/" className="text-sm underline underline-offset-4">
        Go to the home page
      </Link>
    </div>
  )
}
