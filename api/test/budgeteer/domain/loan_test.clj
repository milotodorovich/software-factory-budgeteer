(ns budgeteer.domain.loan-test
  "Unit tests for budgeteer.domain.loan (pure, no database): the end date, the
  copy rule, and the balance on pay, step back and capping."
  (:require [budgeteer.domain.loan :as loan]
            [clojure.test :refer [deftest is testing]]))

;; --- end date ------------------------------------------------------------------

(deftest valid-date
  (doseq [ok ["2027-03-10" "2027-02-28" "2028-02-29" "2026-12-31" "2027-01-01"]]
    (is (loan/valid-date? ok) ok))
  (doseq [bad ["2027-02-30" "2027-02-29" "2027-04-31" "2027-13-01" "2027-00-10" "2027-01-00"
               "2027-3-10" "27-03-10" "2027/03/10" "+12027-03-10" "2027-03-10T00:00"
               " 2027-03-10" "" nil 20270310]]
    (is (not (loan/valid-date? bad)) (pr-str bad))))

(deftest end-month
  (is (= "2027-03" (loan/end-ym "2027-03-10")))
  (is (= "2026-12" (loan/end-ym "2026-12-31"))))

(deftest copied-through-the-end-month
  (testing "same month copied, next month not"
    (is (loan/copied-through? "2027-03" "2027-03-10"))
    (is (loan/copied-through? "2027-03" "2027-03-01"))
    (is (loan/copied-through? "2027-02" "2027-03-10"))
    (is (loan/copied-through? "2026-01" "2027-03-10"))
    (is (not (loan/copied-through? "2027-04" "2027-03-10"))))
  (testing "December to January year boundary"
    (is (loan/copied-through? "2026-12" "2026-12-31"))
    (is (not (loan/copied-through? "2027-01" "2026-12-31")))
    (is (loan/copied-through? "2026-12" "2027-01-05")))
  (testing "no or bad end date: never"
    (is (not (loan/copied-through? "2026-12" nil)))
    (is (not (loan/copied-through? "2026-12" "2027-02-30")))))

;; --- pay and step back -----------------------------------------------------------

(deftest pay-below-at-and-above-the-balance
  (is (= {:applied 12000 :balance 408000 :balance-after 408000} (loan/pay 420000 12000))
      "below the balance: the whole amount")
  (is (= {:applied 12000 :balance 0 :balance-after 0} (loan/pay 12000 12000))
      "exactly the balance: down to 0")
  (is (= {:applied 5000 :balance 0 :balance-after 0} (loan/pay 5000 12000))
      "above the balance: capped at the balance, never below 0")
  (is (= {:applied 0 :balance 0 :balance-after 0} (loan/pay 0 12000))
      "nothing left: nothing applied")
  (is (= {:applied 0 :balance 5000 :balance-after 5000} (loan/pay 5000 0))
      "a zero amount applies nothing"))

(deftest step-back-restores-the-applied-amount
  (is (= 420000 (loan/step-back 408000 12000)))
  (testing "after a cap, exactly the capped amount comes back"
    (let [{:keys [applied balance]} (loan/pay 5000 12000)]
      (is (= 5000 (loan/step-back balance applied)))))
  (is (= 700 (loan/step-back 700 nil)) "nothing applied, nothing restored"))

(deftest status-change-on-pay
  (doseq [from ["due" "submitted"]]
    (testing (str from " -> paid")
      (is (= {:balance 408000 :applied 12000 :balance-after 408000}
             (loan/status-change from "paid" 420000 12000 nil)))))
  (testing "capping: balance 5,000, amount 12,000"
    (is (= {:balance 0 :applied 5000 :balance-after 0}
           (loan/status-change "due" "paid" 5000 12000 nil)))))

(deftest status-change-on-step-back
  (doseq [to ["submitted" "due"]]
    (testing (str "paid -> " to " restores the stored applied amount and clears it")
      (is (= {:balance 420000 :applied nil :balance-after nil}
             (loan/status-change "paid" to 408000 12000 12000)))))
  (testing "after a cap: restores 5,000"
    (is (= {:balance 5000 :applied nil :balance-after nil}
           (loan/status-change "paid" "submitted" 0 12000 5000))))
  (testing "the amount given does not matter, only the stored applied amount"
    (is (= {:balance 420000 :applied nil :balance-after nil}
           (loan/status-change "paid" "due" 408000 99999 12000)))))

(deftest status-change-no-ops
  (is (= :no-change (loan/status-change "paid" "paid" 408000 12000 12000)) "paid -> paid")
  (is (= :no-change (loan/status-change "due" "submitted" 420000 12000 nil)) "due -> submitted")
  (is (= :no-change (loan/status-change "submitted" "due" 420000 12000 nil)) "submitted -> due")
  (is (= :no-change (loan/status-change "due" "due" 420000 12000 nil)) "due -> due")
  (is (= :no-change (loan/status-change "paid" nil 408000 12000 12000)) "no status in the patch")
  (is (= :no-change (loan/status-change "due" nil 420000 12000 nil)) "no status in the patch"))

(defn- apply-change
  "Runs a status change against {:balance :status :applied}, like the handler."
  [{:keys [balance status applied] :as state} to amount]
  (let [change (loan/status-change status to balance amount applied)]
    (if (= :no-change change)
      (assoc state :status to)
      {:balance (:balance change) :status to :applied (:applied change)})))

