(ns budgeteer.domain.history-test
  "Unit tests for budgeteer.domain.history (pure, no database)."
  (:require [budgeteer.domain.history :as history]
            [budgeteer.domain.month :as month]
            [clojure.test :refer [deftest is testing]]))

(def zero {:billsCents 0 :countedCents 0 :incomeCents 0 :leftoverCents 0})

(defn- line-row
  "A budget_lines row (snake_case, 0/1 booleans)."
  [overrides]
  (merge {:id 1 :budget_month_id 1 :bill_id 1 :name "Rent" :amount_cents 1000 :due_day 1
          :half "first" :pay_link nil :counts_toward_leftover 1 :status "due"}
         overrides))

(defn- income-row [overrides]
  (merge {:id 1 :budget_month_id 1 :half "first" :amount_cents 0 :label nil} overrides))

(def months
  ;; deliberately not in order
  [{:id 1 :month "2026-11"} {:id 3 :month "2027-01"} {:id 2 :month "2026-12"} {:id 4 :month "2026-02"}])

(def line-rows
  [;; 2026-11: a plain month
   (line-row {:id 1 :budget_month_id 1 :amount_cents 150000})
   (line-row {:id 2 :budget_month_id 1 :bill_id 2 :name "Phone" :amount_cents 6000 :due_day 20 :half "second"})
   ;; 2026-12: a line moved to the other half, a not-counted line, a one-off, a negative leftover
   (line-row {:id 3 :budget_month_id 2 :amount_cents 150000})
   (line-row {:id 4 :budget_month_id 2 :bill_id 2 :name "Phone" :amount_cents 7500 :due_day 20 :half "first"})
   (line-row {:id 5 :budget_month_id 2 :bill_id 3 :name "Savings" :amount_cents 20000 :due_day 6
              :counts_toward_leftover 0})
   (line-row {:id 6 :budget_month_id 2 :bill_id nil :name "Gift" :amount_cents 2500 :due_day 18 :half "second"})
   ;; 2027-01: lines only in the second half
   (line-row {:id 7 :budget_month_id 3 :bill_id 2 :name "Phone" :amount_cents 7500 :due_day 20 :half "second"})])
;; 2026-02 (id 4) has no lines and no income

(def income-rows
  [(income-row {:id 1 :budget_month_id 1 :half "first" :amount_cents 250000})
   (income-row {:id 2 :budget_month_id 1 :half "second" :amount_cents 250000})
   (income-row {:id 3 :budget_month_id 2 :half "first" :amount_cents 100000})
   (income-row {:id 4 :budget_month_id 2 :half "first" :amount_cents 50000 :label "Bonus"})
   (income-row {:id 5 :budget_month_id 3 :half "first" :amount_cents 1000})])

(deftest summaries-are-newest-first
  (is (= ["2027-01" "2026-12" "2026-11" "2026-02"]
         (map :month (history/month-summaries months line-rows income-rows)))))

(deftest summary-figures
  (let [by-month (into {} (map (juxt :month identity))
                       (history/month-summaries months line-rows income-rows))]
    (testing "plain month"
      (is (= {:month  "2026-11"
              :halves {:first  {:billsCents 150000 :countedCents 150000 :incomeCents 250000 :leftoverCents 100000}
                       :second {:billsCents 6000 :countedCents 6000 :incomeCents 250000 :leftoverCents 244000}}
              :totals {:billsCents 156000 :countedCents 156000 :incomeCents 500000 :leftoverCents 344000}}
             (by-month "2026-11"))))
    (testing "moved line counts in its new half; not-counted line in bills only; one-off counted; negative leftover"
      (is (= {:month  "2026-12"
              :halves {:first  {:billsCents 177500 :countedCents 157500 :incomeCents 150000 :leftoverCents -7500}
                       :second {:billsCents 2500 :countedCents 2500 :incomeCents 0 :leftoverCents -2500}}
              :totals {:billsCents 180000 :countedCents 160000 :incomeCents 150000 :leftoverCents -10000}}
             (by-month "2026-12"))))
    (testing "a half with income but no lines, and a half with lines but no income"
      (is (= {:billsCents 0 :countedCents 0 :incomeCents 1000 :leftoverCents 1000}
             (get-in (by-month "2027-01") [:halves :first])))
      (is (= {:billsCents 7500 :countedCents 7500 :incomeCents 0 :leftoverCents -7500}
             (get-in (by-month "2027-01") [:halves :second]))))
    (testing "a month with no lines and no income is all zero"
      (is (= {:month "2026-02" :halves {:first zero :second zero} :totals zero}
             (by-month "2026-02"))))))

(deftest summary-equals-the-month-body-totals
  (doseq [{:keys [id month]} months]
    (let [lines  (map month/row->line (filter #(= id (:budget_month_id %)) line-rows))
          income (map month/row->income (filter #(= id (:budget_month_id %)) income-rows))
          body   (month/month-body month lines income)]
      (is (= {:month  month
              :halves {:first  (get-in body [:halves :first :totals])
                       :second (get-in body [:halves :second :totals])}
              :totals (:totals body)}
             (history/month-summary month lines income))
          month))))

(deftest no-months-no-summaries
  (is (= [] (history/month-summaries [] [] []))))

;; --- bill history ------------------------------------------------------------

(deftest entry-is-the-line's-own-values
  (is (= {:month "2026-12" :lineId 4 :amountCents 7500 :half "first" :dueDay 20 :status "submitted"}
         (history/bill-history-entry
          (assoc (line-row {:id 4 :bill_id 2 :name "Phone" :amount_cents 7500 :due_day 20
                            :half "first" :status "submitted"})
                 :month "2026-12")))))

(deftest bill-history-order-and-one-offs
  (let [rows [(assoc (line-row {:id 2 :bill_id 2}) :month "2026-11")
              (assoc (line-row {:id 9 :bill_id 2}) :month "2027-01")
              (assoc (line-row {:id 5 :bill_id nil}) :month "2026-12")
              (assoc (line-row {:id 4 :bill_id 2}) :month "2026-12")]]
    (is (= [["2027-01" 9] ["2026-12" 4] ["2026-11" 2]]
           (map (juxt :month :lineId) (history/bill-history rows))))
    (is (= [] (history/bill-history [])))))
