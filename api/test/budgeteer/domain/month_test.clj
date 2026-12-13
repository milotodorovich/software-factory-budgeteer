(ns budgeteer.domain.month-test
  "Unit tests for budgeteer.domain.month (pure, no database)."
  (:require [budgeteer.domain.month :as month]
            [clojure.test :refer [deftest is testing]]))

(defn- bill [overrides]
  (merge {:id 1 :name "Rent" :amountCents 150000 :kind "monthly" :dueDay 1 :dueMonth nil
          :half "first" :payLink nil :countsTowardLeftover true :active true}
         overrides))

;; --- month arithmetic --------------------------------------------------------

(deftest ym-validation
  (doseq [ok ["2026-01" "2026-12" "1999-09" "2028-02"]]
    (is (month/valid-ym? ok) ok))
  (doseq [bad ["2026-13" "2026-00" "2026-1" "26-01" "2026/01" "2026-01-01" " 2026-01" "" nil 202601]]
    (is (not (month/valid-ym? bad)) (pr-str bad))))

(deftest prev-and-next-across-years
  (is (= "2027-01" (month/next-ym "2026-12")))
  (is (= "2026-12" (month/next-ym "2026-11")))
  (is (= "2025-12" (month/prev-ym "2026-01")))
  (is (= "2026-11" (month/prev-ym "2026-12"))))

(deftest month-number-and-last-day
  (is (= 3 (month/month-number "2026-03")))
  (is (= 12 (month/month-number "2026-12")))
  (is (= 30 (month/last-day "2027-04")))
  (is (= 31 (month/last-day "2027-01")))
  (is (= 28 (month/last-day "2027-02")))
  (is (= 29 (month/last-day "2028-02"))))

;; --- copy rules ----------------------------------------------------------------

(deftest monthly-active-is-copied-archived-is-not
  (let [lines (month/copy-bills [(bill {:id 1 :name "Rent"})
                                 (bill {:id 2 :name "Old gym" :active false})]
                                "2026-12")]
    (is (= [1] (map :billId lines)))))

(deftest annual-is-copied-in-its-month-only
  (let [bills [(bill {:id 1 :kind "annual" :dueMonth 3 :dueDay 15 :name "Insurance"})
               (bill {:id 2 :kind "annual" :dueMonth 3 :dueDay 15 :name "Archived annual" :active false})]]
    (is (= [1] (map :billId (month/copy-bills bills "2026-03"))))
    (is (= [] (month/copy-bills bills "2026-04")))
    (is (= [] (month/copy-bills bills "2026-02")))))

(defn- loan-bill [overrides]
  (bill (merge {:kind "installment" :name "Car loan" :amountCents 12000 :dueDay 31
                :remainingBalanceCents 420000 :endDate "2027-03-10"}
               overrides)))

(deftest installment-is-copied-through-its-end-month
  (let [active   (loan-bill {:id 1})
        archived (loan-bill {:id 2 :name "Old loan" :active false})]
    (testing "copied?"
      (is (month/copied? "2026-12" active) "before the end month")
      (is (month/copied? "2027-03" active) "in the end month")
      (is (not (month/copied? "2027-04" active)) "after the end month")
      (is (not (month/copied? "2027-03" archived)) "archived, never"))
    (testing "copy-bills"
      (is (= [1] (map :billId (month/copy-bills [active archived] "2027-01"))))
      (is (= [1] (map :billId (month/copy-bills [active archived] "2027-03"))))
      (is (= [] (month/copy-bills [active archived] "2027-04")))
      (is (= [] (month/copy-bills [archived] "2026-12"))))
    (testing "a balance of 0 does not by itself stop the copy"
      (is (= [1] (map :billId (month/copy-bills [(loan-bill {:id 1 :remainingBalanceCents 0})] "2027-02"))))))
  (testing "a December end date: copied in December, not in January"
    (let [b (loan-bill {:endDate "2026-12-01"})]
      (is (month/copied? "2026-12" b))
      (is (not (month/copied? "2027-01" b))))))

