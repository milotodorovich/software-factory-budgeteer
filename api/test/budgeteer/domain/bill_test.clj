(ns budgeteer.domain.bill-test
  "Unit tests for budgeteer.domain.bill (pure, no database)."
  (:require [budgeteer.domain.bill :as bill]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [lambdaisland.uri]))

(def monthly
  {:name "Rent" :amountCents 150000 :kind "monthly" :dueDay 1 :dueMonth nil
   :half "first" :payLink nil :countsTowardLeftover true})

(def annual
  {:name "Insurance" :amountCents 90000 :kind "annual" :dueDay 15 :dueMonth 3
   :half "second" :payLink nil :countsTowardLeftover true})

(defn- error-field [b]
  (some-> (bill/validate b) (str/split #":") first))

(deftest default-half-boundaries
  (is (= "first" (bill/default-half 1)))
  (is (= "first" (bill/default-half 14)))
  (is (= "second" (bill/default-half 15)))
  (is (= "second" (bill/default-half 31))))

(deftest prepare-create-defaults
  (testing "half comes from dueDay when omitted"
    (is (= "first" (:half (bill/prepare-create (dissoc monthly :half)))))
    (is (= "second" (:half (bill/prepare-create (-> monthly (dissoc :half) (assoc :dueDay 28)))))))
  (testing "an explicit half wins"
    (is (= "second" (:half (bill/prepare-create (assoc monthly :dueDay 3 :half "second"))))))
  (testing "countsTowardLeftover defaults to true, false is kept"
    (is (true? (:countsTowardLeftover (bill/prepare-create (dissoc monthly :countsTowardLeftover)))))
    (is (false? (:countsTowardLeftover (bill/prepare-create (assoc monthly :countsTowardLeftover false))))))
  (testing "payLink: omitted, empty or blank is nil; otherwise trimmed"
    (is (nil? (:payLink (bill/prepare-create (dissoc monthly :payLink)))))
    (is (nil? (:payLink (bill/prepare-create (assoc monthly :payLink "")))))
    (is (nil? (:payLink (bill/prepare-create (assoc monthly :payLink "   ")))))
    (is (= "https://x.com" (:payLink (bill/prepare-create (assoc monthly :payLink " https://x.com "))))))
  (testing "dueMonth defaults to nil"
    (is (contains? (bill/prepare-create (dissoc monthly :dueMonth)) :dueMonth))
    (is (nil? (:dueMonth (bill/prepare-create (dissoc monthly :dueMonth)))))))

(deftest prepare-update-keeps-half
  (is (= "first" (:half (bill/prepare-update (assoc monthly :dueDay 28 :half "first"))))))

(deftest name-is-trimmed-and-not-blank
  (is (= "Rent" (:name (bill/prepare-create (assoc monthly :name "  Rent  ")))))
  (doseq [blank ["" "   " "\t\n"]]
    (is (= "name" (error-field (bill/prepare-create (assoc monthly :name blank)))) (pr-str blank))))

(deftest valid-bills-pass
  (is (nil? (bill/validate monthly)))
  (is (nil? (bill/validate annual)))
  (is (nil? (bill/validate (assoc monthly :amountCents 0))))
  (is (nil? (bill/validate (assoc monthly :dueDay 31 :half "second")))))

(deftest annual-day-must-exist-in-month
  (testing "Feb 29 is allowed"
    (is (nil? (bill/validate (assoc annual :dueMonth 2 :dueDay 29)))))
  (testing "Feb 30, Apr 31 are rejected naming dueDay"
    (is (= "dueDay" (error-field (assoc annual :dueMonth 2 :dueDay 30))))
    (is (= "dueDay" (error-field (assoc annual :dueMonth 4 :dueDay 31))))
    (is (str/includes? (bill/validate (assoc annual :dueMonth 4 :dueDay 31)) "April")))
  (testing "every month's last day is fine"
    (doseq [[m d] (map vector (range 1 13) [31 29 31 30 31 30 31 31 30 31 30 31])]
      (is (nil? (bill/validate (assoc annual :dueMonth m :dueDay d))) (str m "/" d))))
  (testing "annual needs dueMonth"
    (is (= "dueMonth" (error-field (assoc annual :dueMonth nil))))
    (is (= "dueMonth" (error-field (assoc annual :dueMonth 13))))))

(deftest monthly-rejects-due-month
  (is (= "dueMonth" (error-field (assoc monthly :dueMonth 3)))))

(deftest field-checks
  (is (= "amountCents" (error-field (assoc monthly :amountCents -1))))
  (is (= "amountCents" (error-field (assoc monthly :amountCents 19.99))))
  (is (= "amountCents" (error-field (assoc monthly :amountCents "100"))))
  (is (= "kind" (error-field (assoc monthly :kind "weekly"))))
  (is (= "dueDay" (error-field (assoc monthly :dueDay 0))))
  (is (= "dueDay" (error-field (assoc monthly :dueDay 32))))
  (is (= "half" (error-field (assoc monthly :half "third")))))

(deftest pay-link-urls
  (testing "accepted"
    (doseq [ok ["http://example.com" "https://example.com/pay?x=1#y" "HTTPS://Bank.Example.com"
                "https://user@host:8443/path"]]
      (is (bill/http-url? ok) ok)
      (is (nil? (bill/validate (assoc monthly :payLink ok))) ok)))
  (testing "rejected, naming payLink"
    (doseq [bad ["ftp://x" "javascript:alert(1)" "example.com" "http://" "https:///path"
                 "http://exa mple.com" "mailto:me@example.com" "//example.com"
                 "http://a.b\u0000" "\u0001https://a.b" "https://a.b/\u007f"]]
      (is (not (bill/http-url? bad)) bad)
      (is (= "payLink" (error-field (assoc monthly :payLink bad))) bad))))

(deftest http-url-never-throws
  (with-redefs [lambdaisland.uri/uri (fn [_] (throw (ex-info "parser bug" {})))]
    (is (false? (bill/http-url? "https://example.com")))))

(deftest sort-order
  (let [bills [{:id 1 :half "second" :dueDay 15 :name "b"}
               {:id 2 :half "first"  :dueDay 10 :name "Zed"}
               {:id 3 :half "first"  :dueDay 3  :name "x"}
               {:id 4 :half "first"  :dueDay 10 :name "apple"}
               {:id 5 :half "second" :dueDay 15 :name "B"}
               {:id 6 :half "second" :dueDay 15 :name "a"}
               {:id 7 :half "first"  :dueDay 28 :name "early from 30th paycheck"}]]
    (is (= [3 4 2 7 6 1 5] (map :id (bill/sort-bills bills))))
    (is (vector? (bill/sort-bills bills)))))

(deftest sort-key-shape
  (is (= [0 1 -150000 "rent" 7]
         (bill/sort-key {:id 7 :half "first" :dueDay 1 :amountCents 150000 :name "Rent"})))
  (testing "a missing amount or name never throws"
    (is (= [1 20 0 "" 3] (bill/sort-key {:id 3 :half "second" :dueDay 20})))))

(deftest sort-by-due-day-then-amount-then-name-then-id
  (let [ids #(map :id (bill/sort-bills %))]
    (testing "same due day: the larger amount comes first"
      (is (= [1 2 3]
             (ids [{:id 3 :half "first" :dueDay 3 :amountCents 9000 :name "Phone"}
                   {:id 2 :half "first" :dueDay 1 :amountCents 5000 :name "Gym"}
                   {:id 1 :half "first" :dueDay 1 :amountCents 150000 :name "Rent"}]))))
    (testing "same day and amount: name ignoring case"
      (is (= [2 1]
             (ids [{:id 1 :half "first" :dueDay 5 :amountCents 1000 :name "Banana"}
                   {:id 2 :half "first" :dueDay 5 :amountCents 1000 :name "apple"}]))))
    (testing "full tie (lower-case name too): id ascending"
      (is (= [4 9]
             (ids [{:id 9 :half "first" :dueDay 5 :amountCents 1000 :name "Gym"}
                   {:id 4 :half "first" :dueDay 5 :amountCents 1000 :name "gym"}]))))
    (testing "due day beats amount: a smaller amount on an earlier day comes first"
      (is (= [1 2]
             (ids [{:id 2 :half "first" :dueDay 4 :amountCents 900000 :name "Big"}
                   {:id 1 :half "first" :dueDay 2 :amountCents 100 :name "Small"}]))))
    (testing "half ranks before due day and amount"
      (is (= [2 1]
             (ids [{:id 1 :half "second" :dueDay 1 :amountCents 900000 :name "A"}
                   {:id 2 :half "first" :dueDay 28 :amountCents 100 :name "Z"}]))))
    (testing "zero amounts sort after positive ones on the same day"
      (is (= [2 1]
             (ids [{:id 1 :half "first" :dueDay 5 :amountCents 0 :name "A"}
                   {:id 2 :half "first" :dueDay 5 :amountCents 1 :name "B"}]))))))

(deftest annual-and-installment-bills-use-the-same-key
  (let [bills [{:id 1 :half "second" :kind "monthly" :dueDay 20 :amountCents 5000 :name "Phone"}
               ;; annual: dueMonth is ignored, dueDay decides
               {:id 2 :half "second" :kind "annual" :dueDay 15 :dueMonth 12 :amountCents 1000
                :name "Domain"}
               {:id 3 :half "second" :kind "annual" :dueDay 20 :dueMonth 1 :amountCents 90000
                :name "Insurance"}
               ;; installment: amountCents decides, not the remaining balance
               {:id 4 :half "second" :kind "installment" :dueDay 20 :amountCents 2000
                :remainingBalanceCents 9999999 :endDate "2030-01-10" :name "Car loan"}
               {:id 5 :half "second" :kind "monthly" :dueDay 20 :amountCents 3000 :name "Water"}]]
    (is (= [2 3 1 5 4] (map :id (bill/sort-bills bills))))))

(deftest row-mapping
  (let [row {:id 7 :name "Rent" :amount_cents 150000 :kind "annual" :due_day 15
             :due_month 3 :half "second" :pay_link "https://x.com"
             :counts_toward_leftover 0 :active 1 :created_at "t" :updated_at "t"}
        b   (bill/row->bill row)]
    (is (= {:id 7 :name "Rent" :amountCents 150000 :kind "annual" :dueDay 15 :dueMonth 3
            :half "second" :payLink "https://x.com" :countsTowardLeftover false
            :remainingBalanceCents nil :endDate nil :active true}
           b))
    (is (= {:name "Rent" :amount_cents 150000 :kind "annual" :due_day 15 :due_month 3
            :half "second" :pay_link "https://x.com" :counts_toward_leftover 0
            :remaining_balance_cents nil :end_date nil}
           (bill/bill->row b)))
    (is (= 1 (:counts_toward_leftover (bill/bill->row monthly))))))

;; --- installment bills ----------------------------------------------------------

(def installment
  {:name "Car loan" :amountCents 12000 :kind "installment" :dueDay 10 :dueMonth nil
   :half "first" :payLink nil :countsTowardLeftover true
   :remainingBalanceCents 420000 :endDate "2027-03-10"})

(deftest installment-validation
  (testing "a valid installment bill"
    (is (nil? (bill/validate installment)))
    (is (nil? (bill/validate (assoc installment :remainingBalanceCents 0))) "a balance of 0 is fine"))
  (testing "every error names its field"
    (doseq [[desc b field] [["balance missing"   (dissoc installment :remainingBalanceCents) "remainingBalanceCents"]
                            ["balance null"      (assoc installment :remainingBalanceCents nil) "remainingBalanceCents"]
                            ["balance negative"  (assoc installment :remainingBalanceCents -1) "remainingBalanceCents"]
                            ["balance decimal"   (assoc installment :remainingBalanceCents 1.5) "remainingBalanceCents"]
                            ["balance string"    (assoc installment :remainingBalanceCents "100") "remainingBalanceCents"]
                            ["end date missing"  (dissoc installment :endDate) "endDate"]
                            ["end date null"     (assoc installment :endDate nil) "endDate"]
                            ["end date Feb 30"   (assoc installment :endDate "2027-02-30") "endDate"]
                            ["end date shape"    (assoc installment :endDate "2027-3-10") "endDate"]
                            ["end date junk"     (assoc installment :endDate "soon") "endDate"]
                            ["with a due month"  (assoc installment :dueMonth 3) "dueMonth"]
                            ["monthly + balance" (assoc monthly :remainingBalanceCents 100) "remainingBalanceCents"]
                            ["monthly + end"     (assoc monthly :endDate "2027-03-10") "endDate"]
                            ["annual + balance"  (assoc annual :remainingBalanceCents 0) "remainingBalanceCents"]
                            ["annual + end"      (assoc annual :endDate "2027-03-10") "endDate"]]]
      (is (= field (error-field b)) desc)))
  (testing "messages"
    (is (= "remainingBalanceCents: is required for an installment bill"
           (bill/validate (dissoc installment :remainingBalanceCents))))
    (is (= "endDate: must be a real calendar date written YYYY-MM-DD"
           (bill/validate (assoc installment :endDate "2027-02-30"))))
    (is (= "endDate: must be null for an annual bill"
           (bill/validate (assoc annual :endDate "2027-03-10"))))))

(deftest normalize-installment-fields
  (testing "missing values default to nil"
    (let [b (bill/prepare-create (dissoc monthly :remainingBalanceCents :endDate))]
      (is (contains? b :remainingBalanceCents))
      (is (contains? b :endDate))
      (is (nil? (:remainingBalanceCents b)))
      (is (nil? (:endDate b)))
      (is (nil? (bill/validate b)) "monthly bills that omit both keep working")))
  (testing "a blank end date is nil"
    (is (nil? (:endDate (bill/prepare-update (assoc monthly :endDate "  ")))))
    (is (= "endDate" (error-field (bill/prepare-update (assoc installment :endDate ""))))))
  (testing "given values are kept"
    (let [b (bill/prepare-create installment)]
      (is (= 420000 (:remainingBalanceCents b)))
      (is (= "2027-03-10" (:endDate b))))))

(deftest installment-row-mapping
  (let [row {:id 9 :name "Car loan" :amount_cents 12000 :kind "installment" :due_day 10
             :due_month nil :half "first" :pay_link nil :counts_toward_leftover 1 :active 1
             :remaining_balance_cents 420000 :end_date "2027-03-10"}
        b   (bill/row->bill row)]
    (is (= {:id 9 :name "Car loan" :amountCents 12000 :kind "installment" :dueDay 10
            :dueMonth nil :half "first" :payLink nil :countsTowardLeftover true
            :remainingBalanceCents 420000 :endDate "2027-03-10" :active true}
           b))
    (is (= {:name "Car loan" :amount_cents 12000 :kind "installment" :due_day 10 :due_month nil
            :half "first" :pay_link nil :counts_toward_leftover 1
            :remaining_balance_cents 420000 :end_date "2027-03-10"}
           (bill/bill->row b)))))

;; --- 0012: zero amounts ---------------------------------------------------------

(deftest zero-amounts-are-valid
  (testing "a $0.00 bill of every kind passes, prepared as on create and update"
    (doseq [b [(assoc monthly :amountCents 0)
               (assoc annual :amountCents 0)
               (assoc installment :amountCents 0)
               (assoc installment :amountCents 0 :remainingBalanceCents 0)]]
      (is (nil? (bill/validate (bill/prepare-create b))) (:kind b))
      (is (nil? (bill/validate (bill/prepare-update b))) (:kind b))
      (is (= 0 (:amountCents (bill/prepare-create b))) "0 is kept, not defaulted")))
  (testing "0 survives the round trip to a row and back"
    (is (= 0 (:amount_cents (bill/bill->row (assoc monthly :amountCents 0)))))
    (is (= 0 (:amountCents (bill/row->bill (assoc (bill/bill->row (assoc monthly :amountCents 0)) :id 1 :active 1)))))))

(deftest negative-amounts-are-still-rejected
  (is (= "amountCents" (error-field (assoc monthly :amountCents -1))))
  (is (= "remainingBalanceCents" (error-field (assoc installment :remainingBalanceCents -1)))))
