(ns budgeteer.routes.bills-test
  "System tests for /api/bills: a :test system on a temp-file SQLite, over HTTP."
  (:require [budgeteer.db :as db]
            [budgeteer.routes.bills :as bills]
            [budgeteer.test-system :as ts :refer [http-delete http-get http-post http-put with-system]]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [malli.core :as m]
            [ragtime.core :as ragtime]
            [reitit.core :as reitit]
            [ragtime.next-jdbc :as ragtime-jdbc]))

(def rent
  {:name "Rent" :amountCents 150000 :kind "monthly" :dueDay 1})

(def insurance
  {:name "Car insurance" :amountCents 90000 :kind "annual" :dueDay 15 :dueMonth 3
   :payLink "https://insurer.example.com/pay"})

(defn- create! [sys body]
  (let [resp (http-post sys "/api/bills" body)]
    (assert (= 201 (:status resp)) (pr-str resp))
    (:json resp)))

(defn- json-error? [resp]
  (and (str/starts-with? (:content-type resp) "application/json")
       (string? (get-in resp [:json :error]))))

(deftest create-returns-201-with-defaults
  (with-system [sys (ts/temp-db-path)]
    (let [resp (http-post sys "/api/bills" rent)
          b    (:json resp)]
      (is (= 201 (:status resp)))
      (is (int? (:id b)))
      (is (= {:name "Rent" :amountCents 150000 :kind "monthly" :dueDay 1 :dueMonth nil
              :half "first" :payLink nil :countsTowardLeftover true
              :remainingBalanceCents nil :endDate nil :active true}
             (dissoc b :id)))
      (is (m/validate bills/Bill b) "response matches the Bill schema")
      (testing "the stored bill is what GET returns"
        (is (= b (:json (http-get sys (str "/api/bills/" (:id b))))))))
    (testing "every field given"
      (let [b (create! sys (assoc insurance :half "first" :countsTowardLeftover false))]
        (is (= {:name "Car insurance" :amountCents 90000 :kind "annual" :dueDay 15 :dueMonth 3
                :half "first" :payLink "https://insurer.example.com/pay"
                :countsTowardLeftover false :remainingBalanceCents nil :endDate nil :active true}
               (dissoc b :id)))))
    (testing "empty payLink is stored as null; name is trimmed"
      (let [b (create! sys (assoc rent :name "  Water  " :payLink ""))]
        (is (nil? (:payLink b)))
        (is (= "Water" (:name b)))))
    (testing "extra keys such as id and active are ignored"
      (let [b (create! sys (assoc rent :id 999 :active false))]
        (is (not= 999 (:id b)))
        (is (true? (:active b)))))))

(deftest create-defaults-half-from-due-day
  (with-system [sys (ts/temp-db-path)]
    (doseq [[day half] [[1 "first"] [14 "first"] [15 "second"] [31 "second"]]]
      (is (= half (:half (create! sys (assoc rent :dueDay day)))) (str "dueDay " day)))
    (testing "explicit half overrides the default"
      (is (= "second" (:half (create! sys (assoc rent :dueDay 3 :half "second")))))
      (is (= "first" (:half (create! sys (assoc rent :dueDay 28 :half "first"))))))))

