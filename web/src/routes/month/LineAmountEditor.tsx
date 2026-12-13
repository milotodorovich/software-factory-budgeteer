import { useId, useState } from 'react'
import type { Line } from '@/api/months'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { centsToDollarInput, parseDollarsToCents } from '@/lib/format'
import { useUpdateLine } from './useMonth'

/**
 * Inline form for a line's amount in this budget month only (credit cards vary
 * every month); the recurring bill's default amount never changes. Enter or
 * Save sends the amount (input parseDollarsToCents rejects shows an error and
 * sends nothing); Escape or Cancel closes without a request. On success
 * the month has already been refetched, so the line, the totals and the
 * leftover show the API's values when `onDone` closes the form.
 */
export function LineAmountEditor({ ym, line, onDone }: { ym: string; line: Line; onDone: () => void }) {
  const [amount, setAmount] = useState(centsToDollarInput(line.amountCents))
  const [touched, setTouched] = useState(false)
  const save = useUpdateLine(ym, line.id)
  const id = useId()

  const cents = parseDollarsToCents(amount)
  const invalid = cents === null
  const showError = invalid && (touched || amount !== '')

  function submit(event: React.FormEvent) {
    event.preventDefault()
    setTouched(true)
    if (cents === null) return
    if (cents === line.amountCents) return onDone()
    save.mutate({ amountCents: cents }, { onSuccess: onDone })
  }

  return (
    <form
      onSubmit={submit}
      onKeyDown={(e) => {
        if (e.key === 'Escape') {
          e.stopPropagation()
          onDone()
        }
      }}
      aria-label={`Edit amount for ${line.name}`}
      className="flex flex-wrap items-start gap-x-3 gap-y-1"
    >
      <div className="grid gap-1">
        <Label htmlFor={`${id}-amount`} className="text-xs text-muted-foreground">
          Amount this month
        </Label>
        <Input
          id={`${id}-amount`}
          inputMode="decimal"
          value={amount}
          autoFocus
          onFocus={(e) => e.target.select()}
          onChange={(e) => setAmount(e.target.value)}
          onBlur={() => setTouched(true)}
          aria-invalid={showError || undefined}
          aria-describedby={showError ? `${id}-amount-error` : `${id}-amount-hint`}
          className="h-8 w-32 tabular-nums"
          placeholder="0.00"
        />
        {showError ? (
          <p id={`${id}-amount-error`} className="text-xs text-destructive">
            Enter an amount like 1234.56
          </p>
        ) : (
          <p id={`${id}-amount-hint`} className="text-xs text-muted-foreground">
            The bill’s default amount stays the same.
          </p>
        )}
      </div>
      <div className="flex gap-2 pt-5">
        <Button type="submit" size="sm" disabled={save.isPending}>
          {save.isPending ? 'Saving…' : 'Save'}
        </Button>
        <Button type="button" variant="ghost" size="sm" onClick={onDone}>
          Cancel
        </Button>
      </div>
      {save.isError && (
        <p role="alert" className="w-full text-sm text-destructive">
          Could not save the amount for {line.name}: {save.error.message}
        </p>
      )}
    </form>
  )
}
