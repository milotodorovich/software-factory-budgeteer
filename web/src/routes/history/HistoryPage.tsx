import { Link } from 'react-router'
import { ApiError } from '@/api/client'
import type { MonthSummary } from '@/api/history'
import type { Totals } from '@/api/months'
import { ErrorAlert } from '@/components/ErrorAlert'
import { Card, CardContent } from '@/components/ui/card'
import { formatCents } from '@/lib/format'
import { currentYm, ymLabel } from '@/lib/month'
import { cn } from '@/lib/utils'
import { HALVES } from '../month/HalfSection'
import { useHistory } from './useHistory'

/** The three column groups: each half (titles from the Month screen), then the month. */
const GROUPS: { key: string; title: string; totals: (m: MonthSummary) => Totals }[] = [
  ...HALVES.map(({ half, title }) => ({ key: half, title, totals: (m: MonthSummary) => m.halves[half] })),
  { key: 'month', title: 'Month', totals: (m: MonthSummary) => m.totals },
]

const FIGURES = ['Income total', 'Bills total', 'Leftover'] as const

/** One figure the API computed; a negative leftover uses the destructive colour. */
function Amount({ cents, leftover = false }: { cents: number; leftover?: boolean }) {
  const negative = leftover && cents < 0
  return (
    <td
      data-negative={negative || undefined}
      className={cn('px-3 py-2 text-right tabular-nums', leftover && 'font-medium', negative && 'text-destructive')}
    >
      {formatCents(cents)}
    </td>
  )
}

function HistoryTable({ months }: { months: MonthSummary[] }) {
  return (
    <Card className="py-0">
      {/* Scrolls sideways on narrow screens instead of widening the page. */}
      <div className="overflow-x-auto">
        <table className="w-full min-w-[56rem] border-collapse text-sm">
          <caption className="sr-only">Budget months, newest first, with each half's totals and the month's</caption>
          <thead className="bg-muted/50 text-muted-foreground">
            <tr>
              <th scope="col" rowSpan={2} className="px-3 py-2 text-left font-medium">
                Month
              </th>
              {GROUPS.map((g) => (
                <th key={g.key} scope="colgroup" colSpan={3} className="border-l px-3 pt-2 text-center font-medium text-foreground">
                  {g.title}
                </th>
              ))}
            </tr>
            <tr>
              {GROUPS.flatMap((g) =>
                FIGURES.map((f, i) => (
                  <th
                    key={`${g.key}-${f}`}
                    scope="col"
                    aria-label={`${g.title}: ${f}`}
                    className={cn('px-3 pb-2 text-right text-xs font-medium whitespace-nowrap', i === 0 && 'border-l')}
                  >
                    {f}
                  </th>
                )),
              )}
            </tr>
          </thead>
          <tbody className="divide-y">
            {months.map((m) => (
              <tr key={m.month} data-month={m.month}>
                <th scope="row" className="px-3 py-2 text-left font-medium whitespace-nowrap">
                  <Link to={`/months/${m.month}`} className="underline underline-offset-4 hover:text-foreground">
                    {ymLabel(m.month)}
                  </Link>
                </th>
                {GROUPS.flatMap((g) => {
                  const t = g.totals(m)
                  return [
                    <Amount key={`${g.key}-income`} cents={t.incomeCents} />,
                    <Amount key={`${g.key}-bills`} cents={t.billsCents} />,
                    <Amount key={`${g.key}-leftover`} cents={t.leftoverCents} leftover />,
                  ]
                })}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </Card>
  )
}

function HistoryContent() {
  const { data: months, isPending, isError, error, refetch, isFetching } = useHistory()

  if (isPending) {
    return (
      <p role="status" className="text-muted-foreground">
        Loading the history…
      </p>
    )
  }
  if (isError && months === undefined) {
    return (
      <ErrorAlert
        message="Could not load the history."
        detail={error instanceof ApiError && error.status === null ? 'Check that the API is running.' : error.message}
        onRetry={() => refetch()}
        retrying={isFetching}
      />
    )
  }
  if (months.length === 0) {
    const ym = currentYm()
    return (
      <Card>
        <CardContent className="space-y-3 py-6 text-center">
          <p className="font-medium">No budget months yet.</p>
          <Link to={`/months/${ym}`} className="text-sm underline underline-offset-4">
            Go to {ymLabel(ym)}
          </Link>
        </CardContent>
      </Card>
    )
  }
  return <HistoryTable months={months} />
}

/** The History screen: every stored budget month's totals, newest first. */
export function HistoryPage() {
  return (
    <div className="space-y-6">
      <div>
        <h1 className="text-2xl font-semibold tracking-tight">History</h1>
        <p className="text-sm text-muted-foreground">Every budget month, newest first. Open a month to see it as stored.</p>
      </div>
      <HistoryContent />
    </div>
  )
}
