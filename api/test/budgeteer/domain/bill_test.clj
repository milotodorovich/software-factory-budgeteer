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
  (is (= "kind" (error-field (assoc monthly :kind "installment"))))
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

(deftest row-mapping
  (let [row {:id 7 :name "Rent" :amount_cents 150000 :kind "annual" :due_day 15
             :due_month 3 :half "second" :pay_link "https://x.com"
             :counts_toward_leftover 0 :active 1 :created_at "t" :updated_at "t"}
        b   (bill/row->bill row)]
    (is (= {:id 7 :name "Rent" :amountCents 150000 :kind "annual" :dueDay 15 :dueMonth 3
            :half "second" :payLink "https://x.com" :countsTowardLeftover false :active true}
           b))
    (is (= {:name "Rent" :amount_cents 150000 :kind "annual" :due_day 15 :due_month 3
            :half "second" :pay_link "https://x.com" :counts_toward_leftover 0}
           (bill/bill->row b)))
    (is (= 1 (:counts_toward_leftover (bill/bill->row monthly))))))
