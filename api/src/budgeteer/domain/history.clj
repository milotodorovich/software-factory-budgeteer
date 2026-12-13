(ns budgeteer.domain.history
  "Pure functions for the history: a summary of every stored budget month (each
  half's totals and the month's), and a recurring bill's lines across the
  months it was copied into.

  No new money math lives here. A month's totals come from
  budgeteer.domain.month/month-body (which calls half-totals and month-totals),
  the very function GET /api/months/:ym uses, so the summary always equals what
  the Month screen shows."
  (:require [budgeteer.domain.month :as month]))

;; --- month summaries ---------------------------------------------------------

(defn month-summary
  "The summary of budget month `ym` from its lines and income entries (API
  shape): {:month ym :halves {:first Totals :second Totals} :totals Totals},
  taken from month/month-body so the figures equal GET /api/months/:ym's."
  [ym lines income]
  (let [body (month/month-body ym lines income)]
    {:month  ym
     :halves {:first  (get-in body [:halves :first :totals])
              :second (get-in body [:halves :second :totals])}
     :totals (:totals body)}))

(defn month-summaries
  "One summary per stored month, newest first (YYYY-MM sorts as text).
  `months` are budget_months rows ({:id :month}); `line-rows` and `income-rows`
  are every budget_lines and income_entries row (snake_case, with
  :budget_month_id), mapped to the API shape with month/row->line and
  month/row->income. A month with no lines and no income has all-zero totals."
  [months line-rows income-rows]
  (let [lines-by  (group-by :budget_month_id line-rows)
        income-by (group-by :budget_month_id income-rows)]
    (->> months
         (sort-by :month #(compare %2 %1))
         (mapv (fn [{:keys [id month]}]
                 (month-summary month
                                (map month/row->line (get lines-by id))
                                (map month/row->income (get income-by id))))))))

;; --- a bill's history --------------------------------------------------------

(defn bill-history-entry
  "A budget line row joined with its month (lines-by-bill) to a bill history
  entry. Every value is the line's own (this month's amount, its half even if
  moved, its current status), never the bill's."
  [row]
  {:month       (:month row)
   :lineId      (:id row)
   :amountCents (:amount_cents row)
   :half        (:half row)
   :dueDay      (:due_day row)
   :status      (:status row)})

(defn bill-history
  "The entries for a bill's lines (joined rows), newest month first, then by
  line id. One-off lines (no bill_id) are never part of a bill's history; any
  that slip in are dropped. Months the bill was not copied into have no row, so
  they are simply absent."
  [rows]
  (->> rows
       (filter (comp some? :bill_id))
       (sort (fn [a b]
               (let [by-month (compare (:month b) (:month a))]
                 (if (zero? by-month) (compare (:id a) (:id b)) by-month))))
       (mapv bill-history-entry)))
