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
              :half "first" :payLink nil :countsTowardLeftover true :active true}
             (dissoc b :id)))
      (is (m/validate bills/Bill b) "response matches the Bill schema")
      (testing "the stored bill is what GET returns"
        (is (= b (:json (http-get sys (str "/api/bills/" (:id b))))))))
    (testing "every field given"
      (let [b (create! sys (assoc insurance :half "first" :countsTowardLeftover false))]
        (is (= {:name "Car insurance" :amountCents 90000 :kind "annual" :dueDay 15 :dueMonth 3
                :half "first" :payLink "https://insurer.example.com/pay"
                :countsTowardLeftover false :active true}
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
   ["kind installment"          (assoc rent :kind "installment")    "kind"]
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
              :countsTowardLeftover true :active true}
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
      ;; 003-budget-months comes after 002-bills; roll both back.
      (ragtime/rollback-last store index 2)
      (is (= 0 (:n (db/table-exists ds {:name "bills"}))) "down drops bills")
      (is (= 1 (:n (db/table-exists ds {:name "meta"}))) "and nothing else"))))
