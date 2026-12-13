import { useId, useState, type FormEvent } from 'react'
import type { Half } from '@/api/bills'
import type { Line } from '@/api/months'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogClose,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Switch } from '@/components/ui/switch'
import { ordinal } from '@/lib/format'
import { lastDay, ymLabel } from '@/lib/month'
import { Field } from '../bills/BillDialog'
import {
  emptyOneOffForm,
  lineToOneOffForm,
  validateOneOffForm,
  type OneOffFormErrors,
  type OneOffFormField,
  type OneOffFormValues,
} from './oneOffForm'
import { useDeleteOneOff, useSaveOneOff } from './useMonth'

type OneOffDialogProps = {
  open: boolean
  onOpenChange: (open: boolean) => void
  ym: string
  /** The half the item belongs to: the section's half on add, the line's on edit. */
  half: Half
  /** The half's title, e.g. "First half". */
  halfTitle: string
  /** The one-off line to edit; omit to add a new item. */
  line?: Line
}

/** The day the API gives a one-off with no due day: the first day of its half. */
const defaultDueDay = (half: Half) => (half === 'first' ? 1 : 15)

/**
 * Add a one-off item to a half of budget month `ym`, or edit or remove one. The
 * form is mounted fresh each time the dialog opens. After a save or a removal
 * the month has been refetched, so the line, the totals and the leftover come
 * from the API; the web app does no money math.
 */
export function OneOffDialog({ open, onOpenChange, ym, half, halfTitle, line }: OneOffDialogProps) {
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="sm:max-w-md">
        <DialogHeader>
          <DialogTitle>{line ? 'Edit one-off item' : `Add item to ${halfTitle}`}</DialogTitle>
          <DialogDescription>
            For {ymLabel(ym)} only ({halfTitle.toLowerCase()}): a one-off item is never copied into another month.
          </DialogDescription>
        </DialogHeader>
        <OneOffForm ym={ym} half={half} line={line} onDone={() => onOpenChange(false)} />
      </DialogContent>
    </Dialog>
  )
}

function OneOffForm({ ym, half, line, onDone }: { ym: string; half: Half; line?: Line; onDone: () => void }) {
  const isEdit = line !== undefined
  const [values, setValues] = useState<OneOffFormValues>(() => (line ? lineToOneOffForm(line) : emptyOneOffForm))
  const [errors, setErrors] = useState<OneOffFormErrors>({})
  const [confirmingRemove, setConfirmingRemove] = useState(false)
  const save = useSaveOneOff(ym)
  const remove = useDeleteOneOff(ym)
  const uid = useId()
  const id = (field: OneOffFormField) => `${uid}-${field}`
  const busy = save.isPending || remove.isPending
  const apiError = save.error ?? remove.error

  function set<K extends OneOffFormField>(field: K, value: OneOffFormValues[K]) {
    setValues((v) => ({ ...v, [field]: value }))
    setErrors((e) => (e[field] ? { ...e, [field]: undefined } : e))
  }

  function invalidProps(field: OneOffFormField) {
    return errors[field] ? { 'aria-invalid': true as const, 'aria-describedby': `${id(field)}-error` } : {}
  }

  function onSubmit(event: FormEvent) {
    event.preventDefault()
    const result = validateOneOffForm(values, ym, half)
    if (!result.ok) {
      setErrors(result.errors)
      return
    }
    setErrors({})
    remove.reset()
    save.mutate({ id: line?.id, input: result.input }, { onSuccess: onDone })
  }

  function onRemove() {
    if (!line) return
    if (!confirmingRemove) {
      setConfirmingRemove(true)
      return
    }
    save.reset()
    remove.mutate(line.id, { onSuccess: onDone })
  }

  return (
    <form noValidate onSubmit={onSubmit} className="grid gap-4">
      <Field id={id('name')} label="Name" error={errors.name}>
        <Input
          id={id('name')}
          value={values.name}
          onChange={(e) => set('name', e.target.value)}
          autoComplete="off"
          {...invalidProps('name')}
        />
      </Field>

      <div className="grid grid-cols-2 items-start gap-4">
        <Field id={id('amount')} label="Amount ($)" error={errors.amount}>
          <Input
            id={id('amount')}
            value={values.amount}
            onChange={(e) => set('amount', e.target.value)}
            inputMode="decimal"
            placeholder="0.00"
            autoComplete="off"
            {...invalidProps('amount')}
          />
        </Field>

        <Field
          id={id('dueDay')}
          label="Due day (optional)"
          error={errors.dueDay}
          hint={`Empty means the ${ordinal(defaultDueDay(half))}.`}
        >
          <Input
            id={id('dueDay')}
            value={values.dueDay}
            onChange={(e) => set('dueDay', e.target.value)}
            inputMode="numeric"
            placeholder={`1–${lastDay(ym)}`}
            autoComplete="off"
            {...(errors.dueDay ? invalidProps('dueDay') : { 'aria-describedby': `${id('dueDay')}-hint` })}
          />
        </Field>
      </div>

      <Field id={id('payLink')} label="Pay link (optional)" error={errors.payLink}>
        <Input
          id={id('payLink')}
          value={values.payLink}
          onChange={(e) => set('payLink', e.target.value)}
          type="url"
          inputMode="url"
          placeholder="https://"
          autoComplete="off"
          {...invalidProps('payLink')}
        />
      </Field>

      <div className="flex items-start gap-3">
        <Switch
          id={id('countsTowardLeftover')}
          checked={values.countsTowardLeftover}
          onCheckedChange={(checked) => set('countsTowardLeftover', checked)}
          aria-describedby={`${id('countsTowardLeftover')}-hint`}
          className="mt-0.5"
        />
        <div className="grid gap-1">
          <Label htmlFor={id('countsTowardLeftover')}>Counts toward leftover</Label>
          <p id={`${id('countsTowardLeftover')}-hint`} className="text-xs text-muted-foreground">
            Turn off for an item paid from somewhere else; it is listed for reference only.
          </p>
        </div>
      </div>

      {apiError && (
        <p role="alert" className="rounded-lg bg-destructive/10 px-3 py-2 text-sm text-destructive">
          {remove.isError ? `Could not remove ${line?.name}: ` : 'Could not save the item: '}
          {apiError.message}
        </p>
      )}

      <DialogFooter className="sm:justify-between">
        {isEdit ? (
          <Button
            type="button"
            variant={confirmingRemove ? 'destructive' : 'outline'}
            disabled={busy}
            onClick={onRemove}
            aria-label={confirmingRemove ? `Confirm remove ${line.name}` : `Remove ${line.name}`}
          >
            {remove.isPending ? 'Removing…' : confirmingRemove ? 'Confirm remove' : 'Remove'}
          </Button>
        ) : (
          <span aria-hidden="true" />
        )}
        <div className="flex flex-col-reverse gap-2 sm:flex-row">
          <DialogClose asChild>
            <Button type="button" variant="outline">
              Cancel
            </Button>
          </DialogClose>
          <Button type="submit" disabled={busy}>
            {save.isPending ? 'Saving…' : isEdit ? 'Save changes' : 'Add item'}
          </Button>
        </div>
      </DialogFooter>
    </form>
  )
}
