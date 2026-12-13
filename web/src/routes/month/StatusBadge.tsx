import type { BillStatus } from '@/api/months'
import { Badge } from '@/components/ui/badge'
import { cn } from '@/lib/utils'

const STATUS: Record<BillStatus, { label: string; className: string }> = {
  due: { label: 'Due', className: 'bg-status-due text-white' },
  submitted: { label: 'Submitted', className: 'bg-status-submitted text-white' },
  paid: { label: 'Paid', className: 'bg-status-paid text-white' },
}

/** A line's bill status in its colour token. Display only: not interactive. */
export function StatusBadge({ status }: { status: BillStatus }) {
  const { label, className } = STATUS[status]
  return (
    <Badge data-status={status} className={cn('min-w-20', className)}>
      {label}
    </Badge>
  )
}