(deftest installment-line-is-built-like-a-monthly-line
  (is (= {:billId 1 :name "Car loan" :amountCents 12000 :dueDay 28 :half "first"
          :payLink "https://lender.example.com" :countsTowardLeftover false :status "due"}
         (first (month/copy-bills [(loan-bill {:id 1 :payLink "https://lender.example.com"
                                               :countsTowardLeftover false})]
                                  "2027-02")))
      "default amount, due day capped at the month's last day, half, pay link, flag, status due"))

(deftest totals-ignore-installment-figures
  (testing "half totals use each line's amountCents, whatever its capped payment"
    (let [line {:id 1 :billId 1 :amountCents 12000 :countsTowardLeftover true :half "first"
                :dueDay 1 :name "Car loan"
                :installment {:paymentCents 5000 :balanceAfterCents 0 :capped true}}]
      (is (= {:billsCents 12000 :countedCents 12000 :incomeCents 20000 :leftoverCents 8000}
             (month/half-totals [line] [{:amountCents 20000}]))))))

(deftest every-field-is-copied
  (let [b    (bill {:id 9 :name "Phone" :amountCents 4599 :dueDay 20 :half "second"
                    :payLink "https://phone.example.com" :countsTowardLeftover false})
        line (first (month/copy-bills [b] "2026-12"))]
    (is (= {:billId 9 :name "Phone" :amountCents 4599 :dueDay 20 :half "second"
            :payLink "https://phone.example.com" :countsTowardLeftover false :status "due"}
           line))))

(deftest half-is-kept-as-stored
  (is (= "first" (:half (first (month/copy-bills [(bill {:dueDay 28 :half "first"})] "2026-12")))))
  (is (= "second" (:half (first (month/copy-bills [(bill {:dueDay 3 :half "second"})] "2026-12"))))))

(deftest due-day-is-capped-at-the-last-day
  (testing "31st in April becomes 30"
    (is (= 30 (:dueDay (first (month/copy-bills [(bill {:dueDay 31 :half "second"})] "2027-04"))))))
  (testing "31st in a 31-day month stays"
    (is (= 31 (:dueDay (first (month/copy-bills [(bill {:dueDay 31 :half "second"})] "2027-05"))))))
  (testing "annual Feb 29: 28 in a non-leap year, 29 in a leap year"
    (let [feb29 (bill {:kind "annual" :dueMonth 2 :dueDay 29 :half "second"})]
      (is (= 28 (:dueDay (first (month/copy-bills [feb29] "2027-02")))))
      (is (= 29 (:dueDay (first (month/copy-bills [feb29] "2028-02"))))))))

(deftest no-bills-gives-no-lines
  (is (= [] (month/copy-bills [] "2026-12")))
  (is (= [] (month/copy-bills nil "2026-12"))))

;; --- prefill ---------------------------------------------------------------------

(deftest source-month-is-the-most-recent-earlier
  (is (= "2026-11" (month/source-month ["2026-09" "2026-11" "2026-10"] "2026-12")))
  (is (= "2025-12" (month/source-month ["2025-12" "2026-02"] "2026-01")) "across a year")
  (testing "nothing when there is no earlier month"
    (is (nil? (month/source-month [] "2026-12")))
    (is (nil? (month/source-month nil "2026-12"))))
  (testing "later months are ignored"
    (is (nil? (month/source-month ["2026-11"] "2026-10")))
    (is (= "2026-09" (month/source-month ["2026-11" "2026-09"] "2026-10"))))
  (testing "the month itself does not count"
    (is (nil? (month/source-month ["2026-10"] "2026-10")))))

(deftest prefill-keeps-each-entry-in-its-half
  (let [entries [{:id 5 :half "second" :amountCents 250000 :label "Paycheck 15th"}
                 {:id 2 :half "first" :amountCents 240000 :label nil}
                 {:id 7 :half "first" :amountCents 1000 :label "Side job"}]]
    (is (= [{:half "first" :amountCents 240000 :label nil}
            {:half "second" :amountCents 250000 :label "Paycheck 15th"}
            {:half "first" :amountCents 1000 :label "Side job"}]
           (month/prefill-income entries)))
    (is (= [] (month/prefill-income nil)) "nothing when there is no source month")))

