import type { BillStatus } from '@/api/months'
import { Badge } from '@/components/ui/badge'
import { cn } from '@/lib/utils'

/**
 * Each bill status's label and colour token (bg-status-due, -submitted, -paid).
 * `hover` is for the interactive status button (StatusControl).
 */
export const STATUS: Record<BillStatus, { label: string; className: string; hover: string }> = {
  due: { label: 'Due', className: 'bg-status-due text-white', hover: 'hover:bg-status-due/85' },
  submitted: { label: 'Submitted', className: 'bg-status-submitted text-white', hover: 'hover:bg-status-submitted/85' },
  paid: { label: 'Paid', className: 'bg-status-paid text-white', hover: 'hover:bg-status-paid/85' },
}

/** A line's bill status in its colour token. Display only: not interactive. */
export function StatusBadge({ status, className: extra }: { status: BillStatus; className?: string }) {
  const { label, className } = STATUS[status]
  return (
    <Badge data-status={status} className={cn('min-w-20', className, extra)}>
      {label}
    </Badge>
  )
}
