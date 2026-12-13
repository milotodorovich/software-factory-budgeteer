(ns budgeteer.routes.months-test
  "System tests for /api/months: a :test system on a temp-file SQLite, over HTTP."
  (:require [budgeteer.db :as db]
            [budgeteer.db.bills :as db.bills]
            [budgeteer.db.history :as db.history]
            [budgeteer.db.months :as db.months]
            [budgeteer.routes.months :as months]
            [budgeteer.test-system :as ts :refer [http-delete http-get http-patch http-post http-put with-system]]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [malli.core :as m]
            [ragtime.core :as ragtime]
            [ragtime.next-jdbc :as ragtime-jdbc]
            [reitit.core :as reitit]))

(def rent
  {:name "Rent" :amountCents 150000 :kind "monthly" :dueDay 1})

(defn- create-bill! [sys body]
  (let [resp (http-post sys "/api/bills" body)]
    (assert (= 201 (:status resp)) (pr-str resp))
    (:json resp)))

(defn- create-month! [sys ym]
  (let [resp (http-post sys "/api/months" {:month ym})]
    (assert (= 201 (:status resp)) (pr-str resp))
    (:json resp)))

(defn- add-income! [sys ym body]
  (let [resp (http-post sys (str "/api/months/" ym "/income") body)]
    (assert (= 201 (:status resp)) (pr-str resp))
    (:json resp)))

(defn- all-lines [body]
  (concat (get-in body [:halves :first :lines]) (get-in body [:halves :second :lines])))

(defn- json-error? [resp]
  (and (str/starts-with? (:content-type resp) "application/json")
       (string? (get-in resp [:json :error]))))

(def zero-totals {:billsCents 0 :countedCents 0 :incomeCents 0 :leftoverCents 0})