(deftest income-label-normalization
  (is (= "Paycheck" (:label (month/normalize-income {:half "first" :amountCents 1 :label "  Paycheck "}))))
  (is (nil? (:label (month/normalize-income {:half "first" :amountCents 1 :label "   "}))))
  (is (nil? (:label (month/normalize-income {:half "first" :amountCents 1 :label ""}))))
  (is (nil? (:label (month/normalize-income {:half "first" :amountCents 1}))))
  (is (contains? (month/normalize-income {:amountCents 1}) :label)))

;; --- totals ----------------------------------------------------------------------

(deftest half-totals-exclude-not-counted-lines
  (let [lines  [{:amountCents 150000 :countsTowardLeftover true}
                {:amountCents 4599 :countsTowardLeftover false}
                {:amountCents 1 :countsTowardLeftover true}]
        income [{:amountCents 200000} {:amountCents 50}]]
    (is (= {:billsCents 154600 :countedCents 150001 :incomeCents 200050 :leftoverCents 50049}
           (month/half-totals lines income)))))

(deftest negative-leftover
  (is (= {:billsCents 5000 :countedCents 5000 :incomeCents 1000 :leftoverCents -4000}
         (month/half-totals [{:amountCents 5000 :countsTowardLeftover true}] [{:amountCents 1000}]))))

(deftest empty-halves-give-zeros
  (is (= {:billsCents 0 :countedCents 0 :incomeCents 0 :leftoverCents 0}
         (month/half-totals [] [])))
  (is (= {:billsCents 0 :countedCents 0 :incomeCents 0 :leftoverCents 0}
         (month/month-totals (month/half-totals [] []) (month/half-totals [] [])))))

(deftest month-totals-are-the-sum-of-the-halves
  (let [a {:billsCents 100 :countedCents 60 :incomeCents 1000 :leftoverCents 940}
        b {:billsCents 7 :countedCents 7 :incomeCents 0 :leftoverCents -7}]
    (is (= {:billsCents 107 :countedCents 67 :incomeCents 1000 :leftoverCents 933}
           (month/month-totals a b)))))

(deftest totals-are-integers
  (let [t (month/half-totals [{:amountCents 1999 :countsTowardLeftover true}] [{:amountCents 3}])]
    (is (every? int? (vals t)))))

;; --- order and body ---------------------------------------------------------------

(deftest line-order
  (let [lines [{:id 1 :dueDay 15 :name "b"}
               {:id 2 :dueDay 10 :name "Zed"}
               {:id 3 :dueDay 3 :name "x"}
               {:id 4 :dueDay 10 :name "apple"}
               {:id 5 :dueDay 15 :name "B"}
               {:id 6 :dueDay 15 :name "a"}]]
    (is (= [3 4 2 6 1 5] (map :id (month/sort-lines lines))))))

(deftest line-sort-key-shape
  (is (= [5 -2000 "rent" 3] (month/line-sort-key {:id 3 :dueDay 5 :amountCents 2000 :name "Rent"})))
  (testing "a missing amount or name never throws"
    (is (= [5 0 "" 3] (month/line-sort-key {:id 3 :dueDay 5})))))

