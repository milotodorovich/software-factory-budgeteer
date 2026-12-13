(ns budgeteer.domain.month
  "Pure rules for budget months: month (YYYY-MM) arithmetic, copying the active
  bills into a new month's lines, prefilling income from the most recent earlier
  month, the half and month totals with the leftover, the line order, and the
  mapping between database rows (snake_case, 0/1) and the API shape.

  Money is integer cents throughout; nothing here uses floating point.

  A line in the API shape:
    {:id 3 :billId 1 :name \"Rent\" :amountCents 150000 :dueDay 1 :half \"first\"
     :payLink nil :countsTowardLeftover true :status \"due\"}
  An income entry in the API shape:
    {:id 2 :half \"second\" :amountCents 250000 :label \"Paycheck\"}"
  (:require [budgeteer.domain.bill :as bill]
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
  bills always, active annual bills only in their due month. Archived bills and
  installment bills never are."
  [ym {:keys [active kind dueMonth]}]
  (and (true? active)
       (case kind
         "monthly" true
         "annual"  (= dueMonth (month-number ym))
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
  archived ones included or not), in line order."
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
  "Lines sort by due day, then name ignoring case, then id."
  [{:keys [dueDay name id]}]
  [dueDay (str/lower-case (or name "")) id])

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

(defn row->line [row]
  {:id                   (:id row)
   :billId               (:bill_id row)
   :name                 (:name row)
   :amountCents          (:amount_cents row)
   :dueDay               (:due_day row)
   :half                 (:half row)
   :payLink              (:pay_link row)
   :countsTowardLeftover (int->bool (:counts_toward_leftover row))
   :status               (:status row)})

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