(deftest create-copies-the-active-bills
  (with-system [sys (ts/temp-db-path)]
    (let [rent*    (create-bill! sys (assoc rent :payLink "https://landlord.example.com"))
          savings  (create-bill! sys (assoc rent :name "Savings" :amountCents 20000 :dueDay 5
                                            :countsTowardLeftover false))
          ins-dec  (create-bill! sys {:name "Insurance" :amountCents 90000 :kind "annual"
                                      :dueDay 20 :dueMonth 12})
          _ins-mar (create-bill! sys {:name "Car tax" :amountCents 5000 :kind "annual"
                                      :dueDay 15 :dueMonth 3})
          early    (create-bill! sys (assoc rent :name "Card" :amountCents 3000 :dueDay 28 :half "first"))
          old      (create-bill! sys (assoc rent :name "Old gym" :amountCents 2000 :dueDay 2))
          _        (http-post sys (str "/api/bills/" (:id old) "/archive"))
          resp     (http-post sys "/api/months" {:month "2026-12"})
          body     (:json resp)]
      (is (= 201 (:status resp)))
      (is (m/validate months/MonthBody body) "response matches the MonthBody schema")
      (is (= "2026-12" (:month body)))
      (testing "monthly active and the annual bill due this month; not archived, not other annual"
        (is (= #{(:id rent*) (:id savings) (:id ins-dec) (:id early)}
               (set (map :billId (all-lines body))))))
      (testing "first half lines in order, with the half kept as stored"
        (is (= ["Rent" "Savings" "Card"] (map :name (get-in body [:halves :first :lines]))))
        (is (= ["Insurance"] (map :name (get-in body [:halves :second :lines])))))
      (testing "every field is the bill's, status due"
        (let [line (first (get-in body [:halves :first :lines]))]
          (is (int? (:id line)))
          (is (= {:billId (:id rent*) :name "Rent" :amountCents 150000 :dueDay 1 :half "first"
                  :payLink "https://landlord.example.com" :countsTowardLeftover true :status "due"
                  :installment nil}
                 (dissoc line :id))))
        (is (false? (:countsTowardLeftover (second (get-in body [:halves :first :lines])))))
        (is (every? #(= "due" (:status %)) (all-lines body))))
      (testing "no earlier month, so no income; totals"
        (is (= [] (get-in body [:halves :first :income])))
        (is (= [] (get-in body [:halves :second :income])))
        (is (= {:billsCents 173000 :countedCents 153000 :incomeCents 0 :leftoverCents -153000}
               (get-in body [:halves :first :totals])))
        (is (= {:billsCents 90000 :countedCents 90000 :incomeCents 0 :leftoverCents -90000}
               (get-in body [:halves :second :totals])))
        (is (= {:billsCents 263000 :countedCents 243000 :incomeCents 0 :leftoverCents -243000}
               (:totals body))))
      (testing "GET returns the same body"
        (is (= body (:json (http-get sys "/api/months/2026-12"))))))))

(deftest create-with-no-bills-and-due-day-caps
  (with-system [sys (ts/temp-db-path)]
    (testing "no bills gives zero lines"
      (let [body (create-month! sys "2026-11")]
        (is (= [] (all-lines body)))
        (is (= zero-totals (:totals body)))))
    (create-bill! sys (assoc rent :name "End of month" :dueDay 31))
    (create-bill! sys {:name "Leap" :amountCents 100 :kind "annual" :dueDay 29 :dueMonth 2})
    (is (= [30] (map :dueDay (all-lines (create-month! sys "2027-04")))))
    (is (= {"End of month" 28 "Leap" 28}
           (into {} (map (juxt :name :dueDay) (all-lines (create-month! sys "2027-02"))))))
    (is (= {"End of month" 29 "Leap" 29}
           (into {} (map (juxt :name :dueDay) (all-lines (create-month! sys "2028-02"))))))))

(deftest editing-or-archiving-a-bill-leaves-the-month-unchanged
  (with-system [sys (ts/temp-db-path)]
    (let [b      (create-bill! sys rent)
          before (create-month! sys "2026-12")]
      (is (= 200 (:status (http-put sys (str "/api/bills/" (:id b))
                                    {:name "Rent (new)" :amountCents 175000 :kind "monthly"
                                     :dueDay 3 :half "second" :countsTowardLeftover false
                                     :payLink "https://new.example.com"}))))
      (is (= before (:json (http-get sys "/api/months/2026-12"))) "after an edit")
      (is (= 200 (:status (http-post sys (str "/api/bills/" (:id b) "/archive")))))
      (is (= before (:json (http-get sys "/api/months/2026-12"))) "after archiving"))))

(deftest duplicate-month-is-409
  (with-system [sys (ts/temp-db-path)]
    (create-bill! sys rent)
    (let [before (create-month! sys "2026-12")]
      (create-bill! sys (assoc rent :name "Phone"))
      (let [resp (http-post sys "/api/months" {:month "2026-12"})]
        (is (= 409 (:status resp)))
        (is (= {:error "budget month 2026-12 already exists"} (:json resp))))
      (is (= before (:json (http-get sys "/api/months/2026-12"))) "nothing changed")
      (is (= ["2026-12"] (get-in (http-get sys "/api/months") [:json :months]))))))

(deftest bad-create-requests-are-400
  (with-system [sys (ts/temp-db-path)]
    (doseq [body [{:month "2026-13"} {:month "2026-1"} {:month "26-01"} {:month "2026-00"}
                  {:month "2026-01-01"} {:month 202601} {:month nil} {} [1 2]]]
      (testing (pr-str body)
        (let [resp (http-post sys "/api/months" body)]
          (is (= 400 (:status resp)))
          (is (json-error? resp)))))
    (testing "malformed JSON"
      (is (= 400 (:status (http-post sys "/api/months" "{nope")))))
    (testing "the error names the field"
      (is (str/includes? (get-in (http-post sys "/api/months" {:month "2026-13"}) [:json :error]) "month")))
    (is (= {:months []} (:json (http-get sys "/api/months"))) "nothing was created")))

(deftest create-is-one-transaction
  (with-system [sys (ts/temp-db-path)]
    (create-bill! sys rent)
    (create-month! sys "2026-11")
    (add-income! sys "2026-11" {:half "first" :amountCents 1000})
    (testing "a failure while storing income rolls back the month and its lines"
      (with-redefs [db.months/insert-income! (fn [& _] (throw (ex-info "disk on fire" {})))]
        (let [resp (http-post sys "/api/months" {:month "2026-12"})]
          (is (= 500 (:status resp)))))
      (is (= 404 (:status (http-get sys "/api/months/2026-12"))))
      (is (= ["2026-11"] (get-in (http-get sys "/api/months") [:json :months])))
      (let [ds (get-in sys [:database :datasource])]
        (is (= 1 (count (db.months/list-months ds))))
        (is (= 1 (count (db.months/lines-by-month ds {:budget_month_id 1}))))))
    (testing "and the month can then be created"
      (is (= 201 (:status (http-post sys "/api/months" {:month "2026-12"})))))))

(deftest get-and-list
  (with-system [sys (ts/temp-db-path)]
    (testing "404 for an absent month, 400 for a malformed one"
      (let [resp (http-get sys "/api/months/2026-12")]
        (is (= 404 (:status resp)))
        (is (= {:error "budget month not found"} (:json resp))))
      (doseq [bad ["2026-13" "2026-1" "26-01" "abc"]]
        (let [resp (http-get sys (str "/api/months/" bad))]
          (is (= 400 (:status resp)) bad)
          (is (json-error? resp) bad))))
    (testing "list, newest first"
      (is (= {:months []} (:json (http-get sys "/api/months"))))
      (doseq [ym ["2026-11" "2027-01" "2026-02" "2026-12"]]
        (create-month! sys ym))
      (let [resp (http-get sys "/api/months")]
        (is (= 200 (:status resp)))
        (is (= {:months ["2027-01" "2026-12" "2026-11" "2026-02"]} (:json resp)))))))

(deftest lines-are-sorted-in-each-half
  (with-system [sys (ts/temp-db-path)]
    (let [mk (fn [name day] (:id (create-bill! sys (assoc rent :name name :dueDay day))))
          a  (mk "water" 5)
          b  (mk "Electric" 5)
          c  (mk "Internet" 2)
          d  (mk "electric" 5)]
      (is (= [c b d a] (map :billId (get-in (create-month! sys "2026-12") [:halves :first :lines]))))
      (is (= [c b d a] (map :billId (get-in (http-get sys "/api/months/2026-12") [:json :halves :first :lines])))))))

(deftest income-is-prefilled-from-the-most-recent-earlier-month
  (with-system [sys (ts/temp-db-path)]
    (create-month! sys "2026-10")
    (add-income! sys "2026-10" {:half "first" :amountCents 1 :label "October"})
    (let [nov (create-month! sys "2026-11")
          [copied] (get-in nov [:halves :first :income])]
      (testing "the second month gets the first month's entry"
        (is (= {:half "first" :amountCents 1 :label "October"} (dissoc copied :id)))
        (is (= [] (get-in nov [:halves :second :income]))))
      (is (= 204 (:status (http-delete sys (str "/api/months/2026-11/income/" (:id copied)))))))
    (add-income! sys "2026-11" {:half "first" :amountCents 240000 :label "Paycheck 30th"})
    (add-income! sys "2026-11" {:half "second" :amountCents 250000})
    (add-income! sys "2026-11" {:half "first" :amountCents 5000 :label "Side job"})
    (let [dec (create-month! sys "2026-12")]
      (testing "each half gets the same half's entries, in order, with new ids"
        (is (= [{:half "first" :amountCents 240000 :label "Paycheck 30th"}
                {:half "first" :amountCents 5000 :label "Side job"}]
               (map #(dissoc % :id) (get-in dec [:halves :first :income]))))
        (is (= [{:half "second" :amountCents 250000 :label nil}]
               (map #(dissoc % :id) (get-in dec [:halves :second :income]))))
        (is (= {:billsCents 0 :countedCents 0 :incomeCents 495000 :leftoverCents 495000}
               (:totals dec)))))
    (testing "the copies are independent of the source month"
      (let [nov-entry (first (get-in (http-get sys "/api/months/2026-11") [:json :halves :first :income]))]
        (http-put sys (str "/api/months/2026-11/income/" (:id nov-entry)) {:amountCents 1})
        (is (= 240000 (get-in (http-get sys "/api/months/2026-12")
                              [:json :halves :first :income 0 :amountCents])))))
    (testing "a later month never counts"
      (let [sep (create-month! sys "2026-09")]
        (is (= [] (get-in sep [:halves :first :income])))
        (is (= [] (get-in sep [:halves :second :income])))))))

(deftest income-endpoints
  (with-system [sys (ts/temp-db-path)]
    (create-bill! sys (assoc rent :amountCents 100000))
    (create-month! sys "2026-12")
    (create-month! sys "2026-11")
    (let [path  "/api/months/2026-12/income"
          resp  (http-post sys path {:half "first" :amountCents 120000 :label "  Paycheck  "})
          entry (:json resp)]
      (testing "create: 201, trimmed label"
        (is (= 201 (:status resp)))
        (is (m/validate months/Income entry))
        (is (= {:half "first" :amountCents 120000 :label "Paycheck"} (dissoc entry :id))))
      (testing "a blank or missing label is null"
        (is (nil? (:label (add-income! sys "2026-12" {:half "second" :amountCents 0 :label "  "}))))
        (is (nil? (:label (add-income! sys "2026-12" {:half "second" :amountCents 5})))))
      (testing "the totals include the income"
        (let [body (:json (http-get sys "/api/months/2026-12"))]
          (is (= {:billsCents 100000 :countedCents 100000 :incomeCents 120000 :leftoverCents 20000}
                 (get-in body [:halves :first :totals])))
          (is (= {:billsCents 0 :countedCents 0 :incomeCents 5 :leftoverCents 5}
                 (get-in body [:halves :second :totals])))
          (is (= {:billsCents 100000 :countedCents 100000 :incomeCents 120005 :leftoverCents 20005}
                 (:totals body)))))
      (testing "update: 200, the half never changes"
        (let [r (http-put sys (str path "/" (:id entry)) {:amountCents 99999 :label "" :half "second"})]
          (is (= 200 (:status r)))
          (is (= {:id (:id entry) :half "first" :amountCents 99999 :label nil} (:json r)))
          (is (= -1 (get-in (http-get sys "/api/months/2026-12") [:json :halves :first :totals :leftoverCents])))))
      (testing "invalid amounts are 400"
        (doseq [bad [12.5 -1 "100" nil 5.0]]
          (let [r (http-post sys path {:half "first" :amountCents bad})]
            (is (= 400 (:status r)) (pr-str bad))
            (is (str/includes? (get-in r [:json :error] "") "amountCents")))
          (is (= 400 (:status (http-put sys (str path "/" (:id entry)) {:amountCents bad}))) (pr-str bad))))
      (testing "a missing or unknown half is 400"
        (is (= 400 (:status (http-post sys path {:amountCents 1}))))
        (is (= 400 (:status (http-post sys path {:half "third" :amountCents 1})))))
      (testing "an unknown month is 404, a malformed one 400"
        (let [r (http-post sys "/api/months/2027-05/income" {:half "first" :amountCents 1})]
          (is (= 404 (:status r)))
          (is (= {:error "budget month not found"} (:json r))))
        (is (= 404 (:status (http-put sys (str "/api/months/2027-05/income/" (:id entry)) {:amountCents 1}))))
        (is (= 404 (:status (http-delete sys (str "/api/months/2027-05/income/" (:id entry))))))
        (is (= 400 (:status (http-post sys "/api/months/2027-5/income" {:half "first" :amountCents 1})))))
      (testing "an entry of another month is 404"
        (let [put (http-put sys (str "/api/months/2026-11/income/" (:id entry)) {:amountCents 1})
              del (http-delete sys (str "/api/months/2026-11/income/" (:id entry)))]
          (is (= 404 (:status put)))
          (is (json-error? put))
          (is (= 404 (:status del)))
          (is (json-error? del)))
        (is (= 99999 (get-in (http-get sys "/api/months/2026-12") [:json :halves :first :income 0 :amountCents]))
            "the entry is untouched"))
      (testing "an unknown or non-integer id"
        (is (= 404 (:status (http-put sys (str path "/9999") {:amountCents 1}))))
        (is (= 400 (:status (http-put sys (str path "/abc") {:amountCents 1})))))
      (testing "delete: 204, the half may end with no entries"
        (let [r (http-delete sys (str path "/" (:id entry)))]
          (is (= 204 (:status r)))
          (is (str/blank? (:body r))))
        (is (= [] (get-in (http-get sys "/api/months/2026-12") [:json :halves :first :income])))
        (is (= 404 (:status (http-delete sys (str path "/" (:id entry))))) "twice is a 404")))))

(deftest every-route-has-schemas
  (let [endpoints (for [[path data] (reitit/routes (reitit/router months/routes))
                        [method m] (select-keys data [:get :post :put :patch :delete])]
                    [path method (merge (:parameters data) (:parameters m)) (:responses m)])]
    (is (= #{["/months" :get] ["/months" :post] ["/months/:ym" :get]
             ["/months/:ym/income" :post] ["/months/:ym/income/:id" :put]
             ["/months/:ym/income/:id" :delete] ["/months/:ym/lines/:id" :patch]
             ["/months/:ym/lines" :post] ["/months/:ym/lines/:id" :put]
             ["/months/:ym/lines/:id" :delete] ["/months/:ym/lines/:id/half" :put]}
           (set (map (juxt first second) endpoints))))
    (doseq [[path method params responses] endpoints]
      (testing (str method " " path)
        (is (seq responses) "has response schemas")
        (is (every? #(or (= 204 %) (some? (get-in responses [% :body]))) (keys responses)))
        (is (some? (get-in responses [400 :body])) "documents its 400")
        (when (str/includes? path ":ym")
          (is (some? (:path params)) "path has a schema")
          (is (some? (get-in responses [404 :body])) "documents its 404"))
        (when (#{:post :put :patch} method)
          (is (some? (:body params)) "body has a schema"))))))

;; --- pay run: PATCH /api/months/:ym/lines/:id -------------------------------

(defn- line-named [body name]
  (first (filter #(= name (:name %)) (all-lines body))))

(defn- line-path [ym id]
  (str "/api/months/" ym "/lines/" id))

(defn- pay-run-fixture!
  "Bills in both halves (one not counted toward leftover), income, and month
  2026-12. Returns the month body."
  [sys]
  (create-bill! sys rent)
  (create-bill! sys (assoc rent :name "Card" :amountCents 4599 :dueDay 5))
  (create-bill! sys (assoc rent :name "Savings" :amountCents 20000 :dueDay 6
                           :countsTowardLeftover false))
  (create-bill! sys (assoc rent :name "Phone" :amountCents 6000 :dueDay 20))
  (create-month! sys "2026-12")
  (add-income! sys "2026-12" {:half "first" :amountCents 250000})
  (add-income! sys "2026-12" {:half "second" :amountCents 10000})
  (:json (http-get sys "/api/months/2026-12")))

(deftest line-status-round-trip
  (with-system [sys (ts/temp-db-path)]
    (let [before (pay-run-fixture! sys)
          rent*  (line-named before "Rent")
          path   (line-path "2026-12" (:id rent*))
          step!  (fn [status]
                   (let [r (http-patch sys path {:status status})]
                     (is (= 200 (:status r)) status)
                     (is (m/validate months/Line (:json r)) "response matches the Line schema")
                     (is (= (assoc rent* :status status) (:json r)) "only the status changed")
                     (is (= status (:status (line-named (:json (http-get sys "/api/months/2026-12")) "Rent"))))))]
      (testing "due -> submitted -> paid"
        (step! "submitted")
        (step! "paid"))
      (testing "stepping back, and any status from any other"
        (step! "submitted")
        (step! "due")
        (step! "paid")
        (step! "due"))
      (testing "status never changes totals or other lines"
        (http-patch sys path {:status "paid"})
        (let [after (:json (http-get sys "/api/months/2026-12"))]
          (is (= (:totals before) (:totals after)))
          (is (= (map #(dissoc % :status) (all-lines before))
                 (map #(dissoc % :status) (all-lines after))))
          (is (= ["paid" "due" "due" "due"] (map :status (all-lines after)))))))))

(deftest line-update-sets-updated-at
  (with-system [sys (ts/temp-db-path)]
    (let [body  (pay-run-fixture! sys)
          id    (:id (line-named body "Rent"))
          ds    (get-in sys [:database :datasource])
          row   (fn [] (first (filter #(= id (:id %)) (db.months/lines-by-month ds {:budget_month_id 1}))))
          r0    (row)]
      (is (= (:created_at r0) (:updated_at r0)))
      (Thread/sleep 20)
      (is (= 200 (:status (http-patch sys (line-path "2026-12" id) {:status "submitted"}))))
      (is (pos? (compare (:updated_at (row)) (:updated_at r0))) "updated_at moved forward")
      (is (= (:created_at r0) (:created_at (row)))))))

(deftest line-amount-is-for-this-month-only
  (with-system [sys (ts/temp-db-path)]
    (let [before (pay-run-fixture! sys)
          card   (line-named before "Card")
          r      (http-patch sys (line-path "2026-12" (:id card)) {:amountCents 12345})]
      (testing "200 with the new amount, nothing else changed"
        (is (= 200 (:status r)))
        (is (m/validate months/Line (:json r)))
        (is (= (assoc card :amountCents 12345) (:json r))))
      (testing "half and month totals are recomputed"
        (is (= {:billsCents 174599 :countedCents 154599 :incomeCents 250000 :leftoverCents 95401}
               (get-in before [:halves :first :totals])))
        (let [after (:json (http-get sys "/api/months/2026-12"))]
          (is (= 12345 (:amountCents (line-named after "Card"))))
          (is (= {:billsCents 182345 :countedCents 162345 :incomeCents 250000 :leftoverCents 87655}
                 (get-in after [:halves :first :totals])))
          (is (= (get-in before [:halves :second :totals]) (get-in after [:halves :second :totals])))
          (is (= {:billsCents 188345 :countedCents 168345 :incomeCents 260000 :leftoverCents 91655}
                 (:totals after)))))
      (testing "a line not counted toward leftover changes billsCents only"
        (let [savings (line-named before "Savings")]
          (is (= 200 (:status (http-patch sys (line-path "2026-12" (:id savings)) {:amountCents 0}))))
          (is (= {:billsCents 162345 :countedCents 162345 :incomeCents 250000 :leftoverCents 87655}
                 (get-in (http-get sys "/api/months/2026-12") [:json :halves :first :totals])))))
      (testing "the source bill keeps its default amount"
        (let [bills (get-in (http-get sys "/api/bills") [:json :bills])]
          (is (= 4599 (:amountCents (first (filter #(= (:billId card) (:id %)) bills)))))
          (is (= 20000 (:amountCents (first (filter #(= "Savings" (:name %)) bills)))))))
      (testing "a budget month created later copies the default amount"
        (let [jan (create-month! sys "2027-01")]
          (is (= 4599 (:amountCents (line-named jan "Card"))))
          (is (= 20000 (:amountCents (line-named jan "Savings"))))))
      (testing "other months are untouched"
        (is (= 4599 (:amountCents (line-named (:json (http-get sys "/api/months/2027-01")) "Card"))))))))

(deftest line-status-and-amount-together
  (with-system [sys (ts/temp-db-path)]
    (let [card (line-named (pay-run-fixture! sys) "Card")
          r    (http-patch sys (line-path "2026-12" (:id card)) {:status "submitted" :amountCents 777})]
      (is (= 200 (:status r)))
      (is (= (assoc card :status "submitted" :amountCents 777) (:json r)))
      (is (= (:json r) (line-named (:json (http-get sys "/api/months/2026-12")) "Card"))))))

(deftest unknown-keys-are-ignored
  (with-system [sys (ts/temp-db-path)]
    (let [card (line-named (pay-run-fixture! sys) "Card")
          r    (http-patch sys (line-path "2026-12" (:id card))
                           {:status "paid" :name "Hacked" :half "second" :dueDay 30
                            :payLink "https://evil.example.com" :countsTowardLeftover false
                            :billId 99 :id 1234})]
      (is (= 200 (:status r)))
      (is (= (assoc card :status "paid") (:json r)))
      (is (= (assoc card :status "paid") (line-named (:json (http-get sys "/api/months/2026-12")) "Card"))))))

(deftest bad-line-patches-are-400
  (with-system [sys (ts/temp-db-path)]
    (let [before (pay-run-fixture! sys)
          card   (line-named before "Card")
          path   (line-path "2026-12" (:id card))]
      (doseq [body [{:status "cleared"} {:status ""} {:status 1} {:status nil} {:status "PAID"}
                    {:amountCents -1} {:amountCents 12.5} {:amountCents "100"} {:amountCents nil}
                    {:amountCents 5.0} {:status "paid" :amountCents -1} {:status "nope" :amountCents 1}
                    {} {:name "Card 2"} {:half "second" :dueDay 3} [1 2] "\"paid\""]]
        (testing (pr-str body)
          (let [r (http-patch sys path body)]
            (is (= 400 (:status r)))
            (is (json-error? r)))))
      (testing "malformed JSON"
        (is (= 400 (:status (http-patch sys path "{nope")))))
      (testing "the errors name the field"
        (is (str/includes? (get-in (http-patch sys path {:status "cleared"}) [:json :error]) "status"))
        (is (str/includes? (get-in (http-patch sys path {:amountCents -1}) [:json :error]) "amountCents"))
        (is (str/includes? (get-in (http-patch sys path {}) [:json :error]) "status or amountCents")))
      (testing "a malformed ym or id"
        (let [r (http-patch sys (line-path "2026-13" (:id card)) {:status "paid"})]
          (is (= 400 (:status r)))
          (is (json-error? r)))
        (is (= 400 (:status (http-patch sys "/api/months/2026-12/lines/abc" {:status "paid"})))))
      (is (= before (:json (http-get sys "/api/months/2026-12"))) "nothing changed"))))

(deftest line-patch-404s
  (with-system [sys (ts/temp-db-path)]
    (let [dec  (pay-run-fixture! sys)
          card (line-named dec "Card")
          nov  (create-month! sys "2026-11")]
      (testing "a month that is not stored"
        (let [r (http-patch sys (line-path "2027-05" (:id card)) {:status "paid"})]
          (is (= 404 (:status r)))
          (is (= {:error "budget month not found"} (:json r)))))
      (testing "an unknown line"
        (let [r (http-patch sys (line-path "2026-12" 9999) {:status "paid"})]
          (is (= 404 (:status r)))
          (is (= {:error "budget line not found"} (:json r)))))
      (testing "a line of another month"
        (let [r (http-patch sys (line-path "2026-11" (:id card)) {:status "paid" :amountCents 1})]
          (is (= 404 (:status r)))
          (is (= {:error "budget line not found"} (:json r))))
        (let [nov-card (line-named nov "Card")
              r        (http-patch sys (line-path "2026-12" (:id nov-card)) {:status "paid"})]
          (is (= 404 (:status r)))
          (is (= {:error "budget line not found"} (:json r)))))
      (is (= dec (:json (http-get sys "/api/months/2026-12"))) "December unchanged")
      (is (= nov (:json (http-get sys "/api/months/2026-11"))) "November unchanged"))))

(deftest months-migration-rolls-back
  (with-system [sys (ts/temp-db-path)]
    (let [ds         (get-in sys [:database :datasource])
          store      (ragtime-jdbc/sql-database ds)
          migrations (ragtime-jdbc/load-resources "migrations")
          index      (ragtime/into-index migrations)
          tables     ["budget_months" "budget_lines" "income_entries"]]
      (doseq [t tables]
        (is (= 1 (:n (db/table-exists ds {:name t}))) t))
      ;; 004-installment-loans comes after 003-budget-months; roll both back.
      (ragtime/rollback-last store index 2)
      (doseq [t tables]
        (is (= 0 (:n (db/table-exists ds {:name t}))) (str "down drops " t)))
      (is (= 1 (:n (db/table-exists ds {:name "bills"}))) "and leaves bills"))))

;; --- month edits: one-off lines and moving a line ----------------------------

(defn- lines-path [ym] (str "/api/months/" ym "/lines"))

(defn- half-path [ym id] (str (line-path ym id) "/half"))

(defn- add-one-off! [sys ym body]
  (let [resp (http-post sys (lines-path ym) body)]
    (assert (= 201 (:status resp)) (pr-str resp))
    (:json resp)))

(defn- month-body [sys ym]
  (:json (http-get sys (str "/api/months/" ym))))

(defn- error-starts-with? [resp field]
  (and (= 400 (:status resp))
       (json-error? resp)
       (str/starts-with? (get-in resp [:json :error]) (str field ":"))))

(deftest create-one-off
  (with-system [sys (ts/temp-db-path)]
    (let [before (pay-run-fixture! sys)
          r      (http-post sys (lines-path "2026-12")
                            {:half "second" :name "  Birthday gift " :amountCents 2500 :dueDay 18
                             :payLink "  https://shop.example.com/pay "})]
      (testing "201 with the new Line: no bill, status due, trimmed"
        (is (= 201 (:status r)))
        (is (m/validate months/Line (:json r)))
        (is (int? (get-in r [:json :id])))
        (is (= {:billId nil :name "Birthday gift" :amountCents 2500 :dueDay 18 :half "second"
                :payLink "https://shop.example.com/pay" :countsTowardLeftover true :status "due"
                :installment nil}
               (dissoc (:json r) :id))))
      (testing "it is listed in its half and the totals include it"
        (let [after (month-body sys "2026-12")]
          (is (m/validate months/MonthBody after))
          (is (= (:json r) (line-named after "Birthday gift")))
          (is (= ["Birthday gift" "Phone"] (map :name (get-in after [:halves :second :lines]))))
          (is (= (get-in before [:halves :first :totals]) (get-in after [:halves :first :totals])))
          (is (= {:billsCents 8500 :countedCents 8500 :incomeCents 10000 :leftoverCents 1500}
                 (get-in after [:halves :second :totals])))
          (is (= (+ 2500 (get-in before [:totals :billsCents])) (get-in after [:totals :billsCents])))))
      (testing "defaults: due day is the half's first day, counts toward leftover, blank pay link is null"
        (let [a (add-one-off! sys "2026-12" {:half "first" :name "A" :amountCents 1})
              b (add-one-off! sys "2026-12" {:half "second" :name "B" :amountCents 1 :dueDay nil
                                             :payLink "   " :countsTowardLeftover false})]
          (is (= [1 true nil] ((juxt :dueDay :countsTowardLeftover :payLink) a)))
          (is (= [15 false nil] ((juxt :dueDay :countsTowardLeftover :payLink) b)))
          (is (= b (line-named (month-body sys "2026-12") "B")))))
      (testing "status, billId and id in the body are ignored"
        (let [c (add-one-off! sys "2026-12" {:half "first" :name "C" :amountCents 1
                                             :status "paid" :billId 1 :id 1})]
          (is (= "due" (:status c)))
          (is (nil? (:billId c)))
          (is (not= 1 (:id c))))))))

(deftest one-off-counts-toward-leftover-only-when-flagged
  (with-system [sys (ts/temp-db-path)]
    (let [before (get-in (pay-run-fixture! sys) [:halves :first :totals])]
      (add-one-off! sys "2026-12" {:half "first" :name "Counted" :amountCents 1000})
      (add-one-off! sys "2026-12" {:half "first" :name "Not counted" :amountCents 300
                                   :countsTowardLeftover false})
      (is (= {:billsCents    (+ (:billsCents before) 1300)
              :countedCents  (+ (:countedCents before) 1000)
              :incomeCents   (:incomeCents before)
              :leftoverCents (- (:leftoverCents before) 1000)}
             (get-in (month-body sys "2026-12") [:halves :first :totals]))))))

(deftest bad-one-off-creates-are-400
  (with-system [sys (ts/temp-db-path)]
    (create-month! sys "2027-04")
    (create-month! sys "2027-02")
    (create-month! sys "2028-02")
    (let [ok {:half "first" :name "Gift" :amountCents 100}]
      (doseq [[field ym body] [["half" "2027-04" (dissoc ok :half)]
                               ["half" "2027-04" (assoc ok :half "third")]
                               ["half" "2027-04" (assoc ok :half nil)]
                               ["name" "2027-04" (assoc ok :name "")]
                               ["name" "2027-04" (assoc ok :name "   ")]
                               ["name" "2027-04" (dissoc ok :name)]
                               ["amountCents" "2027-04" (assoc ok :amountCents -1)]
                               ["amountCents" "2027-04" (assoc ok :amountCents 12.5)]
                               ["amountCents" "2027-04" (assoc ok :amountCents 5.0)]
                               ["amountCents" "2027-04" (assoc ok :amountCents "100")]
                               ["amountCents" "2027-04" (dissoc ok :amountCents)]
                               ["dueDay" "2027-04" (assoc ok :dueDay 0)]
                               ["dueDay" "2027-04" (assoc ok :dueDay 31)]
                               ["dueDay" "2027-04" (assoc ok :dueDay 2.5)]
                               ["dueDay" "2027-02" (assoc ok :dueDay 29)]
                               ["dueDay" "2028-02" (assoc ok :dueDay 30)]
                               ["payLink" "2027-04" (assoc ok :payLink "ftp://x.example.com")]
                               ["payLink" "2027-04" (assoc ok :payLink "example.com")]
                               ["payLink" "2027-04" (assoc ok :payLink "https://")]]]
        (testing (str ym " " (pr-str body))
          (is (error-starts-with? (http-post sys (lines-path ym) body) field)))))
    (testing "the last day of the month is fine"
      (is (= 30 (:dueDay (add-one-off! sys "2027-04" {:half "second" :name "X" :amountCents 1 :dueDay 30}))))
      (is (= 29 (:dueDay (add-one-off! sys "2028-02" {:half "second" :name "X" :amountCents 1 :dueDay 29})))))
    (testing "a body that is not an object, and malformed JSON"
      (is (= 400 (:status (http-post sys (lines-path "2027-04") [1 2]))))
      (is (= 400 (:status (http-post sys (lines-path "2027-04") "{nope")))))
    (testing "only the two valid ones were stored"
      (is (= [] (all-lines (month-body sys "2027-02"))))
      (is (= ["X"] (map :name (all-lines (month-body sys "2027-04"))))))
    (testing "a month that is not stored is 404, a malformed one 400"
      (let [r (http-post sys (lines-path "2027-05") {:half "first" :name "Gift" :amountCents 1})]
        (is (= 404 (:status r)))
        (is (= {:error "budget month not found"} (:json r))))
      (is (= 400 (:status (http-post sys (lines-path "2027-13") {:half "first" :name "Gift" :amountCents 1})))))))

(deftest edit-one-off
  (with-system [sys (ts/temp-db-path)]
    (let [dec  (pay-run-fixture! sys)
          gift (add-one-off! sys "2026-12" {:half "second" :name "Gift" :amountCents 2500 :dueDay 18
                                            :payLink "https://shop.example.com"})
          path (line-path "2026-12" (:id gift))]
      (http-patch sys path {:status "submitted"})
      (testing "200 with every editable field replaced; status and half in the body ignored"
        (let [r (http-put sys path {:name " Gift card " :amountCents 4000 :dueDay 20
                                    :payLink "" :countsTowardLeftover false
                                    :status "paid" :half "first"})]
          (is (= 200 (:status r)))
          (is (m/validate months/Line (:json r)))
          (is (= {:id (:id gift) :billId nil :name "Gift card" :amountCents 4000 :dueDay 20
                  :half "second" :payLink nil :countsTowardLeftover false :status "submitted"
                  :installment nil}
                 (:json r)))
          (is (= (:json r) (line-named (month-body sys "2026-12") "Gift card")))))
      (testing "omitted optional fields take the create defaults; dueDay the current half's first day"
        (let [r (http-put sys path {:name "Gift" :amountCents 100})]
          (is (= 200 (:status r)))
          (is (= [15 true nil "second"] ((juxt :dueDay :countsTowardLeftover :payLink :half) (:json r))))))
      (testing "the same rules as create"
        (doseq [[field body] [["name" {:name " " :amountCents 1}]
                              ["amountCents" {:name "Gift" :amountCents -5}]
                              ["dueDay" {:name "Gift" :amountCents 1 :dueDay 32}]
                              ["payLink" {:name "Gift" :amountCents 1 :payLink "mailto:a@b.c"}]]]
          (testing (pr-str body)
            (is (error-starts-with? (http-put sys path body) field))))
        (is (= 100 (:amountCents (line-named (month-body sys "2026-12") "Gift"))) "nothing changed"))
      (testing "a copied line is 409 and unchanged"
        (let [rent* (line-named dec "Rent")
              r     (http-put sys (line-path "2026-12" (:id rent*)) {:name "Hacked" :amountCents 1})]
          (is (= 409 (:status r)))
          (is (json-error? r))
          (is (= rent* (line-named (month-body sys "2026-12") "Rent")))))
      (testing "an unknown line, a line of another month, a month not stored"
        (create-month! sys "2026-11")
        (doseq [p [(line-path "2026-12" 9999) (line-path "2026-11" (:id gift))]]
          (let [r (http-put sys p {:name "X" :amountCents 1})]
            (is (= 404 (:status r)) p)
            (is (= {:error "budget line not found"} (:json r)))))
        (is (= {:error "budget month not found"}
               (:json (http-put sys (line-path "2027-05" (:id gift)) {:name "X" :amountCents 1}))))))))

(deftest delete-one-off
  (with-system [sys (ts/temp-db-path)]
    (let [dec    (pay-run-fixture! sys)
          gift   (add-one-off! sys "2026-12" {:half "first" :name "Gift" :amountCents 2500})
          path   (line-path "2026-12" (:id gift))]
      (testing "a copied line is 409 and remains"
        (let [r (http-delete sys (line-path "2026-12" (:id (line-named dec "Rent"))))]
          (is (= 409 (:status r)))
          (is (json-error? r))
          (is (some? (line-named (month-body sys "2026-12") "Rent")))))
      (testing "a one-off of another month is 404"
        (create-month! sys "2026-11")
        (is (= 404 (:status (http-delete sys (line-path "2026-11" (:id gift))))))
        (is (some? (line-named (month-body sys "2026-12") "Gift"))))
      (testing "a one-off is 204 and gone, and the totals drop back"
        (let [r (http-delete sys path)]
          (is (= 204 (:status r)))
          (is (str/blank? (:body r))))
        (is (nil? (line-named (month-body sys "2026-12") "Gift")))
        (is (= dec (month-body sys "2026-12"))))
      (testing "twice, or an unknown line, is 404"
        (is (= 404 (:status (http-delete sys path))))
        (is (= {:error "budget line not found"} (:json (http-delete sys (line-path "2026-12" 9999)))))))))

(deftest patch-works-on-a-one-off
  (with-system [sys (ts/temp-db-path)]
    (pay-run-fixture! sys)
    (let [gift (add-one-off! sys "2026-12" {:half "first" :name "Gift" :amountCents 2500})
          path (line-path "2026-12" (:id gift))
          r    (http-patch sys path {:status "paid" :amountCents 3000})]
      (is (= 200 (:status r)))
      (is (= (assoc gift :status "paid" :amountCents 3000) (:json r)))
      (is (= (:json r) (line-named (month-body sys "2026-12") "Gift")))
      (testing "PATCH still strips name, half and dueDay"
        (is (= 200 (:status (http-patch sys path {:status "due" :name "X" :half "second" :dueDay 9}))))
        (is (= (assoc gift :amountCents 3000) (line-named (month-body sys "2026-12") "Gift")))))))

(deftest move-a-line-to-the-other-half
  (with-system [sys (ts/temp-db-path)]
    (let [before (pay-run-fixture! sys)
          rent*  (line-named before "Rent")
          path   (half-path "2026-12" (:id rent*))]
      (http-patch sys (line-path "2026-12" (:id rent*)) {:status "submitted"})
      (testing "200 with only the half changed"
        (let [r (http-put sys path {:half "second"})]
          (is (= 200 (:status r)))
          (is (m/validate months/Line (:json r)))
          (is (= (assoc rent* :half "second" :status "submitted") (:json r)))))
      (testing "GET lists it in its new half; both halves' totals move, the month total does not"
        (let [after (month-body sys "2026-12")]
          (is (= ["Card" "Savings"] (map :name (get-in after [:halves :first :lines]))))
          (is (= ["Rent" "Phone"] (map :name (get-in after [:halves :second :lines]))))
          (is (= {:billsCents 24599 :countedCents 4599 :incomeCents 250000 :leftoverCents 245401}
                 (get-in after [:halves :first :totals])))
          (is (= {:billsCents 156000 :countedCents 156000 :incomeCents 10000 :leftoverCents -146000}
                 (get-in after [:halves :second :totals])))
          (is (= (:totals before) (:totals after)))))
      (testing "moving to the half it is already in changes nothing"
        (let [ds    (get-in sys [:database :datasource])
              row   (fn [] (first (filter #(= (:id rent*) (:id %))
                                          (db.months/lines-by-month ds {:budget_month_id 1}))))
              r0    (row)
              r     (http-put sys path {:half "second"})]
          (is (= 200 (:status r)))
          (is (= (assoc rent* :half "second" :status "submitted") (:json r)))
          (is (= r0 (row)) "the row, updated_at included, is untouched")))
      (testing "and back"
        (is (= "first" (get-in (http-put sys path {:half "first"}) [:json :half])))
        (is (= (get-in before [:halves :first :totals])
               (get-in (month-body sys "2026-12") [:halves :first :totals]))))
      (testing "a one-off moves too"
        (let [gift (add-one-off! sys "2026-12" {:half "first" :name "Gift" :amountCents 2500})
              r    (http-put sys (half-path "2026-12" (:id gift)) {:half "second"})]
          (is (= 200 (:status r)))
          (is (= (assoc gift :half "second") (:json r)) "due day and every other field unchanged"))))))

(deftest a-move-never-changes-the-bill
  (with-system [sys (ts/temp-db-path)]
    (let [bill   (create-bill! sys rent)
          dec    (create-month! sys "2026-12")
          line   (line-named dec "Rent")]
      (is (= 200 (:status (http-put sys (half-path "2026-12" (:id line)) {:half "second"}))))
      (testing "GET /api/bills shows the same half"
        (is (= "first" (:half (first (get-in (http-get sys "/api/bills") [:json :bills])))))
        (is (= bill (:json (http-get sys (str "/api/bills/" (:id bill)))))))
      (testing "the next month copies the bill into its own half"
        (let [jan (create-month! sys "2027-01")]
          (is (= ["Rent"] (map :name (get-in jan [:halves :first :lines]))))
          (is (= [] (get-in jan [:halves :second :lines])))))
      (testing "December keeps the move"
        (is (= ["Rent"] (map :name (get-in (month-body sys "2026-12") [:halves :second :lines]))))))))

(deftest bad-moves
  (with-system [sys (ts/temp-db-path)]
    (let [before (pay-run-fixture! sys)
          id     (:id (line-named before "Rent"))]
      (doseq [body [{} {:half "third"} {:half nil} {:half "FIRST"} [1 2]]]
        (testing (pr-str body)
          (let [r (http-put sys (half-path "2026-12" id) body)]
            (is (= 400 (:status r)))
            (is (json-error? r))
            (when (map? body) (is (error-starts-with? r "half"))))))
      (testing "unknown line, line of another month, month not stored, malformed month"
        (create-month! sys "2026-11")
        (is (= {:error "budget line not found"}
               (:json (http-put sys (half-path "2026-12" 9999) {:half "first"}))))
        (is (= 404 (:status (http-put sys (half-path "2026-11" id) {:half "second"}))))
        (is (= {:error "budget month not found"}
               (:json (http-put sys (half-path "2027-05" id) {:half "first"}))))
        (is (= 400 (:status (http-put sys (half-path "2026-13" id) {:half "first"})))))
      (is (= before (month-body sys "2026-12")) "nothing changed"))))

(deftest one-offs-are-never-copied
  (with-system [sys (ts/temp-db-path)]
    (create-bill! sys rent)
    (create-month! sys "2026-12")
    (add-one-off! sys "2026-12" {:half "first" :name "Gift" :amountCents 2500})
    (add-one-off! sys "2026-12" {:half "second" :name "Repair" :amountCents 9000})
    (let [jan (create-month! sys "2027-01")]
      (is (= ["Rent"] (map :name (all-lines jan))))
      (is (every? some? (map :billId (all-lines jan)))))))

;; --- installment loans -----------------------------------------------------------

(def car-loan
  {:name "Car loan" :amountCents 12000 :kind "installment" :dueDay 31
   :remainingBalanceCents 420000 :endDate "2027-03-10"
   :payLink "https://lender.example.com/pay"})

(defn- bill-balance [sys id]
  (get-in (http-get sys (str "/api/bills/" id)) [:json :remainingBalanceCents]))

(deftest installment-copy-rule
  (with-system [sys (ts/temp-db-path)]
    (let [loan     (create-bill! sys car-loan)
          paid-off (create-bill! sys (assoc car-loan :name "Card paydown" :remainingBalanceCents 0
                                            :dueDay 20 :endDate "2027-12-31"))
          old      (create-bill! sys (assoc car-loan :name "Old loan" :endDate "2030-01-01"))
          _        (http-post sys (str "/api/bills/" (:id old) "/archive"))
          feb      (create-month! sys "2027-02")
          mar      (create-month! sys "2027-03")
          apr      (create-month! sys "2027-04")]
      (testing "copied on or before the end month, with the line built like a monthly line"
        (is (m/validate months/MonthBody feb))
        (is (= {:billId (:id loan) :name "Car loan" :amountCents 12000 :dueDay 28 :half "second"
                :payLink "https://lender.example.com/pay" :countsTowardLeftover true :status "due"
                :installment {:paymentCents 12000 :balanceAfterCents 408000 :capped false}}
               (dissoc (line-named feb "Car loan") :id)))
        (is (some? (line-named mar "Car loan")) "copied into the end month")
        (is (nil? (line-named apr "Car loan")) "not into the month after"))
      (testing "a balance of 0 does not stop the copy"
        (is (= {:paymentCents 0 :balanceAfterCents 0 :capped true}
               (:installment (line-named apr "Card paydown")))))
      (testing "archived installment bills are never copied"
        (is (not-any? #(= (:id old) (:billId %)) (concat (all-lines feb) (all-lines mar) (all-lines apr)))))
      (testing "the end date is the bill's: changing it changes later copies only"
        (http-put sys (str "/api/bills/" (:id loan)) (assoc car-loan :half "second" :endDate "2027-05-01"))
        (is (some? (line-named (create-month! sys "2027-05") "Car loan")))
        (is (nil? (line-named (month-body sys "2027-04") "Car loan")))
        (is (some? (line-named (month-body sys "2027-05") "Card paydown")))))))

(defn- loan-fixture!
  "Rent (monthly), a car loan (installment, balance `balance`), month 2027-01
  with income in both halves, and a one-off. Returns {:loan bill :month body}."
  [sys balance]
  (create-bill! sys rent)
  (let [loan (create-bill! sys (assoc car-loan :remainingBalanceCents balance))]
    (create-month! sys "2027-01")
    (add-income! sys "2027-01" {:half "first" :amountCents 200000})
    (add-income! sys "2027-01" {:half "second" :amountCents 20000})
    (add-one-off! sys "2027-01" {:half "second" :name "Gift" :amountCents 3000})
    {:loan loan :month (month-body sys "2027-01")}))

(deftest paying-an-installment-line-lowers-the-balance
  (with-system [sys (ts/temp-db-path)]
    (let [{:keys [loan month]} (loan-fixture! sys 420000)
          line  (line-named month "Car loan")
          path  (line-path "2027-01" (:id line))
          patch (fn [body] (http-patch sys path body))]
      (is (= {:paymentCents 12000 :balanceAfterCents 408000 :capped false} (:installment line)))
      (testing "due -> submitted does not touch the balance"
        (let [r (patch {:status "submitted"})]
          (is (= 200 (:status r)))
          (is (m/validate months/Line (:json r)))
          (is (= 420000 (bill-balance sys (:id loan))))))
      (testing "submitted -> paid lowers it by the line's amount"
        (let [r (patch {:status "paid"})]
          (is (= 200 (:status r)))
          (is (m/validate months/Line (:json r)))
          (is (= {:paymentCents 12000 :balanceAfterCents 408000 :capped false}
                 (get-in r [:json :installment])))
          (is (= 408000 (bill-balance sys (:id loan))))
          (is (= (:json r) (line-named (month-body sys "2027-01") "Car loan")) "GET agrees")))
      (testing "paid -> paid changes nothing"
        (is (= 200 (:status (patch {:status "paid"}))))
        (is (= 408000 (bill-balance sys (:id loan)))))
      (testing "paid -> submitted restores it"
        (let [r (patch {:status "submitted"})]
          (is (= 420000 (bill-balance sys (:id loan))))
          (is (= {:paymentCents 12000 :balanceAfterCents 408000 :capped false}
                 (get-in r [:json :installment])))))
      (testing "pay again, then paid -> due restores it too"
        (patch {:status "paid"})
        (is (= 408000 (bill-balance sys (:id loan))) "pay, step back, pay = one payment")
        (patch {:status "due"})
        (is (= 420000 (bill-balance sys (:id loan)))))
      (testing "due -> paid directly"
        (patch {:status "paid"})
        (is (= 408000 (bill-balance sys (:id loan))))))))

(deftest a-paid-line-keeps-its-figures-while-the-balance-moves-on
  (with-system [sys (ts/temp-db-path)]
    (let [{:keys [loan]} (loan-fixture! sys 420000)
          jan  (line-named (month-body sys "2027-01") "Car loan")
          feb  (line-named (create-month! sys "2027-02") "Car loan")]
      (http-patch sys (line-path "2027-01" (:id jan)) {:status "paid"})
      (is (= {:paymentCents 12000 :balanceAfterCents 396000 :capped false}
             (get-in (http-patch sys (line-path "2027-02" (:id feb)) {:status "paid"}) [:json :installment])))
      (is (= 396000 (bill-balance sys (:id loan))))
      (testing "January still shows the balance stored when it was paid"
        (is (= {:paymentCents 12000 :balanceAfterCents 408000 :capped false}
               (:installment (line-named (month-body sys "2027-01") "Car loan")))))
      (testing "an unpaid line in a third month shows the figures against today's balance"
        (is (= {:paymentCents 12000 :balanceAfterCents 384000 :capped false}
               (:installment (line-named (create-month! sys "2027-03") "Car loan"))))))))

(deftest capped-payment
  (with-system [sys (ts/temp-db-path)]
    (let [{:keys [loan month]} (loan-fixture! sys 5000)
          line (line-named month "Car loan")
          path (line-path "2027-01" (:id line))]
      (is (= {:paymentCents 5000 :balanceAfterCents 0 :capped true} (:installment line))
          "before paying, the line says the payment is capped")
      (let [r (http-patch sys path {:status "paid"})]
        (is (= {:paymentCents 5000 :balanceAfterCents 0 :capped true} (get-in r [:json :installment])))
        (is (= 12000 (get-in r [:json :amountCents])) "the line's amount is not changed by the cap"))
      (is (= 0 (bill-balance sys (:id loan))) "never below zero")
      (testing "totals and leftover use the line's amount, not the capped payment"
        (let [body (month-body sys "2027-01")]
          (is (= {:billsCents 15000 :countedCents 15000 :incomeCents 20000 :leftoverCents 5000}
                 (get-in body [:halves :second :totals])))))
      (http-patch sys path {:status "submitted"})
      (is (= 5000 (bill-balance sys (:id loan))) "stepping back restores 5,000"))))

(deftest amount-change-on-a-paid-installment-line
  (with-system [sys (ts/temp-db-path)]
    (let [{:keys [loan month]} (loan-fixture! sys 420000)
          path (line-path "2027-01" (:id (line-named month "Car loan")))]
      (http-patch sys path {:status "paid"})
      (let [before (month-body sys "2027-01")]
        (doseq [body [{:amountCents 13000} {:amountCents 13000 :status "paid"}]]
          (testing (pr-str body)
            (let [r (http-patch sys path body)]
              (is (= 409 (:status r)))
              (is (= {:error "step the line back from paid before changing its amount"} (:json r))))
            (is (= before (month-body sys "2027-01")) "nothing changed")
            (is (= 408000 (bill-balance sys (:id loan)))))))
      (testing "the same amount while paid changes nothing and is fine"
        (is (= 200 (:status (http-patch sys path {:amountCents 12000}))))
        (is (= 408000 (bill-balance sys (:id loan)))))
      (testing "step back and a new amount together: step back first, then the amount"
        (let [r (http-patch sys path {:status "submitted" :amountCents 13000})]
          (is (= 200 (:status r)))
          (is (= 13000 (get-in r [:json :amountCents])))
          (is (= 420000 (bill-balance sys (:id loan))) "the old 12,000 came back")))
      (testing "to paid with an amount: the amount first, then the payment"
        (let [r (http-patch sys path {:status "paid" :amountCents 14000})]
          (is (= 200 (:status r)))
          (is (= {:paymentCents 14000 :balanceAfterCents 406000 :capped false}
                 (get-in r [:json :installment])))
          (is (= 406000 (bill-balance sys (:id loan)))))))))

(deftest other-lines-never-touch-a-bill
  (with-system [sys (ts/temp-db-path)]
    (let [{:keys [month]} (loan-fixture! sys 420000)
          bills-before (:json (http-get sys "/api/bills?includeArchived=true"))]
      (doseq [name ["Rent" "Gift"]
              :let [path (line-path "2027-01" (:id (line-named month name)))]
              status ["submitted" "paid" "due" "paid" "submitted"]]
        (let [r (http-patch sys path {:status status})]
          (is (= 200 (:status r)))
          (is (nil? (get-in r [:json :installment])) name)))
      (is (= bills-before (:json (http-get sys "/api/bills?includeArchived=true"))) "every bill unchanged")
      (testing "amount changes on paid monthly and one-off lines still work"
        (is (= 200 (:status (http-patch sys (line-path "2027-01" (:id (line-named month "Rent")))
                                        {:amountCents 1}))))))))

(deftest archived-installment-bill-lines-keep-their-figures
  (with-system [sys (ts/temp-db-path)]
    (let [{:keys [loan month]} (loan-fixture! sys 420000)
          path (line-path "2027-01" (:id (line-named month "Car loan")))]
      (http-post sys (str "/api/bills/" (:id loan) "/archive"))
      (is (= {:paymentCents 12000 :balanceAfterCents 408000 :capped false}
             (:installment (line-named (month-body sys "2027-01") "Car loan"))))
      (http-patch sys path {:status "paid"})
      (is (= 408000 (bill-balance sys (:id loan))) "paying still lowers the archived bill's balance"))))

(deftest line-responses-carry-installment
  (with-system [sys (ts/temp-db-path)]
    (let [{:keys [month]} (loan-fixture! sys 420000)
          line (line-named month "Car loan")
          r    (http-put sys (half-path "2027-01" (:id line)) {:half "first"})]
      (is (= 200 (:status r)))
      (is (m/validate months/Line (:json r)))
      (is (= (:installment line) (get-in r [:json :installment])) "moving a line")
      (is (= (:json r) (:json (http-put sys (half-path "2027-01" (:id line)) {:half "first"})))
          "moving to the half it is in")
      (is (nil? (get-in (http-post sys (lines-path "2027-01") {:half "first" :name "X" :amountCents 1})
                        [:json :installment]))
          "a new one-off"))))

(deftest balance-and-status-change-in-one-transaction
  (with-system [sys (ts/temp-db-path)]
    (let [{:keys [loan month]} (loan-fixture! sys 420000)
          path (line-path "2027-01" (:id (line-named month "Car loan")))]
      (doseq [[desc target] [["the line's figures fail" #'db.months/update-line-balance!]
                             ["the bill's balance fails" #'db.bills/update-bill-balance!]]]
        (testing desc
          (with-redefs-fn {target (fn [& _] (throw (ex-info "disk on fire" {})))}
            (fn []
              (is (= 500 (:status (http-patch sys path {:status "paid"}))))))
          (is (= month (month-body sys "2027-01")) "the status change rolled back")
          (is (= 420000 (bill-balance sys (:id loan))) "the balance rolled back")))
      (testing "and the payment then works"
        (is (= 200 (:status (http-patch sys path {:status "paid"}))))
        (is (= 408000 (bill-balance sys (:id loan))))))))

(deftest installment-migration-is-additive-and-rolls-back
  (with-system [sys (ts/temp-db-path)]
    (let [ds         (get-in sys [:database :datasource])
          store      (ragtime-jdbc/sql-database ds)
          migrations (ragtime-jdbc/load-resources "migrations")
          index      (ragtime/into-index migrations)
          columns    (fn [t] (set (map :name (ts/column-names ds {:table t}))))
          bill-cols  #{"remaining_balance_cents" "end_date"}
          line-cols  #{"balance_applied_cents" "balance_after_cents"}
          bills-before (columns "bills")
          lines-before (columns "budget_lines")]
      (is (every? bills-before bill-cols))
      (is (every? lines-before line-cols))
      (create-bill! sys car-loan)
      (create-month! sys "2027-01")
      (ragtime/rollback-last store index 1)
      (testing "down drops only the four new columns and keeps the data"
        (is (= (apply disj bills-before bill-cols) (columns "bills")))
        (is (= (apply disj lines-before line-cols) (columns "budget_lines")))
        (is (= 1 (count (db.history/all-lines ds))) "the line is still there")
        (is (= 1 (count (db.bills/list-bills ds {:include-archived 1}))) "and the bill")))))

;; --- 0012: zero amounts -------------------------------------------------------------

(deftest a-line-amount-can-go-to-zero-and-back
  (with-system [sys (ts/temp-db-path)]
    (let [before  (pay-run-fixture! sys)
          card    (line-named before "Card")
          path    (line-path "2026-12" (:id card))
          first-t (fn [body] (get-in body [:halves :first :totals]))]
      (is (= {:billsCents 174599 :countedCents 154599 :incomeCents 250000 :leftoverCents 95401}
             (first-t before)))
      (testing "PATCH {amountCents 0} is 200 with 0, nothing else changed"
        (let [r (http-patch sys path {:amountCents 0})]
          (is (= 200 (:status r)))
          (is (m/validate months/Line (:json r)))
          (is (= (assoc card :amountCents 0) (:json r)))))
      (testing "GET shows 0; billsCents and countedCents drop by 4599, leftover rises by 4599"
        (let [after (month-body sys "2026-12")]
          (is (= 0 (:amountCents (line-named after "Card"))))
          (is (= {:billsCents 170000 :countedCents 150000 :incomeCents 250000 :leftoverCents 100000}
                 (first-t after)))
          (is (= (- (get-in before [:totals :leftoverCents]) -4599) (get-in after [:totals :leftoverCents])))))
      (testing "PATCH back to 4599 restores the totals"
        (let [r (http-patch sys path {:amountCents 4599})]
          (is (= 200 (:status r)))
          (is (= card (:json r))))
        (let [after (month-body sys "2026-12")]
          (is (= (first-t before) (first-t after)))
          (is (= (:totals before) (:totals after)))))
      (testing "a line not counted toward leftover: billsCents only"
        (let [savings (line-named before "Savings")]
          (is (= 0 (get-in (http-patch sys (line-path "2026-12" (:id savings)) {:amountCents 0})
                           [:json :amountCents])))
          (is (= {:billsCents 154599 :countedCents 154599 :incomeCents 250000 :leftoverCents 95401}
                 (first-t (month-body sys "2026-12")))))))))

(deftest a-zero-bill-is-copied-as-a-due-zero-line
  (with-system [sys (ts/temp-db-path)]
    (create-bill! sys rent)
    (create-bill! sys (assoc rent :name "Paused sub" :amountCents 0 :dueDay 5))
    (let [body (create-month! sys "2026-12")
          line (line-named body "Paused sub")]
      (is (m/validate months/MonthBody body))
      (is (= [0 "due"] ((juxt :amountCents :status) line)))
      (is (= {:billsCents 150000 :countedCents 150000 :incomeCents 0 :leftoverCents -150000}
             (get-in body [:halves :first :totals]))))))

(deftest a-zero-line-steps-through-the-pay-run-like-any-other
  (with-system [sys (ts/temp-db-path)]
    (create-bill! sys rent)
    (create-bill! sys (assoc rent :name "Paused sub" :amountCents 0 :dueDay 5))
    (create-month! sys "2026-12")
    (add-income! sys "2026-12" {:half "first" :amountCents 200000})
    (let [before (month-body sys "2026-12")
          line   (line-named before "Paused sub")
          path   (line-path "2026-12" (:id line))]
      (doseq [status ["submitted" "paid" "submitted" "due" "paid" "due"]]
        (let [r (http-patch sys path {:status status})]
          (is (= 200 (:status r)) status)
          (is (= (assoc line :status status) (:json r)) status)
          (let [after (month-body sys "2026-12")]
            (is (= status (:status (line-named after "Paused sub"))))
            (is (= (:totals before) (:totals after)) "adds $0 at every status")))))))

(deftest one-offs-and-income-accept-zero
  (with-system [sys (ts/temp-db-path)]
    (let [before (pay-run-fixture! sys)]
      (testing "POST one-off at 0: 201 with 0, due, totals unchanged"
        (let [r (http-post sys (lines-path "2026-12") {:half "first" :name "Free trial" :amountCents 0})]
          (is (= 201 (:status r)))
          (is (m/validate months/Line (:json r)))
          (is (= [0 "due"] ((juxt :amountCents :status) (:json r))))
          (is (= (:totals before) (:totals (month-body sys "2026-12"))))))
      (testing "PUT one-off to 0: 200 with 0"
        (let [gift (add-one-off! sys "2026-12" {:half "second" :name "Gift" :amountCents 2500})
              r    (http-put sys (line-path "2026-12" (:id gift)) {:name "Gift" :amountCents 0})]
          (is (= 200 (:status r)))
          (is (= 0 (get-in r [:json :amountCents])))
          (is (= (:totals before) (:totals (month-body sys "2026-12"))))))
      (testing "POST and PUT income at 0"
        (let [r (http-post sys "/api/months/2026-12/income" {:half "second" :amountCents 0 :label "Bonus"})]
          (is (= 201 (:status r)))
          (is (m/validate months/Income (:json r)))
          (is (= 0 (get-in r [:json :amountCents]))))
        (let [paycheck (first (get-in before [:halves :first :income]))
              r        (http-put sys (str "/api/months/2026-12/income/" (:id paycheck)) {:amountCents 0})]
          (is (= 200 (:status r)))
          (is (= 0 (get-in r [:json :amountCents])))
          (is (= {:billsCents 174599 :countedCents 154599 :incomeCents 0 :leftoverCents -154599}
                 (get-in (month-body sys "2026-12") [:halves :first :totals]))))))))

(deftest an-installment-line-at-zero
  (with-system [sys (ts/temp-db-path)]
    (let [{:keys [loan month]} (loan-fixture! sys 420000)
          line (line-named month "Car loan")
          path (line-path "2027-01" (:id line))]
      (testing "an unpaid installment line can be set to 0: payment 0, not capped"
        (let [r (http-patch sys path {:amountCents 0})]
          (is (= 200 (:status r)))
          (is (m/validate months/Line (:json r)))
          (is (= 0 (get-in r [:json :amountCents])))
          (is (= {:paymentCents 0 :balanceAfterCents 420000 :capped false} (get-in r [:json :installment])))))
      (testing "paying it takes nothing off the balance; stepping back restores nothing"
        (is (= 200 (:status (http-patch sys path {:status "paid"}))))
        (is (= 420000 (bill-balance sys (:id loan))))
        (is (= 200 (:status (http-patch sys path {:status "due"}))))
        (is (= 420000 (bill-balance sys (:id loan)))))
      (testing "and back to its amount"
        (is (= 12000 (get-in (http-patch sys path {:amountCents 12000}) [:json :amountCents])))
        (is (= {:paymentCents 12000 :balanceAfterCents 408000 :capped false}
               (:installment (line-named (month-body sys "2027-01") "Car loan"))))))))

(deftest negative-amounts-are-still-400-everywhere
  (with-system [sys (ts/temp-db-path)]
    (let [before (pay-run-fixture! sys)
          card   (line-named before "Card")
          gift   (add-one-off! sys "2026-12" {:half "second" :name "Gift" :amountCents 2500})
          income (first (get-in before [:halves :first :income]))]
      (doseq [[label resp] [["PATCH line" (http-patch sys (line-path "2026-12" (:id card)) {:amountCents -1})]
                            ["POST one-off" (http-post sys (lines-path "2026-12") {:half "first" :name "X" :amountCents -1})]
                            ["PUT one-off" (http-put sys (line-path "2026-12" (:id gift)) {:name "Gift" :amountCents -1})]
                            ["POST income" (http-post sys "/api/months/2026-12/income" {:half "first" :amountCents -1})]
                            ["PUT income" (http-put sys (str "/api/months/2026-12/income/" (:id income)) {:amountCents -1})]]]
        (is (= 400 (:status resp)) label)
        (is (json-error? resp) label))
      (is (= 4599 (:amountCents (line-named (month-body sys "2026-12") "Card")))))))

;; --- order: due day, then amount (largest first), then name, then id ---------------

(deftest lines-sort-by-amount-within-a-due-day
  (with-system [sys (ts/temp-db-path)]
    (let [mk     (fn [body] (create-bill! sys (merge rent body)))
          _      (mk {:name "Phone" :dueDay 3 :amountCents 9000})
          _      (mk {:name "Gym" :dueDay 1 :amountCents 5000})
          _      (mk {:name "Rent" :dueDay 1 :amountCents 150000})
          _      (mk {:name "Banana" :dueDay 7 :amountCents 1000})
          _      (mk {:name "apple" :dueDay 7 :amountCents 1000})
          _      (mk {:name "A" :dueDay 5 :amountCents 1000})
          _      (mk {:name "B" :dueDay 5 :amountCents 2000})
          _      (mk (assoc car-loan :dueDay 20 :amountCents 12000))
          _      (mk {:name "Internet" :dueDay 20 :amountCents 30000})
          created (create-month! sys "2026-12")
          names  (fn [body half] (map :name (get-in body [:halves half :lines])))
          first* ["Rent" "Gym" "Phone" "B" "A" "apple" "Banana"]]
      (testing "the create body and GET use the new order in each half"
        (is (= first* (names created :first)))
        (is (= ["Internet" "Car loan"] (names created :second)))
        (is (= first* (names (month-body sys "2026-12") :first))))
      (testing "a one-off line sorts by its own amount"
        (let [r (http-post sys (lines-path "2026-12")
                           {:half "second" :name "Gift" :amountCents 20000 :dueDay 20})]
          (is (= 201 (:status r)))
          (is (= ["Internet" "Gift" "Car loan"] (names (month-body sys "2026-12") :second)))))
      (testing "after PATCH amountCents the line moves among lines with the same due day"
        (let [a (line-named (month-body sys "2026-12") "A")]
          (is (= 200 (:status (http-patch sys (line-path "2026-12" (:id a)) {:amountCents 3000}))))
          (is (= ["Rent" "Gym" "Phone" "A" "B" "apple" "Banana"]
                 (names (month-body sys "2026-12") :first)))))
      (testing "the status change returns the month order unchanged"
        (let [b (line-named (month-body sys "2026-12") "B")]
          (is (= 200 (:status (http-patch sys (line-path "2026-12" (:id b)) {:status "paid"}))))
          (is (= ["Rent" "Gym" "Phone" "A" "B" "apple" "Banana"]
                 (names (month-body sys "2026-12") :first))))))))