(deftest line-order-by-due-day-then-amount-then-name-then-id
  (let [ids #(map :id (month/sort-lines %))]
    (testing "same due day: the larger amount comes first"
      (is (= [2 1] (ids [{:id 1 :dueDay 5 :amountCents 1000 :name "A"}
                         {:id 2 :dueDay 5 :amountCents 2000 :name "B"}])))
      (is (= [1 2] (ids [{:id 1 :dueDay 5 :amountCents 3000 :name "A"}
                         {:id 2 :dueDay 5 :amountCents 2000 :name "B"}]))
          "after A's amount is edited to 3000 it moves first"))
    (testing "same day and amount: name ignoring case"
      (is (= [2 1] (ids [{:id 1 :dueDay 5 :amountCents 1000 :name "Banana"}
                         {:id 2 :dueDay 5 :amountCents 1000 :name "apple"}]))))
    (testing "full tie: id ascending"
      (is (= [4 9] (ids [{:id 9 :dueDay 5 :amountCents 1000 :name "Gym"}
                         {:id 4 :dueDay 5 :amountCents 1000 :name "gym"}]))))
    (testing "due day beats amount"
      (is (= [1 2] (ids [{:id 2 :dueDay 4 :amountCents 900000 :name "Big"}
                         {:id 1 :dueDay 2 :amountCents 100 :name "Small"}]))))
    (testing "a one-off line (no billId) sorts by its own amount among copied lines"
      (is (= [2 7 1]
             (ids [{:id 1 :billId 1 :dueDay 10 :amountCents 1000 :name "Phone"}
                   {:id 2 :billId 2 :dueDay 10 :amountCents 9000 :name "Rent"}
                   {:id 7 :billId nil :dueDay 10 :amountCents 5000 :name "Gift"}]))))))

(deftest month-body-orders-each-half-by-amount
  (let [line   (fn [id half day cents nm]
                 {:id id :billId id :name nm :amountCents cents :dueDay day :half half
                  :payLink nil :countsTowardLeftover true :status "due"})
        lines  [(line 1 "first" 1 5000 "Gym")
                (line 2 "first" 1 150000 "Rent")
                (line 3 "first" 3 9000 "Phone")
                (line 4 "second" 20 100 "banana")
                (line 5 "second" 20 100 "Apple")
                (assoc (line 6 "second" 20 7000 "Gift") :billId nil)
                (line 7 "second" 15 1 "Tiny")]
        body   (month/month-body "2026-12" lines [])]
    (is (= [2 1 3] (map :id (get-in body [:halves :first :lines]))))
    (is (= [7 6 5 4] (map :id (get-in body [:halves :second :lines]))))
    (is (= {:billsCents 164000 :countedCents 164000 :incomeCents 0 :leftoverCents -164000}
           (get-in body [:halves :first :totals]))
        "totals unchanged by the order")))

(deftest month-body-groups-by-half
  (let [lines  [{:id 1 :billId 1 :name "Phone" :amountCents 4000 :dueDay 20 :half "second"
                 :payLink nil :countsTowardLeftover true :status "due"}
                {:id 2 :billId 2 :name "Rent" :amountCents 100000 :dueDay 1 :half "first"
                 :payLink nil :countsTowardLeftover true :status "due"}
                {:id 3 :billId 3 :name "Savings" :amountCents 20000 :dueDay 1 :half "first"
                 :payLink nil :countsTowardLeftover false :status "due"}]
        income [{:id 9 :half "first" :amountCents 50000 :label nil}
                {:id 4 :half "first" :amountCents 60000 :label "Pay"}
                {:id 5 :half "second" :amountCents 10000 :label nil}]
        body   (month/month-body "2026-12" lines income)]
    (is (= "2026-12" (:month body)))
    (is (= [2 3] (map :id (get-in body [:halves :first :lines]))))
    (is (= [1] (map :id (get-in body [:halves :second :lines]))))
    (is (= [4 9] (map :id (get-in body [:halves :first :income]))) "income by id")
    (is (= {:billsCents 120000 :countedCents 100000 :incomeCents 110000 :leftoverCents 10000}
           (get-in body [:halves :first :totals])))
    (is (= {:billsCents 4000 :countedCents 4000 :incomeCents 10000 :leftoverCents 6000}
           (get-in body [:halves :second :totals])))
    (is (= {:billsCents 124000 :countedCents 104000 :incomeCents 120000 :leftoverCents 16000}
           (:totals body)))))

(deftest row-mapping
  (let [row {:id 3 :budget_month_id 1 :bill_id 7 :name "Rent" :amount_cents 150000 :due_day 1
             :half "first" :pay_link nil :counts_toward_leftover 0 :status "due"
             :created_at "t" :updated_at "t"}
        line (month/row->line row)]
    (is (= {:id 3 :billId 7 :name "Rent" :amountCents 150000 :dueDay 1 :half "first"
            :payLink nil :countsTowardLeftover false :status "due" :installment nil}
           line))
    (is (= {:budget_month_id 1 :bill_id 7 :name "Rent" :amount_cents 150000 :due_day 1
            :half "first" :pay_link nil :counts_toward_leftover 0 :status "due"}
           (month/line->row 1 line))))
  (testing "a row joined with an installment bill carries the installment figures"
    (let [row {:id 4 :budget_month_id 1 :bill_id 8 :name "Car loan" :amount_cents 12000
               :due_day 10 :half "first" :pay_link nil :counts_toward_leftover 1
               :status "due" :bill_kind "installment" :bill_remaining_balance_cents 5000
               :balance_applied_cents nil :balance_after_cents nil}]
      (is (= {:paymentCents 5000 :balanceAfterCents 0 :capped true}
             (:installment (month/row->line row))))
      (is (= {:paymentCents 12000 :balanceAfterCents 0 :capped false}
             (:installment (month/row->line (assoc row :status "paid"
                                                   :bill_remaining_balance_cents 0
                                                   :balance_applied_cents 12000
                                                   :balance_after_cents 0)))))
      (is (nil? (:installment (month/row->line (assoc row :bill_kind "monthly"))))
          "a monthly bill's line has none")
      (is (nil? (:installment (month/row->line (assoc row :bill_id nil :bill_kind nil
                                                      :bill_remaining_balance_cents nil))))
          "a one-off line has none")))
  (let [row {:id 2 :budget_month_id 1 :half "second" :amount_cents 500 :label "Pay"}]
    (is (= {:id 2 :half "second" :amountCents 500 :label "Pay"} (month/row->income row)))
    (is (= {:budget_month_id 1 :half "second" :amount_cents 500 :label "Pay"}
           (month/income->row 1 (month/row->income row))))))

;; --- pay run ----------------------------------------------------------------------

(deftest next-status-at-every-step
  (is (= "submitted" (month/next-status "due")))
  (is (= "paid" (month/next-status "submitted")))
  (is (nil? (month/next-status "paid")) "paid is the end")
  (is (nil? (month/next-status "cleared")))
  (is (nil? (month/next-status nil))))

(deftest prev-status-at-every-step
  (is (= "submitted" (month/prev-status "paid")))
  (is (= "due" (month/prev-status "submitted")))
  (is (nil? (month/prev-status "due")) "due is the start")
  (is (nil? (month/prev-status "cleared")))
  (is (nil? (month/prev-status nil))))

(deftest statuses-are-in-pay-run-order
  (is (= ["due" "submitted" "paid"] month/statuses))
  (is (= (rest month/statuses) (map month/next-status (butlast month/statuses))))
  (is (= (butlast month/statuses) (map month/prev-status (rest month/statuses)))))

(deftest line-patch-to-row
  (testing "status only: the amount is nil, so the stored amount is kept"
    (is (= {:budget_month_id 4 :id 9 :status "submitted" :amount_cents nil}
           (month/line-patch->row 4 9 {:status "submitted"}))))
  (testing "amount only: the status is nil, so the stored status is kept"
    (is (= {:budget_month_id 4 :id 9 :status nil :amount_cents 12345}
           (month/line-patch->row 4 9 {:amountCents 12345}))))
  (testing "both"
    (is (= {:budget_month_id 4 :id 9 :status "paid" :amount_cents 0}
           (month/line-patch->row 4 9 {:status "paid" :amountCents 0}))))
  (testing "nothing else ever reaches the query"
    (is (= #{:budget_month_id :id :status :amount_cents}
           (set (keys (month/line-patch->row 4 9 {:status "due" :name "x" :half "second"})))))))

(deftest half-totals-use-an-edited-line-amount
  ;; Regression: an amount edited for this month feeds the unchanged totals
  ;; function exactly like a copied amount.
  (let [lines  [{:amountCents 150000 :countsTowardLeftover true}
                {:amountCents 4599 :countsTowardLeftover true}
                {:amountCents 20000 :countsTowardLeftover false}]
        income [{:amountCents 250000}]
        edited (assoc-in lines [1 :amountCents] 12345)]
    (is (= {:billsCents 174599 :countedCents 154599 :incomeCents 250000 :leftoverCents 95401}
           (month/half-totals lines income)))
    (is (= {:billsCents 182345 :countedCents 162345 :incomeCents 250000 :leftoverCents 87655}
           (month/half-totals edited income)))
    (is (= {:billsCents 182345 :countedCents 162345 :incomeCents 250000 :leftoverCents 87655}
           (month/month-totals (month/half-totals edited income) (month/half-totals [] []))))))

;; --- month edits: one-off lines ----------------------------------------------

(defn- one-off-input [overrides]
  (merge {:half "first" :name "Gift" :amountCents 2500} overrides))

(defn- prepared [overrides]
  (month/prepare-one-off (one-off-input overrides)))

(deftest one-off-is-a-line-without-a-bill
  (is (month/one-off? {:billId nil :name "Gift"}))
  (is (month/one-off? {:name "Gift"}))
  (is (not (month/one-off? {:billId 3 :name "Rent"}))))

(deftest default-due-day-is-the-first-day-of-the-half
  (is (= 1 (month/default-due-day "first")))
  (is (= 15 (month/default-due-day "second")))
  (is (nil? (month/default-due-day "third"))))

(deftest prepare-one-off-trims-and-defaults
  (testing "defaults: due day from the half, counts toward leftover, no pay link"
    (is (= {:half "first" :name "Gift" :amountCents 2500 :dueDay 1 :payLink nil
            :countsTowardLeftover true}
           (prepared {})))
    (is (= 15 (:dueDay (prepared {:half "second"}))))
    (is (= 15 (:dueDay (prepared {:half "second" :dueDay nil})))))
  (testing "given values win"
    (is (= {:half "second" :name "Gift" :amountCents 2500 :dueDay 3
            :payLink "https://shop.example.com" :countsTowardLeftover false}
           (prepared {:half "second" :dueDay 3 :payLink "https://shop.example.com"
                      :countsTowardLeftover false}))))
  (testing "name and pay link are trimmed; a blank pay link becomes nil"
    (is (= "Gift" (:name (prepared {:name "  Gift \t"}))))
    (is (= "https://x.example.com" (:payLink (prepared {:payLink "  https://x.example.com "}))))
    (is (nil? (:payLink (prepared {:payLink ""}))))
    (is (nil? (:payLink (prepared {:payLink "   "})))))
  (testing "keys outside a one-off are dropped"
    (is (not (contains? (prepared {:status "paid" :billId 4 :id 9}) :status)))
    (is (not (contains? (prepared {:status "paid" :billId 4 :id 9}) :billId)))))

(deftest validate-one-off-names-the-field
  (let [err (fn [ym overrides] (month/validate-one-off ym (prepared overrides)))
        starts? (fn [field msg] (and (string? msg) (.startsWith ^String msg (str field ":"))))]
    (is (nil? (err "2027-04" {})) "a valid one-off")
    (is (nil? (err "2027-04" {:dueDay 30 :payLink "http://pay.example.com/x?y=1"})))
    (is (starts? "half" (err "2027-04" {:half "third"})))
    (is (starts? "half" (err "2027-04" {:half nil})))
    (is (starts? "name" (err "2027-04" {:name ""})))
    (is (starts? "name" (err "2027-04" {:name "   "})))
    (is (starts? "name" (err "2027-04" {:name nil})))
    (is (starts? "amountCents" (err "2027-04" {:amountCents -1})))
    (is (starts? "amountCents" (err "2027-04" {:amountCents 12.5})))
    (is (nil? (err "2027-04" {:amountCents 0})) "zero is allowed")
    (is (starts? "dueDay" (err "2027-04" {:dueDay 0})))
    (is (starts? "dueDay" (err "2027-04" {:dueDay 31})) "April has 30 days")
    (is (= "dueDay: must be an integer from 1 to 30 (2027-04 has 30 days)"
           (err "2027-04" {:dueDay 31})))
    (is (nil? (err "2027-05" {:dueDay 31})))
    (is (starts? "dueDay" (err "2027-02" {:dueDay 29})) "non-leap February")
    (is (nil? (err "2027-02" {:dueDay 28})))
    (is (nil? (err "2028-02" {:dueDay 29})) "leap February")
    (is (starts? "dueDay" (err "2028-02" {:dueDay 30})))
    (is (starts? "payLink" (err "2027-04" {:payLink "ftp://x.example.com"})))
    (is (starts? "payLink" (err "2027-04" {:payLink "example.com/pay"})))
    (is (starts? "payLink" (err "2027-04" {:payLink "https://"})))
    (is (nil? (err "2027-04" {:payLink "  "})) "a blank pay link is nil, so valid")))

(deftest one-off-to-line
  (let [line (month/one-off->line (prepared {:half "second" :countsTowardLeftover false}))]
    (is (= {:billId nil :name "Gift" :amountCents 2500 :dueDay 15 :half "second"
            :payLink nil :countsTowardLeftover false :status "due"}
           line))
    (is (month/one-off? line))
    (is (= {:budget_month_id 7 :bill_id nil :name "Gift" :amount_cents 2500 :due_day 15
            :half "second" :pay_link nil :counts_toward_leftover 0 :status "due"}
           (month/line->row 7 line)))))

(deftest half-totals-with-one-off-lines
  (let [copied   {:billId 1 :amountCents 150000 :countsTowardLeftover true}
        counted  (month/one-off->line (prepared {:amountCents 2500}))
        excluded (month/one-off->line (prepared {:amountCents 700 :countsTowardLeftover false}))]
    (is (= {:billsCents 153200 :countedCents 152500 :incomeCents 200000 :leftoverCents 47500}
           (month/half-totals [copied counted excluded] [{:amountCents 200000}])))))

(deftest moving-a-line-moves-its-amount-between-halves
  (let [rent  {:id 1 :billId 1 :name "Rent" :amountCents 150000 :dueDay 1 :half "first"
               :countsTowardLeftover true}
        phone {:id 2 :billId 2 :name "Phone" :amountCents 6000 :dueDay 20 :half "second"
               :countsTowardLeftover true}
        income [{:id 1 :half "first" :amountCents 200000} {:id 2 :half "second" :amountCents 10000}]
        before (month/month-body "2026-12" [rent phone] income)
        after  (month/month-body "2026-12" [rent (assoc phone :half "first")] income)]
    (is (= ["Rent" "Phone"] (map :name (get-in after [:halves :first :lines]))))
    (is (= [] (get-in after [:halves :second :lines])))
    (is (= 156000 (get-in after [:halves :first :totals :billsCents])))
    (is (= 10000 (get-in after [:halves :second :totals :leftoverCents])))
    (is (= (:totals before) (:totals after)) "the month total is unchanged")))

;; --- 0012: zero amounts ---------------------------------------------------------

(deftest line-patch-keeps-an-explicit-zero-amount
  ;; 0 is a value, not "absent": only nil keeps the stored amount.
  (is (= {:budget_month_id 4 :id 9 :status nil :amount_cents 0}
         (month/line-patch->row 4 9 {:amountCents 0})))
  (is (zero? (:amount_cents (month/line-patch->row 4 9 {:amountCents 0})))))

(deftest a-zero-line-adds-nothing-to-the-totals
  (let [lines  [{:amountCents 150000 :countsTowardLeftover true}
                {:amountCents 0 :countsTowardLeftover true}
                {:amountCents 0 :countsTowardLeftover false}]
        income [{:amountCents 200000} {:amountCents 0}]]
    (is (= {:billsCents 150000 :countedCents 150000 :incomeCents 200000 :leftoverCents 50000}
           (month/half-totals lines income)))
    (is (= {:billsCents 0 :countedCents 0 :incomeCents 0 :leftoverCents 0}
           (month/half-totals [{:amountCents 0 :countsTowardLeftover true}] [{:amountCents 0}])))
    (is (= {:billsCents 150000 :countedCents 150000 :incomeCents 200000 :leftoverCents 50000}
           (month/month-totals (month/half-totals lines income)
                               (month/half-totals [{:amountCents 0 :countsTowardLeftover true}] []))))))

(deftest a-zero-bill-is-copied-as-a-due-zero-line
  (doseq [b [(bill {:amountCents 0})
             (loan-bill {:amountCents 0})
             (loan-bill {:amountCents 0 :remainingBalanceCents 0})]]
    (let [[line] (month/copy-bills [b] "2026-12")]
      (is (= 0 (:amountCents line)) (:kind b))
      (is (= "due" (:status line)) (:kind b)))))
