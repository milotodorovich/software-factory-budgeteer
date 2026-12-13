(ns budgeteer.routes.months-test
  "System tests for /api/months: a :test system on a temp-file SQLite, over HTTP."
  (:require [budgeteer.db :as db]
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
                  :payLink "https://landlord.example.com" :countsTowardLeftover true :status "due"}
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
             ["/months/:ym/income/:id" :delete] ["/months/:ym/lines/:id" :patch]}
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
      (ragtime/rollback-last store index 1)
      (doseq [t tables]
        (is (= 0 (:n (db/table-exists ds {:name t}))) (str "down drops " t)))
      (is (= 1 (:n (db/table-exists ds {:name "bills"}))) "and leaves bills"))))