(deftest pay-step-back-pay-again
  (let [start {:balance 420000 :status "due" :applied nil}
        once  (apply-change start "paid" 12000)]
    (is (= 408000 (:balance once)))
    (testing "pay, step back, pay again leaves the balance where a single payment would"
      (is (= (:balance once)
             (-> start
                 (apply-change "paid" 12000)
                 (apply-change "submitted" 12000)
                 (apply-change "paid" 12000)
                 :balance))))
    (testing "paid twice in a row applies once"
      (is (= once (-> once (apply-change "paid" 12000) (assoc :status "paid")))))
    (testing "with capping"
      (let [capped (apply-change {:balance 5000 :status "submitted" :applied nil} "paid" 12000)]
        (is (= {:balance 0 :status "paid" :applied 5000} capped))
        (is (= 5000 (:balance (apply-change capped "due" 12000))))
        (is (= {:balance 0 :status "paid" :applied 5000}
               (-> capped (apply-change "due" 12000) (apply-change "paid" 12000))))))
    (testing "due <-> submitted never touches the balance"
      (is (= 420000 (-> start
                        (apply-change "submitted" 12000)
                        (apply-change "due" 12000)
                        (apply-change "submitted" 12000)
                        :balance))))))

(deftest amount-change-while-paid
  (testing "refused while the line is paid and stays paid"
    (is (false? (loan/amount-change-allowed? "paid" nil 12000 13000)))
    (is (false? (loan/amount-change-allowed? "paid" "paid" 12000 13000))))
  (testing "allowed otherwise"
    (is (true? (loan/amount-change-allowed? "paid" "submitted" 12000 13000)) "step back with it")
    (is (true? (loan/amount-change-allowed? "paid" "due" 12000 13000)))
    (is (true? (loan/amount-change-allowed? "due" "paid" 12000 13000)) "amount first, then pay")
    (is (true? (loan/amount-change-allowed? "submitted" nil 12000 13000)))
    (is (true? (loan/amount-change-allowed? "paid" "paid" 12000 nil)) "no amount")
    (is (true? (loan/amount-change-allowed? "paid" nil 12000 12000)) "the same amount changes nothing")))

;; --- the line's installment figures ---------------------------------------------

(def ^:private unpaid
  {:bill-kind "installment" :bill-balance 420000 :status "due" :amount 12000
   :applied nil :balance-after nil})

(deftest line-installment-for-unpaid-lines
  (is (= {:paymentCents 12000 :balanceAfterCents 408000 :capped false}
         (loan/line-installment unpaid)))
  (is (= {:paymentCents 12000 :balanceAfterCents 408000 :capped false}
         (loan/line-installment (assoc unpaid :status "submitted"))))
  (testing "capped"
    (is (= {:paymentCents 5000 :balanceAfterCents 0 :capped true}
           (loan/line-installment (assoc unpaid :bill-balance 5000))))
    (is (= {:paymentCents 0 :balanceAfterCents 0 :capped true}
           (loan/line-installment (assoc unpaid :bill-balance 0)))))
  (testing "exactly the balance is not capped"
    (is (= {:paymentCents 12000 :balanceAfterCents 0 :capped false}
           (loan/line-installment (assoc unpaid :bill-balance 12000))))))

(deftest line-installment-for-paid-lines
  (testing "uses what was stored when it was paid, not the bill's balance now"
    (is (= {:paymentCents 12000 :balanceAfterCents 408000 :capped false}
           (loan/line-installment (assoc unpaid :status "paid" :bill-balance 396000
                                         :applied 12000 :balance-after 408000)))))
  (testing "capped"
    (is (= {:paymentCents 5000 :balanceAfterCents 0 :capped true}
           (loan/line-installment (assoc unpaid :status "paid" :bill-balance 0
                                         :applied 5000 :balance-after 0)))))
  (testing "paid before the bill became an installment bill: nothing was applied"
    (is (nil? (loan/line-installment (assoc unpaid :status "paid"))))))

(deftest line-installment-is-nil-for-other-lines
  (is (nil? (loan/line-installment (assoc unpaid :bill-kind "monthly"))))
  (is (nil? (loan/line-installment (assoc unpaid :bill-kind "annual"))))
  (is (nil? (loan/line-installment (assoc unpaid :bill-kind nil :bill-balance nil))) "one-off"))

;; --- 0012: zero amounts ---------------------------------------------------------

(deftest a-zero-payment-leaves-the-balance-alone
  (is (= {:applied 0 :balance 420000 :balance-after 420000} (loan/pay 420000 0)))
  (is (= {:applied 0 :balance 0 :balance-after 0} (loan/pay 0 0)))
  (is (= {:balance 420000 :applied 0 :balance-after 420000}
         (loan/status-change "submitted" "paid" 420000 0 nil)))
  (is (= {:balance 420000 :applied nil :balance-after nil}
         (loan/status-change "paid" "due" 420000 0 0)))
  (testing "a $0.00 line is not shown as capped"
    (is (= {:paymentCents 0 :balanceAfterCents 420000 :capped false}
           (loan/line-installment {:bill-kind "installment" :bill-balance 420000 :status "due" :amount 0})))
    (is (= {:paymentCents 0 :balanceAfterCents 0 :capped false}
           (loan/line-installment {:bill-kind "installment" :bill-balance 0 :status "due" :amount 0}))))
  (testing "an unpaid line can change to and from 0"
    (is (loan/amount-change-allowed? "due" nil 12000 0))
    (is (loan/amount-change-allowed? "submitted" nil 0 12000))))
