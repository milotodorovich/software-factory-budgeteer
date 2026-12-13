import { ArrowLeftIcon } from 'lucide-react'
import { Link, useParams } from 'react-router'
import type { BillHistory } from '@/api/bills'
import { ApiError } from '@/api/client'
import { ErrorAlert } from '@/components/ErrorAlert'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
import { formatCents, ordinal } from '@/lib/format'
import { ymLabel } from '@/lib/month'
import { HALVES } from '../month/HalfSection'
import { StatusBadge } from '../month/StatusBadge'
import { NotFoundPage } from '../not-found/NotFoundPage'
import { useBillHistory } from './useBillHistory'

const halfTitle = (half: string) => HALVES.find((h) => h.half === half)?.title ?? half

function BackToBills() {
  return (
    <Button asChild variant="outline" size="sm">
      <Link to="/bills">
        <ArrowLeftIcon aria-hidden="true" />
        Bills
      </Link>
    </Button>
  )
}

function LinesTable({ history }: { history: BillHistory }) {
  const { bill, lines } = history
  if (lines.length === 0) {
    return (
      <Card>
        <CardContent className="py-6 text-center">
          <p className="font-medium">Not copied into any budget month yet.</p>
        </CardContent>
      </Card>
    )
  }
  return (
    <Card className="py-0">
      <div className="overflow-x-auto">
        <table className="w-full min-w-[32rem] border-collapse text-sm">
          <caption className="sr-only">{bill.name} in each budget month, newest first</caption>
          <thead className="bg-muted/50 text-muted-foreground">
            <tr>
              <th scope="col" className="px-3 py-2 text-left font-medium">Month</th>
              <th scope="col" className="px-3 py-2 text-left font-medium">Half</th>
              <th scope="col" className="px-3 py-2 text-left font-medium">Due day</th>
              <th scope="col" className="px-3 py-2 text-right font-medium">Amount</th>
              <th scope="col" className="px-3 py-2 text-left font-medium">Status</th>
            </tr>
          </thead>
          <tbody className="divide-y">
            {lines.map((line) => (
              <tr key={line.lineId} data-month={line.month}>
                <th scope="row" className="px-3 py-2 text-left font-medium whitespace-nowrap">
                  <Link to={`/months/${line.month}`} className="underline underline-offset-4">
                    {ymLabel(line.month)}
                  </Link>
                </th>
                <td className="px-3 py-2 whitespace-nowrap">{halfTitle(line.half)}</td>
                <td className="px-3 py-2 tabular-nums">{ordinal(line.dueDay)}</td>
                <td className="px-3 py-2 text-right font-medium tabular-nums">{formatCents(line.amountCents)}</td>
                <td className="px-3 py-2">
                  <StatusBadge status={line.status} />
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </Card>
  )
}

function BillHistoryContent({ id }: { id: number }) {
  const { data: history, isPending, isError, error, refetch, isFetching } = useBillHistory(id)

  if (isPending) {
    return (
      <p role="status" className="text-muted-foreground">
        Loading the bill's history…
      </p>
    )
  }
  if (isError && history === undefined) {
    return (
      <div className="space-y-4">
        <BackToBills />
        <ErrorAlert
          message="Could not load the bill's history."
          detail={error instanceof ApiError && error.status === null ? 'Check that the API is running.' : error.message}
          onRetry={() => refetch()}
          retrying={isFetching}
        />
      </div>
    )
  }
  if (history === null) {
    return (
      <div className="space-y-2 text-center">
        <p className="font-medium">Bill not found.</p>
        <Link to="/bills" className="text-sm underline underline-offset-4">
          Back to Bills
        </Link>
      </div>
    )
  }

  const { bill } = history
  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <div className="flex flex-wrap items-center gap-2">
            <h1 className="text-2xl font-semibold tracking-tight">{bill.name}</h1>
            {!bill.active && <Badge variant="secondary">Archived</Badge>}
          </div>
          <p className="text-sm text-muted-foreground">
            Default amount <span className="font-medium text-foreground tabular-nums">{formatCents(bill.amountCents)}</span>
            {' · '}Its amount and status in each budget month it was copied into.
          </p>
        </div>
        <BackToBills />
      </div>
      <LinesTable history={history} />
    </div>
  )
}

/** The per-bill history screen: `/bills/:id/history`. */
export function BillHistoryPage() {
  const { id } = useParams()
  if (id === undefined || !/^\d+$/.test(id)) return <NotFoundPage />
  return <BillHistoryContent key={id} id={Number(id)} />
}
