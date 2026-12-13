(ns budgeteer.domain.loan
  "Pure rules for installment loans: the end date, which budget months an
  installment bill is copied into, and the bill's remaining balance as its
  lines are paid and stepped back.

  Money is integer cents throughout; nothing here uses floating point.

  The balance rules, in short:
    - marking a line paid (from due or submitted) applies
      min(line amount, balance) to the balance: that figure is the applied
      amount, stored on the line with the balance right after it;
    - stepping the line back from paid adds exactly its applied amount back;
    - paid -> paid and due <-> submitted change nothing.
  The balance can therefore never drop below zero, and pay / step back / pay
  leaves it where a single payment would."
  (:require [java-time.api :as jt]))

;; --- end date ------------------------------------------------------------------

(def ^:private iso-date-regex
  "Four-digit year, two-digit month, two-digit day. java-time's ISO parser also
  accepts signed years with more digits (+10000-01-01), so the shape is checked
  first."
  #"^\d{4}-\d{2}-\d{2}$")

(defn valid-date?
  "True when `s` is a real calendar date written YYYY-MM-DD: \"2027-02-28\" is,
  \"2027-02-30\" and \"2027-2-28\" are not. java-time parses with the ISO
  formatter, whose strict resolver refuses days a month does not have."
  [s]
  (boolean
   (and (string? s)
        (re-matches iso-date-regex s)
        (try (jt/local-date s) true
             (catch Exception _ false)))))

(defn end-ym
  "The budget month (YYYY-MM) of end date `end-date` (YYYY-MM-DD)."
  [end-date]
  (str (jt/year-month (jt/local-date end-date))))

(defn copied-through?
  "True when budget month `ym` is on or before the month of `end-date`: with an
  end date of 2027-03-10 the bill is copied into 2027-03 but not 2027-04."
  [ym end-date]
  (and (valid-date? end-date)
       (not (jt/after? (jt/year-month ym) (jt/year-month (jt/local-date end-date))))))

;; --- balance -------------------------------------------------------------------

(defn pay
  "Paying a line of `amount` cents against `balance` cents. The applied amount
  is capped at the balance, so the balance never goes below zero. Returns
    {:applied       min(amount, balance)
     :balance       the bill's new balance
     :balance-after the balance right after this payment (stored on the line)}."
  [balance amount]
  (let [applied (min amount balance)
        after   (- balance applied)]
    {:applied applied :balance after :balance-after after}))

(defn step-back
  "The bill's balance after stepping a line back from paid: `balance` plus the
  line's stored `applied` amount (nil counts as 0: nothing was applied)."
  [balance applied]
  (+ balance (or applied 0)))

(defn status-change
  "The balance effect of moving a line from `old-status` to `new-status`, where
  `balance` is the bill's balance now, `amount` the line's amount (after any
  amount change in the same request) and `applied` the amount stored on the line.
  Returns :no-change, or
    {:balance new bill balance :applied line's applied amount :balance-after line's balance after}
  where :applied and :balance-after are nil after a step back (they are cleared)."
  [old-status new-status balance amount applied]
  (let [was-paid? (= "paid" old-status)
        now-paid? (= "paid" new-status)]
    (cond
      (and (not was-paid?) now-paid?)
      (let [{:keys [applied balance balance-after]} (pay balance amount)]
        {:balance balance :applied applied :balance-after balance-after})

      (and was-paid? (some? new-status) (not now-paid?))
      {:balance (step-back balance applied) :applied nil :balance-after nil}

      :else :no-change)))

(defn amount-change-allowed?
  "False when a line that is paid now would stay paid while its amount changes
  (`new-status` nil keeps the current status; `new-amount` nil keeps the amount).
  The owner has to step the line back from paid first, so the applied amount is
  always the one taken off the balance."
  [old-status new-status old-amount new-amount]
  (not (and (= "paid" old-status)
            (contains? #{nil "paid"} new-status)
            (some? new-amount)
            (not= new-amount old-amount))))

;; --- the line's installment figures -------------------------------------------

(defn line-installment
  "The `installment` map of a line, or nil unless its source bill is an
  installment bill (`bill-kind` \"installment\"):
    paid line:     paymentCents = the stored applied amount, balanceAfterCents =
                   the balance stored on the line when it was paid;
    not-paid line: paymentCents = min(amountCents, the bill's balance now),
                   balanceAfterCents = balance now - paymentCents;
    capped = paymentCents < amountCents.
  A paid line with no stored applied amount (it was paid before its bill became
  an installment bill, so nothing was taken off the balance) is nil too."
  [{:keys [bill-kind bill-balance status amount applied balance-after]}]
  (when (= "installment" bill-kind)
    (if (= "paid" status)
      (when (some? applied)
        {:paymentCents      applied
         :balanceAfterCents (or balance-after 0)
         :capped            (< applied amount)})
      (let [{:keys [applied balance-after]} (pay (or bill-balance 0) amount)]
        {:paymentCents      applied
         :balanceAfterCents balance-after
         :capped            (< applied amount)}))))
