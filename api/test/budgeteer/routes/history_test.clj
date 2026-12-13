(ns budgeteer.routes.history-test
  "System tests for GET /api/history and GET /api/bills/:id/history: a :test
  system on a temp-file SQLite, over HTTP."
  (:require [budgeteer.db.bills :as db.bills]
            [budgeteer.db.history :as db.history]
            [budgeteer.db.months :as db.months]
            [budgeteer.routes.bills :as bills]
            [budgeteer.routes.history :as history]
            [budgeteer.test-system :as ts :refer [http-get http-patch http-post http-put with-system]]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [malli.core :as m]
            [reitit.core :as reitit]))

(def zero {:billsCents 0 :countedCents 0 :incomeCents 0 :leftoverCents 0})

(defn- ok! [resp status]
  (assert (= status (:status resp)) (pr-str resp))
  (:json resp))

(defn- create-bill! [sys body] (ok! (http-post sys "/api/bills" body) 201))
(defn- create-month! [sys ym] (ok! (http-post sys "/api/months" {:month ym}) 201))
(defn- add-income! [sys ym body] (ok! (http-post sys (str "/api/months/" ym "/income") body) 201))
(defn- month-body [sys ym] (ok! (http-get sys (str "/api/months/" ym)) 200))

(defn- line-of [body bill-id]
  (first (filter #(= bill-id (:billId %))
                 (concat (get-in body [:halves :first :lines]) (get-in body [:halves :second :lines])))))

(defn- line-path [ym id] (str "/api/months/" ym "/lines/" id))

(defn- json-error? [resp]
  (and (str/starts-with? (:content-type resp) "application/json")
       (string? (get-in resp [:json :error]))))

(defn- snapshot
  "Every stored row (with created_at/updated_at), to prove nothing was written."
  [sys]
  (let [ds (get-in sys [:database :datasource])]
    {:bills  (db.bills/list-bills ds {:include-archived 1})
     :months (db.months/list-months ds)
     :lines  (db.history/all-lines ds)
     :income (db.history/all-income ds)}))

(defn- fixture!
  "Bills, three months (one empty), and the month edits that matter for totals:
  an amount PATCH, a half move, a one-off, a not-counted line, a negative
  leftover. Returns the bills by name."
  [sys]
  (let [rent     (create-bill! sys {:name "Rent" :amountCents 150000 :kind "monthly" :dueDay 1})
        internet (create-bill! sys {:name "Internet" :amountCents 6000 :kind "monthly" :dueDay 20})
        savings  (create-bill! sys {:name "Savings" :amountCents 20000 :kind "monthly" :dueDay 6
                                    :countsTowardLeftover false})
        annual   (create-bill! sys {:name "Insurance" :amountCents 90000 :kind "annual"
                                    :dueDay 15 :dueMonth 12})
        never    (create-bill! sys {:name "Never copied" :amountCents 100 :kind "annual"
                                    :dueDay 1 :dueMonth 6})
        _        (create-month! sys "2026-11")
        _        (add-income! sys "2026-11" {:half "first" :amountCents 250000})
        _        (add-income! sys "2026-11" {:half "second" :amountCents 250000 :label "Paycheck"})
        dec      (create-month! sys "2026-12")
        dec-int  (line-of dec (:id internet))]
    ;; December: internet went from $60 to $75 for this month, moved to the first
    ;; half and submitted; a one-off; income too small, so a negative leftover.
    (ok! (http-patch sys (line-path "2026-12" (:id dec-int)) {:amountCents 7500 :status "submitted"}) 200)
    (ok! (http-put sys (str (line-path "2026-12" (:id dec-int)) "/half") {:half "first"}) 200)
    (ok! (http-post sys "/api/months/2026-12/lines" {:half "second" :name "Gift" :amountCents 2500}) 201)
    (ok! (http-post sys "/api/months/2026-12/lines" {:half "first" :name "Transfer" :amountCents 4000
                                                     :countsTowardLeftover false}) 201)
    (ok! (http-patch sys (line-path "2026-12" (:id (line-of dec (:id rent)))) {:status "paid"}) 200)
    ;; the income was prefilled from November; shrink it
    (doseq [e (concat (get-in dec [:halves :first :income]) (get-in dec [:halves :second :income]))]
      (ok! (http-put sys (str "/api/months/2026-12/income/" (:id e)) {:amountCents 1000}) 200))
    ;; the bill's default changes afterwards: history keeps the lines' own values
    (ok! (http-put sys (str "/api/bills/" (:id internet))
                   {:name "Internet" :amountCents 8000 :kind "monthly" :dueDay 20 :half "second"}) 200)
    ;; an older month created later, after archiving Rent
    (ok! (http-post sys (str "/api/bills/" (:id rent) "/archive")) 200)
    (create-month! sys "2026-02")
    {:rent rent :internet internet :savings savings :annual annual :never never}))

;; --- GET /api/history --------------------------------------------------------

(deftest empty-history
  (with-system [sys (ts/temp-db-path)]
    (let [resp (http-get sys "/api/history")]
      (is (= 200 (:status resp)))
      (is (= {:months []} (:json resp))))))

(deftest a-month-with-nothing-is-all-zero
  (with-system [sys (ts/temp-db-path)]
    (create-month! sys "2026-12")
    (is (= {:months [{:month "2026-12" :halves {:first zero :second zero} :totals zero}]}
           (:json (http-get sys "/api/history"))))))

