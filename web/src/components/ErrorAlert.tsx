import { Button } from '@/components/ui/button'

/** A failed load or save: the message, a detail line and a "Try again" button (the Month screen's pattern). */
export function ErrorAlert({ message, detail, onRetry, retrying }: {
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