(def invalid-cases
  "[description body field-that-must-be-named]"
  [["name missing"              (dissoc rent :name)                 "name"]
   ["name empty"                (assoc rent :name "")               "name"]
   ["name blank"                (assoc rent :name "   ")            "name"]
   ["name not a string"         (assoc rent :name 5)                "name"]
   ["amountCents missing"       (dissoc rent :amountCents)          "amountCents"]
   ["amountCents string"        (assoc rent :amountCents "100")     "amountCents"]
   ["amountCents decimal"       (assoc rent :amountCents 19.99)     "amountCents"]
   ["amountCents whole decimal" (assoc rent :amountCents 5.0)       "amountCents"]
   ["amountCents negative"      (assoc rent :amountCents -1)        "amountCents"]
   ["kind missing"              (dissoc rent :kind)                 "kind"]
   ["installment no balance"    (assoc rent :kind "installment" :endDate "2027-03-10") "remainingBalanceCents"]
   ["kind unknown"              (assoc rent :kind "weekly")         "kind"]
   ["dueDay missing"            (dissoc rent :dueDay)               "dueDay"]
   ["dueDay 0"                  (assoc rent :dueDay 0)              "dueDay"]
   ["dueDay 32"                 (assoc rent :dueDay 32)             "dueDay"]
   ["dueDay string"             (assoc rent :dueDay "5")            "dueDay"]
   ["dueDay decimal"            (assoc rent :dueDay 1.5)            "dueDay"]
   ["annual without dueMonth"   (dissoc insurance :dueMonth)        "dueMonth"]
   ["annual dueMonth null"      (assoc insurance :dueMonth nil)     "dueMonth"]
   ["annual dueMonth 13"        (assoc insurance :dueMonth 13)      "dueMonth"]
   ["annual dueMonth 0"         (assoc insurance :dueMonth 0)       "dueMonth"]
   ["annual Feb 30"             (assoc insurance :dueMonth 2 :dueDay 30) "dueDay"]
   ["annual Apr 31"             (assoc insurance :dueMonth 4 :dueDay 31) "dueDay"]
   ["monthly with dueMonth"     (assoc rent :dueMonth 3)            "dueMonth"]
   ["half unknown"              (assoc rent :half "third")          "half"]
   ["half null"                 (assoc rent :half nil)              "half"]
   ["payLink ftp"               (assoc rent :payLink "ftp://x")     "payLink"]
   ["payLink javascript"        (assoc rent :payLink "javascript:alert(1)") "payLink"]
   ["payLink without scheme"    (assoc rent :payLink "example.com") "payLink"]
   ["payLink without host"      (assoc rent :payLink "https://")    "payLink"]
   ["payLink not a string"      (assoc rent :payLink 5)             "payLink"]
   ["countsTowardLeftover str"  (assoc rent :countsTowardLeftover "yes") "countsTowardLeftover"]])