(deftest history-equals-each-month's-totals
  (with-system [sys (ts/temp-db-path)]
    (fixture! sys)
    (let [resp (http-get sys "/api/history")
          body (:json resp)]
      (is (= 200 (:status resp)))
      (is (m/validate history/HistoryBody body) "matches the schema")
      (testing "newest first"
        (is (= ["2026-12" "2026-11" "2026-02"] (map :month (:months body)))))
      (testing "each summary equals GET /api/months/:ym's totals (AC 2)"
        (doseq [{:keys [month] :as summary} (:months body)]
          (let [mb (month-body sys month)]
            (is (= {:month  month
                    :halves {:first  (get-in mb [:halves :first :totals])
                             :second (get-in mb [:halves :second :totals])}
                    :totals (:totals mb)}
                   summary)
                month))))
      (testing "December's figures, with the edits and a negative leftover"
        (let [dec (first (:months body))]
          ;; first: rent 150000 + savings 20000 (not counted) + internet 7500 (moved) + transfer 4000 (not counted)
          (is (= {:billsCents 181500 :countedCents 157500 :incomeCents 1000 :leftoverCents -156500}
                 (get-in dec [:halves :first])))
          ;; second: gift 2500 + insurance 90000
          (is (= {:billsCents 92500 :countedCents 92500 :incomeCents 1000 :leftoverCents -91500}
                 (get-in dec [:halves :second])))
          (is (= {:billsCents 274000 :countedCents 250000 :incomeCents 2000 :leftoverCents -248000}
                 (:totals dec))))))))

(deftest history-writes-nothing
  (with-system [sys (ts/temp-db-path)]
    (let [{:keys [internet never rent]} (fixture! sys)
          before (snapshot sys)]
      (is (= 200 (:status (http-get sys "/api/history"))))
      (doseq [b [internet never rent]]
        (is (= 200 (:status (http-get sys (str "/api/bills/" (:id b) "/history"))))))
      (is (= 404 (:status (http-get sys "/api/bills/999999/history"))))
      (is (= before (snapshot sys))))))

;; --- GET /api/bills/:id/history ---------------------------------------------

(deftest bill-history-shows-each-month's-own-values
  (with-system [sys (ts/temp-db-path)]
    (let [{:keys [internet]} (fixture! sys)
          resp (http-get sys (str "/api/bills/" (:id internet) "/history"))
          body (:json resp)]
      (is (= 200 (:status resp)))
      (is (m/validate bills/BillHistory body) "matches the schema")
      (is (= (:json (http-get sys (str "/api/bills/" (:id internet)))) (:bill body))
          "bill is as GET /api/bills/:id returns it")
      (is (= 8000 (get-in body [:bill :amountCents])) "the bill's current default")
      (let [dec (month-body sys "2026-12")
            nov (month-body sys "2026-11")
            feb (month-body sys "2026-02")]
        (is (= [{:month "2026-12" :lineId (:id (line-of dec (:id internet))) :amountCents 7500
                 :half "first" :dueDay 20 :status "submitted"}
                {:month "2026-11" :lineId (:id (line-of nov (:id internet))) :amountCents 6000
                 :half "second" :dueDay 20 :status "due"}
                {:month "2026-02" :lineId (:id (line-of feb (:id internet))) :amountCents 8000
                 :half "second" :dueDay 20 :status "due"}]
               (:lines body)))))))

(deftest bill-history-edge-cases
  (with-system [sys (ts/temp-db-path)]
    (let [{:keys [rent annual never] :as all-bills} (fixture! sys)
          lines-of (fn [b] (get-in (http-get sys (str "/api/bills/" (:id b) "/history")) [:json :lines]))]
      (testing "an archived bill still returns its history (not copied after archiving)"
        (let [body (:json (http-get sys (str "/api/bills/" (:id rent) "/history")))]
          (is (false? (get-in body [:bill :active])))
          (is (= [["2026-12" "paid"] ["2026-11" "due"]] (map (juxt :month :status) (:lines body))))))
      (testing "months the bill was not copied into are absent"
        (is (= ["2026-12"] (map :month (lines-of annual)))))
      (testing "a bill never copied has no lines"
        (is (= [] (lines-of never))))
      (testing "one-off lines never appear in any bill's history"
        (let [one-off-ids (set (map :id (filter (comp nil? :bill_id)
                                                (db.history/all-lines (get-in sys [:database :datasource])))))
              all-ids     (set (mapcat (fn [b] (map :lineId (lines-of b)))
                                       (vals all-bills)))]
          (is (= 2 (count one-off-ids)))
          (is (empty? (filter one-off-ids all-ids))))))))

(deftest bill-history-errors
  (with-system [sys (ts/temp-db-path)]
    (let [resp (http-get sys "/api/bills/999999/history")]
      (is (= 404 (:status resp)))
      (is (= {:error "bill not found"} (:json resp))))
    (doseq [bad ["abc" "1.5" "x1"]]
      (let [resp (http-get sys (str "/api/bills/" bad "/history"))]
        (is (= 400 (:status resp)) bad)
        (is (json-error? resp) bad)))))

(deftest history-route-has-schemas
  (let [endpoints (for [[path data] (reitit/routes (reitit/router history/routes))
                        [method m] (select-keys data [:get :post :put :patch :delete])]
                    [path method (:responses m)])]
    (is (= [["/history" :get]] (map (juxt first second) endpoints)))
    (let [[[_ _ responses]] endpoints]
      (is (= history/HistoryBody (get-in responses [200 :body])))
      (is (some? (get-in responses [400 :body]))))))
