(ns budgeteer.routes.bills
  "CRUD for recurring bills under /api/bills. Nothing is hard-deleted: a bill is
  archived (active false) instead, and archived bills are never copied into new
  budget months.

  Handlers are thin: malli coerces the request, budgeteer.domain.bill prepares,
  validates and maps, and budgeteer.db.bills persists. The camelCase JSON keys
  are the malli schema keys; the mapping to snake_case columns lives only in
  budgeteer.domain.bill.

  GET /api/bills/:id/history (read-only) lists the lines copied from a bill,
  one per budget month it was copied into, newest first, with each line's own
  amount, half, due day and status (budgeteer.domain.history)."
  (:require [budgeteer.db.bills :as db]
            [budgeteer.db.history :as db.history]
            [budgeteer.domain.bill :as bill]
            [budgeteer.domain.history :as history]
            [budgeteer.domain.month :as month]
            [next.jdbc :as jdbc]))

;; --- schemas -----------------------------------------------------------------

(def ErrorBody
  [:map [:error :string]])

(def Kind
  "A bill's kind: monthly, annual (one due month) or installment (a loan with a
  remaining balance and an end date)."
  [:enum "monthly" "annual" "installment"])

(def Half
  [:enum "first" "second"])

(def Bill
  [:map
   [:id :int]
   [:name :string]
   [:amountCents [:int {:min 0}]]
   [:kind Kind]
   [:dueDay [:int {:min 1 :max 31}]]
   [:dueMonth [:maybe [:int {:min 1 :max 12}]]]
   [:half Half]
   [:payLink [:maybe :string]]
   [:countsTowardLeftover :boolean]
   [:remainingBalanceCents [:maybe [:int {:min 0}]]]
   [:endDate [:maybe :string]]
   [:active :boolean]])

(def ^:private input-fields
  [[:name :string]
   [:amountCents [:int {:min 0}]]
   [:kind Kind]
   [:dueDay [:int {:min 1 :max 31}]]
   [:dueMonth {:optional true} [:maybe [:int {:min 1 :max 12}]]]
   [:payLink {:optional true} [:maybe :string]]
   [:countsTowardLeftover {:optional true} :boolean]
   ;; Installment bills only (required there, null or absent otherwise); the
   ;; per-kind rules and the real-date check are budgeteer.domain.bill/validate's.
   [:remainingBalanceCents {:optional true} [:maybe [:int {:min 0}]]]
   [:endDate {:optional true} [:maybe :string]]])

(def BillInput
  "Create body: half is optional and defaults from dueDay."
  (into [:map [:half {:optional true} Half]] input-fields))

(def BillUpdate
  "Update body: every editable field; half is required (never re-derived)."
  (into [:map [:half Half]] input-fields))

(def BillList
  [:map [:bills [:vector Bill]]])

(def IdPath
  [:map [:id :int]])

(def ListQuery
  [:map [:includeArchived {:optional true} :boolean]])

(def BillHistoryLine
  "A line copied from the bill, as stored in one budget month."
  [:map
   [:month [:re month/ym-regex]]
   [:lineId :int]
   [:amountCents [:int {:min 0}]]
   [:half Half]
   [:dueDay [:int {:min 1 :max 31}]]
   [:status (into [:enum] month/statuses)]])

(def BillHistory
  [:map
   [:bill Bill]
   [:lines [:vector BillHistoryLine]]])

;; --- handlers ----------------------------------------------------------------

(def ^:private not-found
  {:status 404 :body {:error "bill not found"}})

(defn- bill-or-404 [row status]
  (if row
    {:status status :body (bill/row->bill row)}
    not-found))

(defn list-handler [{:keys [datasource parameters]}]
  (let [include? (true? (get-in parameters [:query :includeArchived]))
        rows     (db/list-bills datasource {:include-archived (if include? 1 0)})]
    {:status 200
     :body {:bills (bill/sort-bills (map bill/row->bill rows))}}))

(defn get-handler [{:keys [datasource parameters]}]
  (bill-or-404 (db/get-bill datasource {:id (get-in parameters [:path :id])}) 200))

(defn history-handler
  "The bill (as GET /api/bills/:id returns it, archived or not) and its lines in
  every budget month it was copied into, newest first. Reads only, in one
  transaction so the bill and its lines are one snapshot."
  [{:keys [datasource parameters]}]
  (let [id (get-in parameters [:path :id])]
    (jdbc/with-transaction [tx datasource]
      (if-let [row (db/get-bill tx {:id id})]
        {:status 200
         :body {:bill  (bill/row->bill row)
                :lines (history/bill-history (db.history/lines-by-bill tx {:bill_id id}))}}
        not-found))))

(defn create-handler [{:keys [datasource parameters]}]
  (let [b (bill/prepare-create (:body parameters))]
    (if-let [error (bill/validate b)]
      {:status 400 :body {:error error}}
      (bill-or-404 (db/insert-bill! datasource (bill/bill->row b)) 201))))

(defn update-handler [{:keys [datasource parameters]}]
  (let [b (bill/prepare-update (:body parameters))]
    (if-let [error (bill/validate b)]
      {:status 400 :body {:error error}}
      (bill-or-404 (db/update-bill! datasource (assoc (bill/bill->row b)
                                                      :id (get-in parameters [:path :id])))
                   200))))

(defn- set-active-handler [active?]
  (fn [{:keys [datasource parameters]}]
    (bill-or-404 (db/set-bill-active! datasource {:id     (get-in parameters [:path :id])
                                                  :active (if active? 1 0)})
                 200)))

;; --- routes ------------------------------------------------------------------

(def ^:private bill-responses
  {200 {:body Bill}
   400 {:body ErrorBody}
   404 {:body ErrorBody}})

(def routes
  ["/bills"
   [""
    {:get  {:summary    "List bills: active only, or all with includeArchived=true"
            :parameters {:query ListQuery}
            :responses  {200 {:body BillList}
                         400 {:body ErrorBody}}
            :handler    list-handler}
     :post {:summary    "Create a bill"
            :parameters {:body BillInput}
            :responses  {201 {:body Bill}
                         400 {:body ErrorBody}}
            :handler    create-handler}}]
   ["/:id"
    {:parameters {:path IdPath}}
    [""
     {:get {:summary   "Get one bill"
            :responses bill-responses
            :handler   get-handler}
      :put {:summary    "Replace a bill's editable fields"
            :parameters {:body BillUpdate}
            :responses  bill-responses
            :handler    update-handler}}]
    ["/archive"
     {:post {:summary   "Archive a bill (idempotent)"
             :responses bill-responses
             :handler   (set-active-handler false)}}]
    ["/unarchive"
     {:post {:summary   "Unarchive a bill (idempotent)"
             :responses bill-responses
             :handler   (set-active-handler true)}}]
    ["/history"
     {:get {:summary   "A bill's lines in every budget month it was copied into, newest first (read-only)"
            :responses {200 {:body BillHistory}
                        400 {:body ErrorBody}
                        404 {:body ErrorBody}}
            :handler   history-handler}}]]])