(deftest create-validation-returns-400-naming-the-field
  (with-system [sys (ts/temp-db-path)]
    (doseq [[desc body field] invalid-cases]
      (testing desc
        (let [resp (http-post sys "/api/bills" body)]
          (is (= 400 (:status resp)))
          (is (json-error? resp))
          (is (= #{:error} (set (keys (:json resp)))))
          (is (str/includes? (get-in resp [:json :error] "") field)
              (str "message names " field ": " (get-in resp [:json :error]))))))
    (testing "Feb 29 is allowed"
      (is (= 201 (:status (http-post sys "/api/bills" (assoc insurance :dueMonth 2 :dueDay 29))))))
    (testing "a body that is not an object, or malformed JSON, is a 400"
      (is (= 400 (:status (http-post sys "/api/bills" [1 2]))))
      (is (= 400 (:status (http-post sys "/api/bills" "{not json")))))
    (testing "nothing invalid was stored"
      (is (= 1 (count (get-in (http-get sys "/api/bills?includeArchived=true") [:json :bills])))))))

(deftest list-order-and-include-archived
  (with-system [sys (ts/temp-db-path)]
    (testing "empty list"
      (let [resp (http-get sys "/api/bills")]
        (is (= 200 (:status resp)))
        (is (= {:bills []} (:json resp)))))
    (let [mk   (fn [name day & [half]] (:id (create! sys (cond-> (assoc rent :name name :dueDay day)
                                                         half (assoc :half half)))))
          b20  (mk "Phone" 20)
          b5   (mk "water" 5)
          b5a  (mk "Electric" 5)
          b28f (mk "Card paid early" 28 "first")
          b15  (mk "Internet" 15)
          b5b  (mk "electric" 5)
          old  (mk "Old gym" 2)]
      (is (= 200 (:status (http-post sys (str "/api/bills/" old "/archive")))))
      (testing "active only, ordered by half, dueDay, name (case-insensitive), id"
        (is (= [b5a b5b b5 b28f b15 b20]
               (map :id (get-in (http-get sys "/api/bills") [:json :bills])))))
      (testing "includeArchived=true adds archived bills in the same order"
        (let [all (get-in (http-get sys "/api/bills?includeArchived=true") [:json :bills])]
          (is (= [old b5a b5b b5 b28f b15 b20] (map :id all)))
          (is (false? (:active (first all))))
          (is (every? #(m/validate bills/Bill %) all))))
      (testing "includeArchived=false is the default list"
        (is (= 6 (count (get-in (http-get sys "/api/bills?includeArchived=false") [:json :bills])))))
      (testing "a bad includeArchived is a 400 naming it"
        (let [resp (http-get sys "/api/bills?includeArchived=maybe")]
          (is (= 400 (:status resp)))
          (is (str/includes? (get-in resp [:json :error]) "includeArchived")))))))

(deftest list-order-uses-amount-between-due-day-and-name
  (with-system [sys (ts/temp-db-path)]
    (let [mk     (fn [body] (:id (create! sys (merge rent body))))
          phone  (mk {:name "Phone" :dueDay 3 :amountCents 9000})
          gym    (mk {:name "Gym" :dueDay 1 :amountCents 5000})
          rent*  (mk {:name "Rent" :dueDay 1 :amountCents 150000})
          banana (mk {:name "Banana" :dueDay 7 :amountCents 1000})
          apple  (mk {:name "apple" :dueDay 7 :amountCents 1000})
          tie1   (mk {:name "Water" :dueDay 9 :amountCents 2000})
          tie2   (mk {:name "water" :dueDay 9 :amountCents 2000})
          ;; second half: an annual bill (dueMonth ignored) and an installment bill
          ;; (amountCents counts, not its remaining balance)
          ins    (mk (assoc insurance :dueDay 20 :dueMonth 1 :amountCents 90000))
          loan   (mk {:name "Car loan" :kind "installment" :dueDay 20 :amountCents 12000
                      :remainingBalanceCents 9000000 :endDate "2030-01-10"})
          net    (mk {:name "Internet" :dueDay 20 :amountCents 30000})
          early  (mk {:name "Domain" :kind "annual" :dueDay 15 :dueMonth 12 :amountCents 100})
          old    (mk {:name "Old gym" :dueDay 1 :amountCents 7000})
          order  [rent* old gym phone apple banana tie1 tie2 early ins net loan]]
      (is (= 200 (:status (http-post sys (str "/api/bills/" old "/archive")))))
      (testing "active bills: half, due day, amount (largest first), name ignoring case, id"
        (is (= (remove #{old} order)
               (map :id (get-in (http-get sys "/api/bills") [:json :bills])))))
      (testing "includeArchived=true uses the same order"
        (is (= order
               (map :id (get-in (http-get sys "/api/bills?includeArchived=true") [:json :bills])))))
      (testing "an amount edit moves the bill among bills with the same due day"
        (is (= 200 (:status (http-put sys (str "/api/bills/" gym)
                                      (assoc rent :name "Gym" :dueDay 1 :amountCents 200000
                                             :half "first")))))
        (is (= [gym rent* phone]
               (take 3 (map :id (get-in (http-get sys "/api/bills") [:json :bills])))))))))

(deftest get-one
  (with-system [sys (ts/temp-db-path)]
    (let [b (create! sys insurance)]
      (is (= b (:json (http-get sys (str "/api/bills/" (:id b)))))))
    (testing "unknown id is a 404"
      (let [resp (http-get sys "/api/bills/9999")]
        (is (= 404 (:status resp)))
        (is (= {:error "bill not found"} (:json resp)))))
    (testing "non-integer id is a 400 naming id"
      (let [resp (http-get sys "/api/bills/abc")]
        (is (= 400 (:status resp)))
        (is (json-error? resp))
        (is (str/includes? (get-in resp [:json :error]) "id"))))))

(deftest update-replaces-fields
  (with-system [sys (ts/temp-db-path)]
    (let [b    (create! sys (assoc insurance :countsTowardLeftover false))
          path (str "/api/bills/" (:id b))
          body {:name " Rent " :amountCents 160000 :kind "monthly" :dueDay 28 :dueMonth nil
                :half "first" :payLink "http://landlord.example.com" :countsTowardLeftover true}
          resp (http-put sys path body)]
      (is (= 200 (:status resp)))
      (is (= {:id (:id b) :name "Rent" :amountCents 160000 :kind "monthly" :dueDay 28
              :dueMonth nil :half "first" :payLink "http://landlord.example.com"
              :countsTowardLeftover true :remainingBalanceCents nil :endDate nil :active true}
             (:json resp))
          "half stays first though dueDay 28 would default to second")
      (is (= (:json resp) (:json (http-get sys path))) "the update was stored")
      (testing "omitted optional fields are replaced with their defaults"
        (let [r (http-put sys path {:name "Rent" :amountCents 1 :kind "monthly" :dueDay 2 :half "second"})]
          (is (= 200 (:status r)))
          (is (nil? (get-in r [:json :payLink])))
          (is (true? (get-in r [:json :countsTowardLeftover])))
          (is (= "second" (get-in r [:json :half])))))
      (testing "half is required on update"
        (let [r (http-put sys path (dissoc body :half))]
          (is (= 400 (:status r)))
          (is (str/includes? (get-in r [:json :error]) "half"))))
      (testing "the validation rules apply"
        (doseq [[desc bad field] invalid-cases
                :let [bad (cond-> bad (not (contains? bad :half)) (assoc :half "first"))]]
          (let [r (http-put sys path bad)]
            (is (= 400 (:status r)) desc)
            (is (str/includes? (get-in r [:json :error] "") field) desc))))
      (testing "an archived bill keeps active false through an update"
        (http-post sys (str path "/archive"))
        (is (false? (get-in (http-put sys path body) [:json :active])))))
    (testing "unknown id is a 404"
      (let [resp (http-put sys "/api/bills/9999" (assoc rent :half "first"))]
        (is (= 404 (:status resp)))
        (is (= {:error "bill not found"} (:json resp)))))
    (testing "non-integer id is a 400"
      (is (= 400 (:status (http-put sys "/api/bills/abc" (assoc rent :half "first"))))))))

(deftest archive-and-unarchive
  (with-system [sys (ts/temp-db-path)]
    (let [b    (create! sys rent)
          path (str "/api/bills/" (:id b))]
      (testing "archive sets active false, twice is fine"
        (dotimes [_ 2]
          (let [resp (http-post sys (str path "/archive"))]
            (is (= 200 (:status resp)))
            (is (= (assoc b :active false) (:json resp)))))
        (is (empty? (get-in (http-get sys "/api/bills") [:json :bills])))
        (is (= 200 (:status (http-get sys path))) "an archived bill can still be fetched"))
      (testing "unarchive sets active true, twice is fine"
        (dotimes [_ 2]
          (let [resp (http-post sys (str path "/unarchive"))]
            (is (= 200 (:status resp)))
            (is (= b (:json resp)))))
        (is (= [b] (get-in (http-get sys "/api/bills") [:json :bills])))))
    (testing "unknown id is a 404 for both"
      (doseq [action ["archive" "unarchive"]]
        (let [resp (http-post sys (str "/api/bills/9999/" action))]
          (is (= 404 (:status resp)))
          (is (= {:error "bill not found"} (:json resp))))))))

(deftest delete-is-not-a-route
  (with-system [sys (ts/temp-db-path)]
    (let [b    (create! sys rent)
          resp (http-delete sys (str "/api/bills/" (:id b)))]
      (is (= 405 (:status resp)))
      (is (json-error? resp))
      (is (= 200 (:status (http-get sys (str "/api/bills/" (:id b))))) "the bill is still there"))))

(deftest every-route-has-schemas
  (let [endpoints (for [[path data] (reitit/routes (reitit/router bills/routes))
                        [method m] (select-keys data [:get :post :put :patch :delete])]
                    [path method (merge (:parameters data) (:parameters m)) (:responses m)])]
    (is (= #{["/bills" :get] ["/bills" :post] ["/bills/:id" :get] ["/bills/:id" :put]
             ["/bills/:id/archive" :post] ["/bills/:id/unarchive" :post]
             ["/bills/:id/history" :get]}
           (set (map (juxt first second) endpoints))))
    (doseq [[path method params responses] endpoints]
      (testing (str method " " path)
        (is (seq responses) "has response schemas")
        (is (every? #(some? (get-in responses [% :body])) (keys responses)))
        (is (some? (get-in responses [400 :body])) "documents its 400")
        (when (str/includes? path ":id")
          ;; reitit collects path schemas from parent and child routes into a vector
          (is (some #{bills/IdPath} [(:path params) (first (:path params))]) "path id has a schema")
          (is (some? (get-in responses [404 :body])) "documents its 404"))
        (case [path method]
          ["/bills" :get]      (is (= bills/ListQuery (:query params)))
          ["/bills" :post]     (is (= bills/BillInput (:body params)))
          ["/bills/:id" :put]  (is (= bills/BillUpdate (:body params)))
          nil)))))

(deftest bills-migration-rolls-back
  (with-system [sys (ts/temp-db-path)]
    (let [ds         (get-in sys [:database :datasource])
          store      (ragtime-jdbc/sql-database ds)
          migrations (ragtime-jdbc/load-resources "migrations")
          index      (ragtime/into-index migrations)]
      (is (= 1 (:n (db/table-exists ds {:name "bills"}))))
      ;; 003-budget-months and 004-installment-loans come after 002-bills; roll
      ;; all three back.
      (ragtime/rollback-last store index 3)
      (is (= 0 (:n (db/table-exists ds {:name "bills"}))) "down drops bills")
      (is (= 1 (:n (db/table-exists ds {:name "meta"}))) "and nothing else"))))

;; --- installment bills ----------------------------------------------------------

(def car-loan
  {:name "Car loan" :amountCents 12000 :kind "installment" :dueDay 10
   :remainingBalanceCents 420000 :endDate "2027-03-10"
   :payLink "https://lender.example.com/pay"})

(deftest installment-round-trip
  (with-system [sys (ts/temp-db-path)]
    (let [resp (http-post sys "/api/bills" car-loan)
          b    (:json resp)
          path (str "/api/bills/" (:id b))]
      (testing "create: 201 with the balance and end date, half defaulted from dueDay"
        (is (= 201 (:status resp)))
        (is (m/validate bills/Bill b))
        (is (= {:name "Car loan" :amountCents 12000 :kind "installment" :dueDay 10 :dueMonth nil
                :half "first" :payLink "https://lender.example.com/pay" :countsTowardLeftover true
                :remainingBalanceCents 420000 :endDate "2027-03-10" :active true}
               (dissoc b :id))))
      (testing "get and list return the same bill"
        (is (= b (:json (http-get sys path))))
        (is (= [b] (get-in (http-get sys "/api/bills") [:json :bills]))))
      (testing "update replaces the balance and end date"
        (let [r (http-put sys path (assoc car-loan :half "second" :remainingBalanceCents 0
                                          :endDate "2028-02-29" :countsTowardLeftover false))]
          (is (= 200 (:status r)))
          (is (= {:remainingBalanceCents 0 :endDate "2028-02-29" :half "second" :countsTowardLeftover false}
                 (select-keys (:json r) [:remainingBalanceCents :endDate :half :countsTowardLeftover])))
          (is (= (:json r) (:json (http-get sys path))))))
      (testing "archive, unarchive and history carry both fields"
        (let [archived (:json (http-post sys (str path "/archive")))]
          (is (m/validate bills/Bill archived))
          (is (= [0 "2028-02-29"] ((juxt :remainingBalanceCents :endDate) archived))))
        (let [unarchived (:json (http-post sys (str path "/unarchive")))]
          (is (= [0 "2028-02-29"] ((juxt :remainingBalanceCents :endDate) unarchived))))
        (let [h (:json (http-get sys (str path "/history")))]
          (is (m/validate bills/BillHistory h))
          (is (= [0 "2028-02-29"] ((juxt :remainingBalanceCents :endDate) (:bill h))))))
      (testing "an installment bill can become monthly again (both fields null)"
        (let [r (http-put sys path (-> car-loan (assoc :kind "monthly" :half "first"
                                                       :remainingBalanceCents nil :endDate nil)))]
          (is (= 200 (:status r)))
          (is (= [nil nil] ((juxt :remainingBalanceCents :endDate) (:json r)))))))))

(deftest monthly-and-annual-carry-null-installment-fields
  (with-system [sys (ts/temp-db-path)]
    (let [m (create! sys rent)
          a (create! sys insurance)]
      (doseq [b [m a]]
        (is (= [nil nil] ((juxt :remainingBalanceCents :endDate) b)))
        (is (= [nil nil] ((juxt :remainingBalanceCents :endDate)
                          (get-in (http-get sys (str "/api/bills/" (:id b) "/history")) [:json :bill]))))))
    (testing "explicit nulls are fine too"
      (is (= 201 (:status (http-post sys "/api/bills" (assoc rent :remainingBalanceCents nil :endDate nil))))))))

(def installment-invalid-cases
  "[description body field-that-must-start-the-message]"
  [["balance missing"        (dissoc car-loan :remainingBalanceCents)         "remainingBalanceCents"]
   ["balance null"           (assoc car-loan :remainingBalanceCents nil)      "remainingBalanceCents"]
   ["balance negative"       (assoc car-loan :remainingBalanceCents -1)       "remainingBalanceCents"]
   ["balance decimal"        (assoc car-loan :remainingBalanceCents 10.5)     "remainingBalanceCents"]
   ["balance string"         (assoc car-loan :remainingBalanceCents "100")    "remainingBalanceCents"]
   ["end date missing"       (dissoc car-loan :endDate)                       "endDate"]
   ["end date null"          (assoc car-loan :endDate nil)                    "endDate"]
   ["end date Feb 30"        (assoc car-loan :endDate "2027-02-30")           "endDate"]
   ["end date not a date"    (assoc car-loan :endDate "next March")           "endDate"]
   ["end date not a string"  (assoc car-loan :endDate 20270310)               "endDate"]
   ["installment dueMonth"   (assoc car-loan :dueMonth 3)                     "dueMonth"]
   ["monthly with balance"   (assoc rent :remainingBalanceCents 100)          "remainingBalanceCents"]
   ["monthly with end date"  (assoc rent :endDate "2027-03-10")               "endDate"]
   ["annual with balance"    (assoc insurance :remainingBalanceCents 0)       "remainingBalanceCents"]
   ["annual with end date"   (assoc insurance :endDate "2027-03-10")          "endDate"]])

(deftest installment-validation-returns-400
  (with-system [sys (ts/temp-db-path)]
    (let [b (create! sys car-loan)]
      (doseq [[desc body field] installment-invalid-cases]
        (testing (str "create: " desc)
          (let [resp (http-post sys "/api/bills" body)]
            (is (= 400 (:status resp)))
            (is (json-error? resp))
            (is (str/starts-with? (get-in resp [:json :error] "") (str field ":"))
                (get-in resp [:json :error]))))
        (testing (str "update: " desc)
          (let [resp (http-put sys (str "/api/bills/" (:id b)) (assoc body :half "first"))]
            (is (= 400 (:status resp)))
            (is (str/starts-with? (get-in resp [:json :error] "") (str field ":"))
                (get-in resp [:json :error])))))
      (testing "nothing invalid was stored"
        (is (= [b] (get-in (http-get sys "/api/bills?includeArchived=true") [:json :bills])))))))

;; --- 0012: zero amounts -------------------------------------------------------------

(deftest a-bill-can-be-created-and-edited-at-zero
  (with-system [sys (ts/temp-db-path)]
    (let [resp (http-post sys "/api/bills" (assoc rent :name "Paused sub" :amountCents 0 :dueDay 5))
          b    (:json resp)
          path (str "/api/bills/" (:id b))]
      (testing "POST with amountCents 0 is 201 with 0"
        (is (= 201 (:status resp)))
        (is (m/validate bills/Bill b))
        (is (= 0 (:amountCents b))))
      (testing "GET lists it at 0"
        (is (= 0 (get-in (http-get sys path) [:json :amountCents])))
        (is (= [0] (map :amountCents (get-in (http-get sys "/api/bills") [:json :bills])))))
      (testing "PUT to 12.34 and back to 0, each 200"
        (let [r (http-put sys path (assoc rent :name "Paused sub" :amountCents 1234 :dueDay 5 :half "first"))]
          (is (= 200 (:status r)))
          (is (= 1234 (get-in r [:json :amountCents]))))
        (let [r (http-put sys path (assoc rent :name "Paused sub" :amountCents 0 :dueDay 5 :half "first"))]
          (is (= 200 (:status r)))
          (is (m/validate bills/Bill (:json r)))
          (is (= 0 (get-in r [:json :amountCents]))))
        (is (= [0] (map :amountCents (get-in (http-get sys "/api/bills") [:json :bills]))))))))

(deftest a-bill-already-stored-can-be-set-to-zero
  (with-system [sys (ts/temp-db-path)]
    (let [b (create! sys rent)
          r (http-put sys (str "/api/bills/" (:id b)) (assoc rent :amountCents 0 :half "first"))]
      (is (= 200 (:status r)))
      (is (= 0 (get-in r [:json :amountCents])))
      (is (= 0 (get-in (http-get sys "/api/bills") [:json :bills 0 :amountCents]))))))

(deftest an-installment-bill-accepts-zero
  (with-system [sys (ts/temp-db-path)]
    (let [resp (http-post sys "/api/bills" (assoc car-loan :amountCents 0 :remainingBalanceCents 0))
          b    (:json resp)]
      (is (= 201 (:status resp)))
      (is (= [0 0] ((juxt :amountCents :remainingBalanceCents) b)))
      (let [r (http-put sys (str "/api/bills/" (:id b)) (assoc car-loan :amountCents 0 :half "first"))]
        (is (= 200 (:status r)))
        (is (= [0 420000] ((juxt :amountCents :remainingBalanceCents) (:json r))))))))

(deftest negative-amounts-are-still-400
  (with-system [sys (ts/temp-db-path)]
    (let [b (create! sys rent)]
      (doseq [resp [(http-post sys "/api/bills" (assoc rent :amountCents -1))
                    (http-put sys (str "/api/bills/" (:id b)) (assoc rent :amountCents -1 :half "first"))
                    (http-post sys "/api/bills" (assoc car-loan :remainingBalanceCents -1))]]
        (is (= 400 (:status resp)))
        (is (json-error? resp)))
      (is (= [150000] (map :amountCents (get-in (http-get sys "/api/bills") [:json :bills])))))))
