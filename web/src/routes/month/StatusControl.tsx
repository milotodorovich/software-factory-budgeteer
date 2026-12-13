import { Undo2Icon } from 'lucide-react'
import type { BillStatus, Line } from '@/api/months'
import { Button } from '@/components/ui/button'
import { nextStatus, prevStatus } from '@/lib/month'
import { cn } from '@/lib/utils'
import { STATUS, StatusBadge } from './StatusBadge'

/**
 * A line's bill status during a pay run. The primary button shows the current
 * status in its colour token and advances it one step (due -> submitted ->
 * paid); its accessible name names that next step. A paid line shows the badge
 * only. A submitted or paid line also gets a "Step back" icon button to correct
 * a mistake. `onChange` receives the new status; the caller does the update.
 */
export function StatusControl({
  line,
  onChange,
}: {
  line: Line
  onChange: (status: BillStatus) => void
}) {
  const next = nextStatus(line.status)
  const prev = prevStatus(line.status)
  const { label, className, hover } = STATUS[line.status]

  return (
    <span className="flex items-center justify-end gap-1">
      {prev && (
        <Button
          variant="ghost"
          size="icon-sm"
          aria-label={`Step ${line.name} back to ${prev}`}
          title={`Step back to ${prev}`}
          onClick={() => onChange(prev)}
          className="text-muted-foreground"
        >
          <Undo2Icon aria-hidden="true" />
        </Button>
      )}
      {next ? (
        <Button
          size="sm"
          data-status={line.status}
          aria-label={`Mark ${line.name} ${next}`}
          title={`Mark ${next}`}
          onClick={() => onChange(next)}
          className={cn('min-w-24', className, hover)}
        >
          {label}
        </Button>
      ) : (
        // Paid is the last step: nothing to advance, so a badge rather than a button.
        <StatusBadge status={line.status} className="h-7 min-w-24" />
      )}
    </span>
  )
}
