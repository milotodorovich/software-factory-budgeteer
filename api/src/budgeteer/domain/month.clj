(ns budgeteer.domain.month
  "Pure rules for budget months: month (YYYY-MM) arithmetic, copying the active
  bills into a new month's lines, prefilling income from the most recent earlier
  month, the half and month totals with the leftover, the line order, and the
  mapping between database rows (snake_case, 0/1) and the API shape, and the
  month-only edits: one-off lines (no source bill, never copied) and their
  validation. Moving a line to the other half needs no rule beyond the half
  enum: totals simply follow each line's half.

  Money is integer cents throughout; nothing here uses floating point.

  A line in the API shape:
    {:id 3 :billId 1 :name \"Rent\" :amountCents 150000 :dueDay 1 :half \"first\"
     :payLink nil :countsTowardLeftover true :status \"due\" :installment nil}
  A line copied from an installment bill has installment figures instead of nil
  (see budgeteer.domain.loan/line-installment):
    {... :installment {:paymentCents 12000 :balanceAfterCents 408000 :capped false}}
  An income entry in the API shape:
    {:id 2 :half \"second\" :amountCents 250000 :label \"Paycheck\"}"
  (:require [budgeteer.domain.bill :as bill]
            [budgeteer.domain.loan :as loan]
            [clojure.string :as str]
            [java-time.api :as jt]))

;; --- month (YYYY-MM) ---------------------------------------------------------

(def ym-regex
  "A budget month: four-digit year, dash, two-digit month 01-12."
  #"^\d{4}-(0[1-9]|1[0-2])$")

(defn valid-ym?
  "True when `s` is a YYYY-MM string with month 01-12."
  [s]
  (and (string? s) (some? (re-matches ym-regex s))))

(defn- year-month [ym]
  (jt/year-month ym))

(defn next-ym
  "The calendar month after `ym`: \"2026-12\" -> \"2027-01\"."
  [ym]
  (str (jt/plus (year-month ym) (jt/months 1))))

(defn prev-ym
  "The calendar month before `ym`: \"2026-01\" -> \"2025-12\"."
  [ym]
  (str (jt/minus (year-month ym) (jt/months 1))))

(defn month-number
  "The month of `ym` as 1-12: \"2026-03\" -> 3."
  [ym]
  (jt/as (year-month ym) :month-of-year))

(defn last-day
  "The number of days in `ym`: 30 for \"2027-04\", 28 for \"2027-02\", 29 for
  \"2028-02\"."
  [ym]
  (let [ym* (year-month ym)]
    (-> (jt/local-date (jt/as ym* :year) (jt/as ym* :month-of-year) 1)
        (jt/adjust :last-day-of-month)
        (jt/as :day-of-month))))

;; --- copying bills into a new month ---------------------------------------------

(defn copied?
  "True when `bill` (API shape) is copied into budget month `ym`: active monthly
  bills always, active annual bills only in their due month, and active
  installment bills while `ym` is on or before the month of their end date
  (whatever their remaining balance). Archived bills never are."
  [ym {:keys [active kind dueMonth endDate]}]
  (and (true? active)
       (case kind
         "monthly"     true
         "annual"      (= dueMonth (month-number ym))
         "installment" (loan/copied-through? ym endDate)
         false)))

(defn bill->line
  "A bill's own copy for budget month `ym`, without an id: every field is taken
  from the bill as it is now, the due day is capped at the month's last day, the
  half is kept as stored (even if it disagrees with the due day), and the status
  starts at \"due\"."
  [ym b]
  {:billId               (:id b)
   :name                 (:name b)
   :amountCents          (:amountCents b)
   :dueDay               (min (:dueDay b) (last-day ym))
   :half                 (:half b)
   :payLink              (:payLink b)
   :countsTowardLeftover (:countsTowardLeftover b)
   :status               "due"})

(defn copy-bills
  "The lines a new budget month `ym` starts with, copied from `bills` (API shape,
  archived ones included or not), ordered by due day, name ignoring case, then
  bill id.

  This order is deliberately not line-sort-key (it has no amount): it only
  decides the order the new lines are inserted in, and so their ids. Ids only
  break full ties in line-sort-key (same due day, amount and lower-case name),
  and among such ties this order is already bill-id order, so the copy order
  never shows on screen. month-body re-sorts every response with sort-lines."
  [bills ym]
  (->> bills
       (filter #(copied? ym %))
       (map #(bill->line ym %))
       (sort-by (juxt :dueDay #(str/lower-case (:name %)) :billId))
       vec))

;; --- income prefill ----------------------------------------------------------------

(defn source-month
  "The month a new budget month `ym` prefills its income from: the greatest of
  `stored` (YYYY-MM strings) that is less than `ym`, or nil. Later months never
  count."
  [stored ym]
  (->> stored
       (filter #(neg? (compare % ym)))
       sort
       last))

(defn prefill-income
  "New income entries (no id) copied from the entries of the source month: each
  keeps its half, amount and label, in the source's id order."
  [entries]
  (->> entries
       (sort-by :id)
       (mapv #(select-keys % [:half :amountCents :label]))))

;; --- income input ----------------------------------------------------------------

(defn normalize-income
  "Cleans an income request body (already shape-checked by malli): the label is
  trimmed and a missing or blank label becomes nil."
  [input]
  (assoc input :label (bill/blank->nil (:label input))))

;; --- pay run: line status and month-only amount --------------------------------

(def statuses
  "A line's bill status, in pay-run order: due (red) -> submitted (orange) ->
  paid (green). The API lets any status be set from any other, so the owner can
  step back to correct a mistake; next-status and prev-status name the usual
  one-step moves."
  ["due" "submitted" "paid"])

(defn next-status
  "The status after `status`: \"due\" -> \"submitted\" -> \"paid\"; nil after
  \"paid\" (or for an unknown status)."
  [status]
  (case status
    "due"       "submitted"
    "submitted" "paid"
    nil))

(defn prev-status
  "The status before `status`: \"paid\" -> \"submitted\" -> \"due\"; nil before
  \"due\" (or for an unknown status)."
  [status]
  (case status
    "paid"      "submitted"
    "submitted" "due"
    nil))

(defn line-patch->row
  "A PATCH /api/months/:ym/lines/:id body (already checked by malli: an allowed
  :status and/or a non-negative integer :amountCents) to the parameters of
  update-line!. An absent field is nil, which keeps the stored value. Only the
  line's status and this month's amount can change; the source bill never does."
  [budget-month-id line-id patch]
  {:budget_month_id budget-month-id
   :id              line-id
   :status          (:status patch)
   :amount_cents    (:amountCents patch)})

;; --- month edits: one-off lines and moving a line -----------------------------

(defn one-off?
  "True for a one-off line (API shape): it has no source bill (billId nil), is
  never copied into another month, and can be edited or removed. A copied line
  (billId set) can't be removed, and only its status and amount change."
  [line]
  (nil? (:billId line)))

(defn default-due-day
  "The due day a one-off line gets when none is given: the first day of its half,
  1 for \"first\" and 15 for \"second\" (nil for an unknown half).
  budget_lines.due_day is NOT NULL, so an optional due day needs a default."
  [half]
  (case half
    "first"  1
    "second" 15
    nil))

(defn prepare-one-off
  "Cleans a one-off create or edit body (already shape-checked by malli) that
  carries the line's :half (on edit, the line's current half): the name and pay
  link are trimmed, a blank or missing pay link becomes nil, countsTowardLeftover
  defaults to true, and a missing or nil dueDay defaults to the half's first day
  (see default-due-day)."
  [input]
  (-> (select-keys input [:half :name :amountCents :dueDay :payLink :countsTowardLeftover])
      (update :name #(some-> % str/trim))
      (assoc :payLink (bill/blank->nil (:payLink input)))
      (update :countsTowardLeftover #(if (nil? %) true %))
      (update :dueDay #(if (nil? %) (default-due-day (:half input)) %))))

(defn validate-one-off
  "Checks a prepared one-off (see prepare-one-off) for budget month `ym`. Returns
  an error message that starts with the offending field's name, or nil when it is
  valid. The due day must exist in `ym` (31 is refused in a 30-day month, 29 in
  February of a non-leap year). Types are the malli schemas' job, but are
  re-checked here so the function stands alone."
  [ym {:keys [half name amountCents dueDay payLink countsTowardLeftover]}]
  (let [days (last-day ym)]
    (cond
      (not (contains? #{"first" "second"} half))
      "half: must be first or second"

      (str/blank? name)
      "name: must not be blank"

      (not (and (int? amountCents) (>= amountCents 0)))
      "amountCents: must be an integer of at least 0"

      (not (and (int? dueDay) (<= 1 dueDay days)))
      (str "dueDay: must be an integer from 1 to " days " (" ym " has " days " days)")

      (and (some? payLink) (not (bill/http-url? payLink)))
      "payLink: must be an http:// or https:// URL with a host"

      (not (boolean? countsTowardLeftover))
      "countsTowardLeftover: must be true or false"

      :else nil)))

(defn one-off->line
  "A prepared, valid one-off to a new line (API shape, no id): no source bill
  and status \"due\". Feed it to line->row to insert it."
  [one-off]
  {:billId               nil
   :name                 (:name one-off)
   :amountCents          (:amountCents one-off)
   :dueDay               (:dueDay one-off)
   :half                 (:half one-off)
   :payLink              (:payLink one-off)
   :countsTowardLeftover (:countsTowardLeftover one-off)
   :status               "due"})

;; --- totals --------------------------------------------------------------------------

(defn- sum [xs] (reduce + 0 xs))

(defn half-totals
  "The totals of one half, in integer cents:
    billsCents    every line's amount;
    countedCents  the amounts of lines that count toward leftover;
    incomeCents   every income entry's amount;
    leftoverCents incomeCents - countedCents (may be negative)."
  [lines income]
  (let [counted (sum (map :amountCents (filter :countsTowardLeftover lines)))
        incoming (sum (map :amountCents income))]
    {:billsCents    (sum (map :amountCents lines))
     :countedCents  counted
     :incomeCents   incoming
     :leftoverCents (- incoming counted)}))

(defn month-totals
  "The month's totals: the halves' totals summed field by field."
  [& half-totals]
  (apply merge-with + {:billsCents 0 :countedCents 0 :incomeCents 0 :leftoverCents 0}
         half-totals))

;; --- order ------------------------------------------------------------------------------

(defn line-sort-key
  "Lines sort by due day, then the line's own amount for this month with the
  largest first, then name ignoring case, then id. One-off lines use the same
  key, and editing a line's amount can move it among lines with the same due
  day. A missing amount counts as 0."
  [{:keys [dueDay amountCents name id]}]
  [dueDay (- (or amountCents 0)) (str/lower-case (or name "")) id])

(defn sort-lines [lines]
  (vec (sort-by line-sort-key lines)))

;; --- the month body -----------------------------------------------------------------------

(def halves ["first" "second"])

(defn month-body
  "The GET /api/months/:ym body from a month's lines and income entries (API
  shape): each half's sorted lines, its income by id and its totals, plus the
  month totals."
  [ym lines income]
  (let [half-body (fn [half]
                    (let [ls (sort-lines (filter #(= half (:half %)) lines))
                          is (vec (sort-by :id (filter #(= half (:half %)) income)))]
                      {:lines ls :income is :totals (half-totals ls is)}))
        first-half  (half-body "first")
        second-half (half-body "second")]
    {:month  ym
     :halves {:first first-half :second second-half}
     :totals (month-totals (:totals first-half) (:totals second-half))}))

;; --- row <-> API mapping -------------------------------------------------------------------

(defn- int->bool [n] (= 1 n))
(defn- bool->int [b] (if b 1 0))

(defn row->line
  "A budget_lines row to the API shape. Rows read through lines-by-month or
  get-line carry their source bill's kind and balance (bill_kind,
  bill_remaining_balance_cents, LEFT JOINed), from which :installment is built;
  rows without them (one-off lines, or rows not read through the join) get
  :installment nil."
  [row]
  {:id                   (:id row)
   :billId               (:bill_id row)
   :name                 (:name row)
   :amountCents          (:amount_cents row)
   :dueDay               (:due_day row)
   :half                 (:half row)
   :payLink              (:pay_link row)
   :countsTowardLeftover (int->bool (:counts_toward_leftover row))
   :status               (:status row)
   :installment          (loan/line-installment
                          {:bill-kind     (:bill_kind row)
                           :bill-balance  (:bill_remaining_balance_cents row)
                           :status        (:status row)
                           :amount        (:amount_cents row)
                           :applied       (:balance_applied_cents row)
                           :balance-after (:balance_after_cents row)})})

(defn line->row
  "A new line to the parameters of insert-line!."
  [budget-month-id line]
  {:budget_month_id        budget-month-id
   :bill_id                (:billId line)
   :name                   (:name line)
   :amount_cents           (:amountCents line)
   :due_day                (:dueDay line)
   :half                   (:half line)
   :pay_link               (:payLink line)
   :counts_toward_leftover (bool->int (:countsTowardLeftover line))
   :status                 (:status line)})

(defn row->income [row]
  {:id          (:id row)
   :half        (:half row)
   :amountCents (:amount_cents row)
   :label       (:label row)})

(defn income->row
  "An income entry to the parameters of insert-income! / update-income!."
  [budget-month-id entry]
  {:budget_month_id budget-month-id
   :half            (:half entry)
   :amount_cents    (:amountCents entry)
   :label           (:label entry)})
