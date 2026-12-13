import { useRef, useState } from 'react'
import { PencilIcon } from 'lucide-react'
import type { Half } from '@/api/bills'
import type { HalfBody, Line } from '@/api/months'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card } from '@/components/ui/card'
import { formatCents, ordinal } from '@/lib/format'
import { halfProgress, progressLabel } from '@/lib/month'
import { cn } from '@/lib/utils'
import { IncomeEditor } from './IncomeEditor'
import { LineAmountEditor } from './LineAmountEditor'
import { StatusControl } from './StatusControl'
import { TotalsBlock } from './TotalsBlock'
import { useUpdateLine } from './useMonth'

export const HALVES: { half: Half; title: string; paidFrom: string }[] = [
  { half: 'first', title: 'First half', paidFrom: 'Paid from the paycheck on the 30th, worked on the 1st' },
  { half: 'second', title: 'Second half', paidFrom: 'Paid from the paycheck on the 15th, worked on the 16th' },
]

/** The id of a half's section, the target of "Go to current pay run". */
export const halfSectionId = (half: Half) => `${half}-half`

function LineRow({ ym, line }: { ym: string; line: Line }) {
  const notCounted = !line.countsTowardLeftover
  const status = useUpdateLine(ym, line.id)
  const [editing, setEditing] = useState(false)
  const editButton = useRef<HTMLButtonElement>(null)
  const openEditor = () => setEditing(true)
  const closeEditor = () => {
    setEditing(false)
    // Put focus back where the owner started, once the button is back.
    requestAnimationFrame(() => editButton.current?.focus())
  }
  return (
    // Mobile: two rows on a fixed 3-column grid (day | name | amount, then
    // Pay/– under the name and the badge right-aligned under the amount).
    // From sm: one row of five fixed columns.
    <li
      data-not-counted={notCounted || undefined}
      className={cn(
        'grid grid-cols-[3.5rem_1fr_auto] items-center gap-x-4 gap-y-1 px-4 py-2 sm:grid-cols-[3.5rem_1fr_auto_3rem_8.5rem]',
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
      <span className="col-start-3 row-start-1 flex items-center justify-end gap-1">
        <Button
          ref={editButton}
          variant="ghost"
          size="icon-xs"
          aria-label={`Edit amount for ${line.name}`}
          title="Edit this month’s amount"
          aria-expanded={editing}
          onClick={openEditor}
          className="text-muted-foreground"
        >
          <PencilIcon aria-hidden="true" />
        </Button>
        {/* Clicking the amount also opens the editor; keyboard users have the pencil button. */}
        <span
          data-slot="amount"
          onClick={openEditor}
          title="Click to edit this month’s amount"
          className="cursor-pointer text-right font-medium tabular-nums hover:underline hover:underline-offset-4"
        >
          {formatCents(line.amountCents)}
        </span>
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
        <StatusControl line={line} onChange={(next) => status.mutate({ status: next })} />
      </span>
      {editing && (
        <div className="col-span-full py-1 sm:col-start-2">
          <LineAmountEditor ym={ym} line={line} onDone={closeEditor} />
        </div>
      )}
      {status.isError && (
        <p role="alert" className="col-span-full text-sm text-destructive sm:col-start-2">
          Could not update {line.name}: {status.error.message}
        </p>
      )}
    </li>
  )
}

/**
 * One half of a budget month: a header with its pay-run progress and leftover,
 * its lines (each with its status control and month-only amount), its income
 * entries and its totals. `current` highlights the half whose pay run is now.
 */
export function HalfSection({
  ym,
  half,
  title,
  paidFrom,
  body,
  current = false,
}: {
  ym: string
  half: Half
  title: string
  paidFrom: string
  body: HalfBody
  current?: boolean
}) {
  const headingId = `month-${half}-half`
  const progress = halfProgress(body.lines)
  const leftover = body.totals.leftoverCents
  return (
    <section
      id={halfSectionId(half)}
      aria-labelledby={headingId}
      data-current={current || undefined}
      tabIndex={-1}
      className={cn(
        'scroll-mt-4 space-y-2 rounded-xl outline-none',
        current && 'border-l-4 border-primary pl-3 sm:pl-4',
      )}
    >
      <div className="flex flex-wrap items-end justify-between gap-x-4 gap-y-1">
        <div>
          <div className="flex flex-wrap items-center gap-2">
            <h2 id={headingId} className="text-base font-semibold">
              {title}
            </h2>
            {current && <Badge>Current pay run</Badge>}
          </div>
          <p className="text-sm text-muted-foreground">{paidFrom}</p>
        </div>
        <div className="flex items-baseline gap-4 text-sm">
          {progress.total > 0 && (
            <p data-testid={`${title} progress`} className="text-muted-foreground">
              {progressLabel(progress)}
            </p>
          )}
          <p>
            <span className="text-muted-foreground">Leftover </span>
            <span
              data-testid={`${title} header leftover`}
              data-negative={leftover < 0 || undefined}
              className={cn('font-semibold tabular-nums', leftover < 0 && 'text-destructive')}
            >
              {formatCents(leftover)}
            </span>
          </p>
        </div>
      </div>
      <Card className="gap-0 py-0">
        {body.lines.length === 0 ? (
          <p className="px-4 py-3 text-sm text-muted-foreground">No bills in this half.</p>
        ) : (
          <ul aria-label={`${title} bills`} className="divide-y">
            {body.lines.map((line) => (
              <LineRow key={line.id} ym={ym} line={line} />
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
