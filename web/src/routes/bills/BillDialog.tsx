import { useId, useState, type FormEvent, type ReactNode } from 'react'
import type { Bill, BillKind, Half } from '@/api/bills'
import { Button } from '@/components/ui/button'
import { Checkbox } from '@/components/ui/checkbox'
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
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import { MONTH_NAMES } from '@/lib/format'
import {
  billToForm,
  defaultHalf,
  emptyBillForm,
  parseDueDay,
  validateBillForm,
  type BillFormErrors,
  type BillFormField,
  type BillFormValues,
} from './billForm'
import { useSaveBill } from './useBills'

type BillDialogProps = {
  open: boolean
  onOpenChange: (open: boolean) => void
  /** The bill to edit; omit to add a new one. */
  bill?: Bill
}

/** Add or edit a bill. The form is mounted fresh each time the dialog opens. */
export function BillDialog({ open, onOpenChange, bill }: BillDialogProps) {
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="sm:max-w-md">
        <DialogHeader>
          <DialogTitle>{bill ? 'Edit bill' : 'Add bill'}</DialogTitle>
          <DialogDescription>
            {bill
              ? 'Changes apply to budget months created from now on.'
              : 'A recurring bill is copied into every new budget month.'}
          </DialogDescription>
        </DialogHeader>
        <BillForm bill={bill} onSaved={() => onOpenChange(false)} />
      </DialogContent>
    </Dialog>
  )
}

/** A labelled form field with an optional hint and an error shown under it. */
export function Field({
  id,
  label,
  error,
  hint,
  children,
}: {
  id: string
  label: string
  error?: string
  hint?: string
  children: ReactNode
}) {
  return (
    // min-w-0 lets a grid cell shrink below its content (a long select value
    // would otherwise push past the dialog); content-start keeps the label at
    // the top when the neighbouring field grows an error line.
    <div className="grid min-w-0 content-start gap-1.5">
      <Label htmlFor={id}>{label}</Label>
      {children}
      {hint && !error && (
        <p id={`${id}-hint`} className="text-xs text-muted-foreground">
          {hint}
        </p>
      )}
      {error && (
        <p id={`${id}-error`} className="text-xs text-destructive">
          {error}
        </p>
      )}
    </div>
  )
}

function BillForm({ bill, onSaved }: { bill?: Bill; onSaved: () => void }) {
  const isEdit = bill !== undefined
  const [values, setValues] = useState<BillFormValues>(() => (bill ? billToForm(bill) : emptyBillForm))
  const [errors, setErrors] = useState<BillFormErrors>({})
  // On add, half follows the due day until the owner picks a half by hand.
  // On edit, half never follows the due day.
  const [halfChosen, setHalfChosen] = useState(isEdit)
  const save = useSaveBill()
  const uid = useId()
  const id = (field: BillFormField) => `${uid}-${field}`

  function set<K extends BillFormField>(field: K, value: BillFormValues[K]) {
    setValues((v) => ({ ...v, [field]: value }))
    setErrors((e) => (e[field] ? { ...e, [field]: undefined } : e))
  }

  function onDueDayChange(text: string) {
    set('dueDay', text)
    const day = parseDueDay(text)
    if (!halfChosen && day !== null) set('half', defaultHalf(day))
  }

  function invalidProps(field: BillFormField) {
    return errors[field]
      ? { 'aria-invalid': true as const, 'aria-describedby': `${id(field)}-error` }
      : {}
  }

  function onSubmit(event: FormEvent) {
    event.preventDefault()
    const result = validateBillForm(values)
    if (!result.ok) {
      setErrors(result.errors)
      return
    }
    setErrors({})
    save.mutate({ id: bill?.id, input: result.input }, { onSuccess: onSaved })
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

      <div className="grid grid-cols-2 items-start gap-4">
        <Field id={id('kind')} label="Kind">
          <Select value={values.kind} onValueChange={(v) => set('kind', v as BillKind)}>
            <SelectTrigger id={id('kind')} className="w-full">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value="monthly">Monthly</SelectItem>
              <SelectItem value="annual">Annual</SelectItem>
              <SelectItem value="installment">Installment</SelectItem>
            </SelectContent>
          </Select>
        </Field>

        {values.kind === 'annual' && (
          <Field id={id('dueMonth')} label="Due month" error={errors.dueMonth}>
            <Select value={values.dueMonth} onValueChange={(v) => set('dueMonth', v)}>
              <SelectTrigger id={id('dueMonth')} className="w-full" {...invalidProps('dueMonth')}>
                <SelectValue placeholder="Choose a month" />
              </SelectTrigger>
              <SelectContent>
                {MONTH_NAMES.map((month, i) => (
                  <SelectItem key={month} value={String(i + 1)}>
                    {month}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          </Field>
        )}
      </div>

      {values.kind === 'installment' && (
        <div className="grid grid-cols-2 items-start gap-4">
          <Field id={id('remainingBalance')} label="Remaining balance ($)" error={errors.remainingBalance}>
            <Input
              id={id('remainingBalance')}
              value={values.remainingBalance}
              onChange={(e) => set('remainingBalance', e.target.value)}
              inputMode="decimal"
              placeholder="0.00"
              autoComplete="off"
              {...invalidProps('remainingBalance')}
            />
          </Field>

          <Field id={id('endDate')} label="End date" error={errors.endDate}>
            <Input
              id={id('endDate')}
              type="date"
              value={values.endDate}
              onChange={(e) => set('endDate', e.target.value)}
              {...invalidProps('endDate')}
            />
          </Field>
        </div>
      )}

      <div className="grid grid-cols-2 items-start gap-4">
        <Field id={id('dueDay')} label="Due day" error={errors.dueDay}>
          <Input
            id={id('dueDay')}
            value={values.dueDay}
            onChange={(e) => onDueDayChange(e.target.value)}
            inputMode="numeric"
            placeholder="1–31"
            autoComplete="off"
            {...invalidProps('dueDay')}
          />
        </Field>

        <Field id={id('half')} label="Half">
          <Select
            value={values.half}
            onValueChange={(v) => {
              setHalfChosen(true)
              set('half', v as Half)
            }}
          >
            <SelectTrigger id={id('half')} className="w-full">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value="first">First half</SelectItem>
              <SelectItem value="second">Second half</SelectItem>
            </SelectContent>
          </Select>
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

      <div className="flex items-start gap-2">
        <Checkbox
          id={id('countsTowardLeftover')}
          checked={values.countsTowardLeftover}
          onCheckedChange={(checked) => set('countsTowardLeftover', checked === true)}
          aria-describedby={`${id('countsTowardLeftover')}-hint`}
        />
        <div className="grid gap-1">
          <Label htmlFor={id('countsTowardLeftover')}>Counts toward leftover</Label>
          <p id={`${id('countsTowardLeftover')}-hint`} className="text-xs text-muted-foreground">
            Untick for a bill paid from somewhere else; it is listed for reference only.
          </p>
        </div>
      </div>

      {save.isError && (
        <p role="alert" className="rounded-lg bg-destructive/10 px-3 py-2 text-sm text-destructive">
          {save.error.message}
        </p>
      )}

      <DialogFooter>
        <DialogClose asChild>
          <Button type="button" variant="outline">
            Cancel
          </Button>
        </DialogClose>
        <Button type="submit" disabled={save.isPending}>
          {save.isPending ? 'Saving…' : isEdit ? 'Save changes' : 'Save bill'}
        </Button>
      </DialogFooter>
    </form>
  )
}
