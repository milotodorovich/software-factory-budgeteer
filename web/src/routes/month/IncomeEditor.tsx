import { useId, useState } from 'react'
import { PlusIcon } from 'lucide-react'
import type { Half } from '@/api/bills'
import type { IncomeEntry } from '@/api/months'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { centsToDollarInput, formatCents, parseDollarsToCents } from '@/lib/format'
import { useDeleteIncome, useSaveIncome } from './useMonth'

/** What is being edited in this half: nothing, a new entry, or entry `id`. */
type Editing = null | 'new' | number

function entryName(entry: IncomeEntry) {
  return entry.label ?? 'Income'
}

function IncomeForm({
  ym,
  half,
  entry,
  onDone,
}: {
  ym: string
  half: Half
  entry?: IncomeEntry
  onDone: () => void
}) {
  const [amount, setAmount] = useState(entry ? centsToDollarInput(entry.amountCents) : '')
  const [label, setLabel] = useState(entry?.label ?? '')
  const [touched, setTouched] = useState(entry !== undefined)
  const save = useSaveIncome(ym)
  const id = useId()

  const cents = parseDollarsToCents(amount)
  const invalid = cents === null
  const showError = invalid && (touched || amount !== '')

  function submit(event: React.FormEvent) {
    event.preventDefault()
    setTouched(true)
    if (cents === null) return
    save.mutate(
      { id: entry?.id, input: { half, amountCents: cents, label: label.trim() === '' ? null : label.trim() } },
      { onSuccess: onDone },
    )
  }

  return (
    <form
      onSubmit={submit}
      onKeyDown={(e) => {
        if (e.key === 'Escape') onDone()
      }}
      aria-label={entry ? `Edit income ${entryName(entry)}` : 'New income'}
      className="flex flex-wrap items-start gap-3 px-4 py-3"
    >
      <div className="grid w-36 gap-1">
        <Label htmlFor={`${id}-amount`}>Amount</Label>
        <Input
          id={`${id}-amount`}
          inputMode="decimal"
          value={amount}
          autoFocus
          onChange={(e) => setAmount(e.target.value)}
          onBlur={() => setTouched(true)}
          aria-invalid={showError || undefined}
          aria-describedby={showError ? `${id}-amount-error` : undefined}
          placeholder="0.00"
        />
        {showError && (
          <p id={`${id}-amount-error`} className="text-xs text-destructive">
            Enter an amount like 1234.56
          </p>
        )}
      </div>
      <div className="grid min-w-40 flex-1 gap-1">
        <Label htmlFor={`${id}-label`}>Label</Label>
        <Input
          id={`${id}-label`}
          value={label}
          onChange={(e) => setLabel(e.target.value)}
          placeholder="Income"
        />
      </div>
      <div className="flex gap-2 pt-5">
        <Button type="submit" size="sm" disabled={invalid || save.isPending}>
          Save
        </Button>
        <Button type="button" variant="ghost" size="sm" onClick={onDone}>
          Cancel
        </Button>
      </div>
      {save.isError && (
        <p role="alert" className="w-full text-sm text-destructive">
          Could not save the income: {save.error.message}
        </p>
      )}
    </form>
  )
}

function IncomeRow({ ym, entry, onEdit }: { ym: string; entry: IncomeEntry; onEdit: () => void }) {
  const remove = useDeleteIncome(ym)
  const name = entryName(entry)
  return (
    <li className="flex flex-wrap items-center gap-x-4 gap-y-1 px-4 py-2">
      <span className="min-w-0 flex-1">{name}</span>
      <span className="font-medium tabular-nums">{formatCents(entry.amountCents)}</span>
      <div className="flex gap-1">
        <Button variant="ghost" size="sm" onClick={onEdit} aria-label={`Edit income ${name}`}>
          Edit
        </Button>
        <Button
          variant="ghost"
          size="sm"
          disabled={remove.isPending}
          onClick={() => remove.mutate(entry.id)}
          aria-label={`Remove income ${name}`}
        >
          Remove
        </Button>
      </div>
      {remove.isError && (
        <p role="alert" className="w-full text-sm text-destructive">
          Could not remove {name}: {remove.error.message}
        </p>
      )}
    </li>
  )
}

/** A half's income entries, each editable inline, plus Add income. */
export function IncomeEditor({
  ym,
  half,
  income,
  title,
}: {
  ym: string
  half: Half
  income: IncomeEntry[]
  title: string
}) {
  const [editing, setEditing] = useState<Editing>(null)
  const done = () => setEditing(null)

  return (
    <div className="space-y-1">
      <div className="flex items-center justify-between px-4">
        <h3 className="text-sm font-semibold">Income</h3>
        {editing !== 'new' && (
          <Button variant="outline" size="sm" onClick={() => setEditing('new')} aria-label={`Add income to the ${title.toLowerCase()}`}>
            <PlusIcon aria-hidden="true" />
            Add income
          </Button>
        )}
      </div>
      <ul aria-label={`${title} income`} className="divide-y">
        {income.map((entry) =>
          editing === entry.id ? (
            <li key={entry.id}>
              <IncomeForm ym={ym} half={half} entry={entry} onDone={done} />
            </li>
          ) : (
            <IncomeRow key={entry.id} ym={ym} entry={entry} onEdit={() => setEditing(entry.id)} />
          ),
        )}
        {editing === 'new' && (
          <li>
            <IncomeForm ym={ym} half={half} onDone={done} />
          </li>
        )}
      </ul>
      {income.length === 0 && editing !== 'new' && (
        <p className="px-4 py-2 text-sm text-muted-foreground">No income in this half yet.</p>
      )}
    </div>
  )
}
