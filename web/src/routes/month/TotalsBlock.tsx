import type { Totals } from '@/api/months'
import { formatCents } from '@/lib/format'
import { cn } from '@/lib/utils'

/**
 * The four totals, as the API computed them (the web app never does money math).
 * The leftover is the most prominent; a negative one uses the destructive colour.
 */
export function TotalsBlock({ totals, label }: { totals: Totals; label: string }) {
  const negative = totals.leftoverCents < 0
  return (
    // Mobile: the leftover sits left-aligned under the three totals. From sm:
    // one row with the leftover on the right.
    <div aria-label={label} role="group" className="grid gap-3 sm:flex sm:items-end sm:justify-between sm:gap-4">
      <dl className="grid grid-cols-3 gap-x-6 gap-y-1 text-sm">
        <Figure term="Bills total" cents={totals.billsCents} />
        <Figure term="Counted total" cents={totals.countedCents} />
        <Figure term="Income total" cents={totals.incomeCents} />
      </dl>
      <dl className="text-left sm:text-right">
        <dt className="text-sm font-medium text-muted-foreground">Leftover</dt>
        <dd
          data-testid={`${label} leftover`}
          data-negative={negative || undefined}
          className={cn('text-2xl font-semibold tabular-nums', negative && 'text-destructive')}
        >
          {formatCents(totals.leftoverCents)}
        </dd>
      </dl>
    </div>
  )
}

function Figure({ term, cents }: { term: string; cents: number }) {
  return (
    <div>
      <dt className="text-muted-foreground">{term}</dt>
      <dd className="font-medium tabular-nums">{formatCents(cents)}</dd>
    </div>
  )
}
