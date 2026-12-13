import { ArrowDownIcon, ChevronLeftIcon, ChevronRightIcon } from 'lucide-react'
import { Link, useParams } from 'react-router'
import { ApiError } from '@/api/client'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
import type { Half } from '@/api/bills'
import { currentHalf, currentYm, isYm, nextYm, prevYm, ymLabel } from '@/lib/month'
import { NotFoundPage } from '../not-found/NotFoundPage'
import { HALVES, HalfSection, halfSectionId } from './HalfSection'
import { TotalsBlock } from './TotalsBlock'
import { useCreateMonth, useMonth } from './useMonth'

function MonthNav({ ym }: { ym: string }) {
  const prev = prevYm(ym)
  const next = nextYm(ym)
  return (
    <nav aria-label="Months" className="flex items-center gap-2">
      <Button asChild variant="outline" size="sm">
        <Link to={`/months/${prev}`} aria-label={`Previous month (${ymLabel(prev)})`}>
          <ChevronLeftIcon aria-hidden="true" />
          {ymLabel(prev)}
        </Link>
      </Button>
      <Button asChild variant="outline" size="sm">
        <Link to={`/months/${next}`} aria-label={`Next month (${ymLabel(next)})`}>
          {ymLabel(next)}
          <ChevronRightIcon aria-hidden="true" />
        </Link>
      </Button>
    </nav>
  )
}

/**
 * The half whose pay run is current, when `ym` is the browser's current month
 * (the first half on days 1-15, the second from the 16th); otherwise null.
 */
function currentPayRunHalf(ym: string): Half | null {
  const today = new Date()
  return ym === currentYm(today) ? currentHalf(today) : null
}

/**
 * "Go to current pay run": jumps to (scrolls to and focuses) the current half's
 * section. Shown only for the current month once it is stored.
 */
function CurrentPayRunLink({ ym }: { ym: string }) {
  const { data: month } = useMonth(ym)
  const half = currentPayRunHalf(ym)
  if (!half || !month) return null
  const id = halfSectionId(half)
  return (
    <Button asChild variant="outline" size="sm">
      <a
        href={`#${id}`}
        onClick={(event) => {
          event.preventDefault()
          const target = document.getElementById(id)
          target?.scrollIntoView?.({ behavior: 'smooth', block: 'start' })
          target?.focus({ preventScroll: true })
        }}
      >
        <ArrowDownIcon aria-hidden="true" />
        Go to current pay run
      </a>
    </Button>
  )
}

function ErrorAlert({ message, detail, onRetry, retrying }: {
  message: string
  detail: string
  onRetry: () => void
  retrying: boolean
}) {
  return (
    <div role="alert" className="space-y-3">
      <p className="font-medium text-destructive">{message}</p>
      <p className="text-sm text-muted-foreground">{detail}</p>
      <Button variant="outline" size="sm" onClick={onRetry} disabled={retrying}>
        Try again
      </Button>
    </div>
  )
}

function AbsentMonth({ ym }: { ym: string }) {
  const create = useCreateMonth(ym)
  // A 409 means the month exists after all; the hook refetches it.
  const failed = create.isError && !(create.error instanceof ApiError && create.error.status === 409)
  return (
    <Card>
      <CardContent className="space-y-3 py-6 text-center">
        <p className="font-medium">No budget month for {ymLabel(ym)} yet.</p>
        <p className="text-sm text-muted-foreground">
          Creating it copies the active bills and the income of the most recent earlier month.
        </p>
        <Button onClick={() => create.mutate()} disabled={create.isPending}>
          {create.isPending ? 'Creating…' : 'Create this month'}
        </Button>
        {failed && (
          <ErrorAlert
            message="Could not create the budget month."
            detail={create.error.message}
            onRetry={() => create.mutate()}
            retrying={create.isPending}
          />
        )}
      </CardContent>
    </Card>
  )
}

function MonthContent({ ym }: { ym: string }) {
  const { data: month, isPending, isError, error, refetch, isFetching } = useMonth(ym)

  if (isPending) {
    return (
      <p role="status" className="text-muted-foreground">
        Loading the budget month…
      </p>
    )
  }
  // A failed refetch (say the API stopped during a pay run) keeps showing the
  // month already loaded; only a month that never loaded shows this alert.
  if (isError && month === undefined) {
    return (
      <ErrorAlert
        message="Could not load the budget month."
        detail={error instanceof ApiError && error.status === null ? 'Check that the API is running.' : error.message}
        onRetry={() => refetch()}
        retrying={isFetching}
      />
    )
  }
  if (month === null) return <AbsentMonth ym={ym} />

  const current = currentPayRunHalf(ym)
  return (
    <div className="space-y-8">
      {HALVES.map(({ half, title, paidFrom }) => (
        <HalfSection
          key={half}
          ym={ym}
          half={half}
          title={title}
          paidFrom={paidFrom}
          body={month.halves[half]}
          current={half === current}
        />
      ))}
      <section aria-labelledby="month-totals" className="space-y-2">
        <h2 id="month-totals" className="text-base font-semibold">
          Month totals
        </h2>
        <Card>
          <CardContent>
            <TotalsBlock totals={month.totals} label="Month totals" />
          </CardContent>
        </Card>
      </section>
    </div>
  )
}

/** The Month screen: `/` shows the current month, `/months/:ym` any month. */
export function MonthPage() {
  const { ym: param } = useParams()
  if (param !== undefined && !isYm(param)) return <NotFoundPage />
  const ym = param ?? currentYm()

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight">{ymLabel(ym)}</h1>
          <p className="text-sm text-muted-foreground">Budget month</p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <CurrentPayRunLink ym={ym} />
          <MonthNav ym={ym} />
        </div>
      </div>
      <MonthContent key={ym} ym={ym} />
    </div>
  )
}
