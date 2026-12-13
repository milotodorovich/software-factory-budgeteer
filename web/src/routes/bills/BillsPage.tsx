import { useState } from 'react'
import { ExternalLinkIcon, PlusIcon } from 'lucide-react'
import { Link } from 'react-router'
import type { Bill, Half } from '@/api/bills'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
import { Label } from '@/components/ui/label'
import { Switch } from '@/components/ui/switch'
import { formatCents, formatDate, formatDue } from '@/lib/format'
import { BillDialog } from './BillDialog'
import { useBills, useSetBillActive } from './useBills'

const HALVES: { half: Half; title: string; paidFrom: string }[] = [
  { half: 'first', title: 'First half', paidFrom: 'Paid from the paycheck on the 30th, worked on the 1st' },
  { half: 'second', title: 'Second half', paidFrom: 'Paid from the paycheck on the 15th, worked on the 16th' },
]

// `bill` is kept after closing so the title does not change during the close animation.
type DialogState = { open: boolean; bill?: Bill }

function hostOf(url: string): string {
  try {
    return new URL(url).hostname || url
  } catch {
    return url
  }
}

function BillRow({ bill, onEdit }: { bill: Bill; onEdit: (bill: Bill) => void }) {
  const setActive = useSetBillActive()
  const archived = !bill.active

  return (
    <li
      data-archived={archived || undefined}
      className={
        'flex flex-wrap items-center gap-x-4 gap-y-2 px-4 py-3' +
        (archived ? ' bg-muted/50 text-muted-foreground' : '')
      }
    >
      {/* Mobile: the name and details take the full width, with the amount and
          actions on the line below. From sm: one row, details shrinking first. */}
      <div data-slot="details" className="min-w-0 basis-full sm:basis-0 sm:flex-1">
        <div className="flex flex-wrap items-center gap-2">
          <span className="font-medium">{bill.name}</span>
          {bill.kind === 'installment' && <Badge variant="outline">Installment</Badge>}
          {!bill.countsTowardLeftover && <Badge variant="outline">Not in leftover</Badge>}
          {archived && <Badge variant="secondary">Archived</Badge>}
        </div>
        <div className="mt-0.5 flex flex-wrap items-center gap-x-3 text-sm text-muted-foreground">
          <span>Due {formatDue(bill)}</span>
          {bill.kind === 'installment' && bill.remainingBalanceCents !== null && bill.endDate !== null && (
            <span data-slot="loan">
              Balance {formatCents(bill.remainingBalanceCents)} · Ends {formatDate(bill.endDate)}
            </span>
          )}
          {bill.payLink && (
            <a
              href={bill.payLink}
              target="_blank"
              rel="noopener noreferrer"
              aria-label={`Pay ${bill.name} at ${hostOf(bill.payLink)} (opens in a new tab)`}
              className="inline-flex items-center gap-1 underline underline-offset-4 hover:text-foreground"
            >
              {hostOf(bill.payLink)}
              <ExternalLinkIcon className="size-3.5" aria-hidden="true" />
            </a>
          )}
        </div>
      </div>
      <span className="font-medium tabular-nums">{formatCents(bill.amountCents)}</span>
      <div data-slot="actions" className="ml-auto flex gap-1 sm:ml-0">
        <Button asChild variant="ghost" size="sm">
          <Link to={`/bills/${bill.id}/history`} aria-label={`History of ${bill.name}`}>
            History
          </Link>
        </Button>
        <Button variant="ghost" size="sm" onClick={() => onEdit(bill)} aria-label={`Edit ${bill.name}`}>
          Edit
        </Button>
        <Button
          variant="ghost"
          size="sm"
          disabled={setActive.isPending}
          onClick={() => setActive.mutate({ id: bill.id, active: archived })}
          aria-label={`${archived ? 'Unarchive' : 'Archive'} ${bill.name}`}
        >
          {archived ? 'Unarchive' : 'Archive'}
        </Button>
      </div>
      {setActive.isError && (
        <p role="alert" className="w-full text-sm text-destructive">
          Could not {archived ? 'unarchive' : 'archive'} {bill.name}: {setActive.error.message}
        </p>
      )}
    </li>
  )
}

function HalfSection({
  title,
  paidFrom,
  bills,
  onEdit,
}: {
  title: string
  paidFrom: string
  bills: Bill[]
  onEdit: (bill: Bill) => void
}) {
  const headingId = `bills-${title.replace(/\s+/g, '-').toLowerCase()}`
  return (
    <section aria-labelledby={headingId} className="space-y-2">
      <div>
        <h2 id={headingId} className="text-base font-semibold">
          {title}
        </h2>
        <p className="text-sm text-muted-foreground">{paidFrom}</p>
      </div>
      <Card className="py-0">
        <ul className="divide-y">
          {bills.map((bill) => (
            <BillRow key={bill.id} bill={bill} onEdit={onEdit} />
          ))}
        </ul>
      </Card>
    </section>
  )
}

export function BillsPage() {
  const [showArchived, setShowArchived] = useState(false)
  const [dialog, setDialog] = useState<DialogState>({ open: false })
  const { data: bills, isPending, isError, error, refetch, isFetching } = useBills(showArchived)

  const openAdd = () => setDialog({ open: true, bill: undefined })
  const openEdit = (bill: Bill) => setDialog({ open: true, bill })
  const hasBills = bills !== undefined && bills.length > 0

  let content
  if (isPending) {
    content = (
      <p role="status" className="text-muted-foreground">
        Loading bills…
      </p>
    )
  } else if (isError) {
    content = (
      <div role="alert" className="space-y-3">
        <p className="font-medium text-destructive">Could not load bills.</p>
        <p className="text-sm text-muted-foreground">{error.message}</p>
        <Button variant="outline" size="sm" onClick={() => refetch()} disabled={isFetching}>
          Try again
        </Button>
      </div>
    )
  } else if (!hasBills) {
    content = (
      <Card>
        <CardContent className="space-y-3 py-6 text-center">
          <p className="font-medium">No bills yet.</p>
          <p className="text-sm text-muted-foreground">
            Add the bills you pay every month or every year. Each new budget month is copied from them.
          </p>
          <Button onClick={openAdd}>
            <PlusIcon aria-hidden="true" />
            Add bill
          </Button>
        </CardContent>
      </Card>
    )
  } else {
    content = (
      <div className="space-y-8">
        {HALVES.map(({ half, title, paidFrom }) => {
          // The API returns bills in list order; keep it within each half.
          const inHalf = bills.filter((b) => b.half === half)
          return inHalf.length === 0 ? null : (
            <HalfSection key={half} title={title} paidFrom={paidFrom} bills={inHalf} onEdit={openEdit} />
          )
        })}
      </div>
    )
  }

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div>
          <h1 className="text-2xl font-semibold tracking-tight">Bills</h1>
          <p className="text-sm text-muted-foreground">The recurring bills every budget month is copied from.</p>
        </div>
        <div className="flex items-center gap-4">
          <div className="flex items-center gap-2">
            <Switch id="show-archived" checked={showArchived} onCheckedChange={setShowArchived} />
            <Label htmlFor="show-archived">Show archived</Label>
          </div>
          {hasBills && (
            <Button onClick={openAdd}>
              <PlusIcon aria-hidden="true" />
              Add bill
            </Button>
          )}
        </div>
      </div>

      {content}

      <BillDialog
        open={dialog.open}
        bill={dialog.bill}
        onOpenChange={(open) => setDialog((d) => ({ ...d, open }))}
      />
    </div>
  )
}
