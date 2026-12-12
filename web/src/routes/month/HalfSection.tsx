import type { Half } from '@/api/bills'
import type { HalfBody, Line } from '@/api/months'
import { Badge } from '@/components/ui/badge'
import { Card } from '@/components/ui/card'
import { formatCents, ordinal } from '@/lib/format'
import { cn } from '@/lib/utils'
import { IncomeEditor } from './IncomeEditor'
import { StatusBadge } from './StatusBadge'
import { TotalsBlock } from './TotalsBlock'

export const HALVES: { half: Half; title: string; paidFrom: string }[] = [
  { half: 'first', title: 'First half', paidFrom: 'Paid from the paycheck on the 30th, worked on the 1st' },
  { half: 'second', title: 'Second half', paidFrom: 'Paid from the paycheck on the 15th, worked on the 16th' },
]

function LineRow({ line }: { line: Line }) {
  const notCounted = !line.countsTowardLeftover
  return (
    // Mobile: two rows on a fixed 3-column grid (day | name | amount, then
    // Pay/– under the name and the badge right-aligned under the amount).
    // From sm: one row of five fixed columns.
    <li
      data-not-counted={notCounted || undefined}
      className={cn(
        'grid grid-cols-[3.5rem_1fr_auto] items-center gap-x-4 gap-y-1 px-4 py-2 sm:grid-cols-[3.5rem_1fr_auto_3rem_6rem]',
        notCounted && 'text-muted-foreground',
      )}
    >
      <span className="col-start-1 row-start-1 text-sm tabular-nums">{ordinal(line.dueDay)}</span>
      <span className="col-start-2 row-start-1 flex min-w-0 flex-wrap items-center gap-2">
        <span className={cn('font-medium', notCounted && 'font-normal')}>{line.name}</span>
        {notCounted && (
          <Badge variant="outline" className="text-muted-foreground">
            Not counted
          </Badge>
        )}
      </span>
      <span className="col-start-3 row-start-1 text-right font-medium tabular-nums">
        {formatCents(line.amountCents)}
      </span>
      <span className="col-start-2 row-start-2 text-sm sm:col-start-4 sm:row-start-1">
        {line.payLink ? (
          <a
            href={line.payLink}
            target="_blank"
            rel="noopener noreferrer"
            aria-label={`Pay ${line.name} (opens in a new tab)`}
            className="underline underline-offset-4 hover:text-foreground"
          >
            Pay
          </a>
        ) : (
          <span aria-label="No pay link">–</span>
        )}
      </span>
      <span data-slot="status" className="col-start-3 row-start-2 justify-self-end sm:col-start-5 sm:row-start-1">
        <StatusBadge status={line.status} />
      </span>
    </li>
  )
}

/** One half of a budget month: its lines, its income entries and its totals. */
export function HalfSection({
  ym,
  half,
  title,
  paidFrom,
  body,
}: {
  ym: string
  half: Half
  title: string
  paidFrom: string
  body: HalfBody
}) {
  const headingId = `month-${half}-half`
  return (
    <section aria-labelledby={headingId} className="space-y-2">
      <div>
        <h2 id={headingId} className="text-base font-semibold">
          {title}
        </h2>
        <p className="text-sm text-muted-foreground">{paidFrom}</p>
      </div>
      <Card className="gap-0 py-0">
        {body.lines.length === 0 ? (
          <p className="px-4 py-3 text-sm text-muted-foreground">No bills in this half.</p>
        ) : (
          <ul aria-label={`${title} bills`} className="divide-y">
            {body.lines.map((line) => (
              <LineRow key={line.id} line={line} />
            ))}
          </ul>
        )}
        <div className="border-t py-3">
          <IncomeEditor ym={ym} half={half} income={body.income} title={title} />
        </div>
        <div className="border-t bg-muted/40 px-4 py-3">
          <TotalsBlock totals={body.totals} label={`${title} totals`} />
        </div>
      </Card>
    </section>
  )
}
