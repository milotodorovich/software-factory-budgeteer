(ns budgeteer.routes.months
  "Budget months under /api/months: list, create (copying the active bills and
  prefilling income), read with totals, income entry create/update/delete, the
  pay run's line update (status and this month's amount), and the month edits:
  one-off line create/edit/remove (POST /lines, PUT and DELETE /lines/:id; a
  copied line answers 409) and moving any line to the other half for this month
  only (PUT /lines/:id/half; the source bill's half never changes).

  Installment loans: a line copied from an installment bill carries its
  installment figures, and marking it paid or stepping it back from paid changes
  the bill's remaining balance in the same transaction as the status
  (budgeteer.domain.loan owns the balance rules).

  Handlers are thin: malli coerces the request, budgeteer.domain.month owns every
  rule (which bills are copied, the prefill source, totals, order, mapping), and
  budgeteer.db.months / budgeteer.db.bills persist."
  (:require [budgeteer.db.bills :as db.bills]
            [budgeteer.db.months :as db]
            [budgeteer.domain.bill :as bill]
            [budgeteer.domain.loan :as loan]
            [budgeteer.domain.month :as month]
            [budgeteer.routes.bills :refer [ErrorBody Half]]
            [clojure.string :as str]
            [next.jdbc :as jdbc]))

;; --- schemas -----------------------------------------------------------------

(def YearMonth
  [:re {:error/message "should be YYYY-MM with month 01-12"} month/ym-regex])

(def Totals
  [:map
   [:billsCents :int]
   [:countedCents :int]
   [:incomeCents :int]
   [:leftoverCents :int]])

(def LineStatus
  [:enum "due" "submitted" "paid"])

(def LineInstallment
  "A line's installment figures (budgeteer.domain.loan/line-installment): what
  its payment takes off the bill's balance, the balance left after it, and
  whether the payment is capped at the balance."
  [:map
   [:paymentCents [:int {:min 0}]]
   [:balanceAfterCents [:int {:min 0}]]
   [:capped :boolean]])

(def Line
  [:map
   [:id :int]
   [:billId [:maybe :int]]
   [:name :string]
   [:amountCents [:int {:min 0}]]
   [:dueDay [:int {:min 1 :max 31}]]
   [:half Half]
   [:payLink [:maybe :string]]
   [:countsTowardLeftover :boolean]
   [:status LineStatus]
   ;; null unless the line's source bill is an installment bill
   [:installment [:maybe LineInstallment]]])

(def Income
  [:map
   [:id :int]
   [:half Half]
   [:amountCents [:int {:min 0}]]
   [:label [:maybe :string]]])

(def HalfBody
  [:map
   [:lines [:vector Line]]
   [:income [:vector Income]]
   [:totals Totals]])

(def MonthBody
  [:map
   [:month :string]
   [:halves [:map [:first HalfBody] [:second HalfBody]]]
   [:totals Totals]])

(def MonthList
  [:map [:months [:vector :string]]])

(def MonthInput
  [:map [:month YearMonth]])

(def IncomeInput
  [:map
   [:half Half]
   [:amountCents [:int {:min 0}]]
   [:label {:optional true} [:maybe :string]]])

(def IncomeUpdate
  "The half cannot change, so it is not part of the body (extra keys are stripped)."
  [:map
   [:amountCents [:int {:min 0}]]
   [:label {:optional true} [:maybe :string]]])

(def LinePatch
  "A line's status and/or its amount for this month only. Any status can be set
  from any other (stepping back is allowed). Unknown keys such as name or half
  are stripped by coercion, never applied, so a body with neither field is 400."
  [:and
   [:map
    [:status {:optional true} LineStatus]
    [:amountCents {:optional true} [:int {:min 0}]]]
   [:fn {:error/message "should have status or amountCents"}
    (fn [m] (or (contains? m :status) (contains? m :amountCents)))]])

(def ^:private one-off-fields
  [[:name :string]
   [:amountCents [:int {:min 0}]]
   [:dueDay {:optional true} [:maybe :int]]
   [:payLink {:optional true} [:maybe :string]]
   [:countsTowardLeftover {:optional true} :boolean]])

(def OneOffInput
  "A one-off line for one half of this month. dueDay omitted or null defaults to
  the half's first day; the range check against the month's last day is done by
  budgeteer.domain.month/validate-one-off."
  (into [:map [:half Half]] one-off-fields))

(def OneOffUpdate
  "A one-off line's editable fields. status and half are not part of the body
  (extra keys are stripped): status changes through PATCH, half through
  PUT .../half."
  (into [:map] one-off-fields))

(def HalfMove
  [:map [:half Half]])

(def YmPath
  [:map [:ym YearMonth]])

(def IncomePath
  [:map [:ym YearMonth] [:id :int]])

(def LinePath
  [:map [:ym YearMonth] [:id :int]])

;; --- reading -----------------------------------------------------------------

(def ^:private month-not-found
  {:status 404 :body {:error "budget month not found"}})

(def ^:private income-not-found
  {:status 404 :body {:error "income entry not found"}})

(def ^:private line-not-found
  {:status 404 :body {:error "budget line not found"}})

(def ^:private cannot-change-copied
  {:status 409 :body {:error "budget line is copied from a bill: only one-off lines can be edited or removed"}})

(defn- load-month-body
  "The month body for stored month `row`, read through `db-spec`."
  [db-spec {:keys [id month]}]
  (month/month-body month
                    (map month/row->line (db/lines-by-month db-spec {:budget_month_id id}))
                    (map month/row->income (db/income-by-month db-spec {:budget_month_id id}))))

(defn list-handler [{:keys [datasource]}]
  {:status 200
   :body {:months (mapv :month (db/list-months datasource))}})

(defn get-handler [{:keys [datasource parameters]}]
  (if-let [row (db/get-month datasource {:month (get-in parameters [:path :ym])})]
    {:status 200 :body (load-month-body datasource row)}
    month-not-found))

;; --- creating ----------------------------------------------------------------

(defn- already-exists [ym]
  {:status 409 :body {:error (str "budget month " ym " already exists")}})

(defn- unique-violation?
  "True for SQLite's UNIQUE constraint error (a concurrent create of the same
  month). Matched on the message so no driver class is needed."
  [e]
  (str/includes? (or (ex-message e) "") "UNIQUE constraint failed"))

(defn- create-month!
  "In one transaction: refuses an existing month, copies the active bills into
  lines, prefills income from the most recent earlier month, and returns the new
  month's body. Returns nil when the month already exists."
  [datasource ym]
  (jdbc/with-transaction [tx datasource]
    (when-not (db/get-month tx {:month ym})
      (let [bills   (map bill/row->bill (db.bills/list-bills tx {:include-archived 0}))
            lines   (month/copy-bills bills ym)
            source  (some->> (month/source-month (map :month (db/list-months tx)) ym)
                             (hash-map :month)
                             (db/get-month tx))
            income  (month/prefill-income
                     (when source
                       (map month/row->income (db/income-by-month tx {:budget_month_id (:id source)}))))
            row     (db/insert-month! tx {:month ym})]
        (doseq [line lines]
          (db/insert-line! tx (month/line->row (:id row) line)))
        (doseq [entry income]
          (db/insert-income! tx (month/income->row (:id row) entry)))
        (load-month-body tx row)))))

(defn create-handler [{:keys [datasource parameters]}]
  (let [ym (get-in parameters [:body :month])]
    (try
      (if-let [body (create-month! datasource ym)]
        {:status 201 :body body}
        (already-exists ym))
      (catch Exception e
        (if (unique-violation? e)
          (already-exists ym)
          (throw e))))))

;; --- income ------------------------------------------------------------------

(defn- with-month
  "Calls (f month-row) for the month named by the :ym path parameter, or 404s."
  [{:keys [datasource parameters]} f]
  (if-let [row (db/get-month datasource {:month (get-in parameters [:path :ym])})]
    (f row)
    month-not-found))

(defn create-income-handler [{:keys [datasource parameters] :as request}]
  (with-month request
    (fn [{:keys [id]}]
      (let [entry (month/normalize-income (:body parameters))]
        {:status 201
         :body (month/row->income (db/insert-income! datasource (month/income->row id entry)))}))))

(defn update-income-handler [{:keys [datasource parameters] :as request}]
  (with-month request
    (fn [{:keys [id]}]
      (let [entry (month/normalize-income (:body parameters))]
        (if-let [row (db/update-income! datasource (assoc (month/income->row id entry)
                                                          :id (get-in parameters [:path :id])))]
          {:status 200 :body (month/row->income row)}
          income-not-found)))))

(defn delete-income-handler [{:keys [datasource parameters] :as request}]
  (with-month request
    (fn [{:keys [id]}]
      (if (pos? (db/delete-income! datasource {:budget_month_id id
                                              :id (get-in parameters [:path :id])}))
        {:status 204}
        income-not-found))))

;; --- lines (pay run) ---------------------------------------------------------

(def ^:private paid-amount-locked
  {:status 409 :body {:error "step the line back from paid before changing its amount"}})

(defn- change-line!
  "Applies PATCH body `patch` to line `line-id` of budget month `month-id`
  through `tx` (a transaction): the status and/or amount, and for a line copied
  from an installment bill the balance effect of the status change
  (budgeteer.domain.loan/status-change, computed with the line's amount after
  this patch: a step back happens before an amount change, a payment after it).
  Returns the response."
  [tx month-id line-id patch]
  (if-let [row (db/get-line tx {:budget_month_id month-id :id line-id})]
    (let [installment? (= "installment" (:bill_kind row))
          new-status   (:status patch)
          new-amount   (:amountCents patch)]
      (if (and installment?
               (not (loan/amount-change-allowed? (:status row) new-status (:amount_cents row) new-amount)))
        paid-amount-locked
        (let [where {:budget_month_id month-id :id line-id}]
          (db/update-line! tx (month/line-patch->row month-id line-id patch))
          (when installment?
            (let [change (loan/status-change (:status row) new-status
                                             (:bill_remaining_balance_cents row)
                                             (or new-amount (:amount_cents row))
                                             (:balance_applied_cents row))]
              (when-not (= :no-change change)
                (db.bills/update-bill-balance! tx {:id                      (:bill_id row)
                                                   :remaining_balance_cents (:balance change)})
                (db/update-line-balance! tx (assoc where
                                                   :balance_applied_cents (:applied change)
                                                   :balance_after_cents (:balance-after change))))))
          {:status 200 :body (month/row->line (db/get-line tx where))})))
    line-not-found))

(defn update-line-handler
  "PATCH a line's status and/or amount. One transaction covers the reads, the
  line and the installment bill's balance, so the bill's balance and the line's
  stored applied amount never disagree."
  [{:keys [datasource parameters]}]
  (jdbc/with-transaction [tx datasource]
    (if-let [{:keys [id]} (db/get-month tx {:month (get-in parameters [:path :ym])})]
      (change-line! tx id (get-in parameters [:path :id]) (:body parameters))
      month-not-found)))

;; --- month edits: one-off lines and moving a line ---------------------------

(defn- with-line
  "Calls (f month-row line) for line :id of the month named by :ym, or 404s
  (unknown month, unknown line, or a line of another month)."
  [{:keys [datasource parameters] :as request} f]
  (with-month request
    (fn [{:keys [id] :as month-row}]
      (if-let [row (db/get-line datasource {:budget_month_id id
                                            :id (get-in parameters [:path :id])})]
        (f month-row (month/row->line row))
        line-not-found))))

(defn create-one-off-handler [{:keys [datasource parameters] :as request}]
  (with-month request
    (fn [{:keys [id month]}]
      (let [one-off (month/prepare-one-off (:body parameters))]
        (if-let [error (month/validate-one-off month one-off)]
          {:status 400 :body {:error error}}
          {:status 201
           :body (month/row->line
                  (db/insert-line! datasource (month/line->row id (month/one-off->line one-off))))})))))

(defn update-one-off-handler [{:keys [datasource parameters] :as request}]
  (with-line request
    (fn [{:keys [id month]} line]
      (if-not (month/one-off? line)
        cannot-change-copied
        (let [one-off (month/prepare-one-off (assoc (:body parameters) :half (:half line)))]
          (if-let [error (month/validate-one-off month one-off)]
            {:status 400 :body {:error error}}
            (if-let [row (db/update-one-off! datasource
                                             (assoc (month/line->row id (month/one-off->line one-off))
                                                    :id (:id line)))]
              {:status 200 :body (month/row->line row)}
              line-not-found)))))))

(defn delete-one-off-handler [{:keys [datasource] :as request}]
  (with-line request
    (fn [{:keys [id]} line]
      (cond
        (not (month/one-off? line)) cannot-change-copied
        (pos? (db/delete-one-off! datasource {:budget_month_id id :id (:id line)})) {:status 204}
        :else line-not-found))))

(defn move-line-handler [{:keys [datasource parameters] :as request}]
  (with-line request
    (fn [{:keys [id]} line]
      (let [half (get-in parameters [:body :half])]
        (if (= half (:half line))
          {:status 200 :body line}
          (if (db/update-line-half! datasource {:budget_month_id id
                                                :id (:id line)
                                                :half half})
            ;; Re-read through the joined query so the line carries installment.
            {:status 200 :body (month/row->line (db/get-line datasource {:budget_month_id id
                                                                         :id (:id line)}))}
            line-not-found))))))

;; --- routes ------------------------------------------------------------------

(def routes
  ["/months"
   [""
    {:get  {:summary   "List every stored budget month, newest first"
            :responses {200 {:body MonthList}
                        400 {:body ErrorBody}}
            :handler   list-handler}
     :post {:summary    "Create a budget month from the active bills"
            :parameters {:body MonthInput}
            :responses  {201 {:body MonthBody}
                         400 {:body ErrorBody}
                         409 {:body ErrorBody}}
            :handler    create-handler}}]
   ["/:ym"
    {:parameters {:path YmPath}}
    [""
     {:get {:summary   "A budget month: lines and income by half, with totals"
            :responses {200 {:body MonthBody}
                        400 {:body ErrorBody}
                        404 {:body ErrorBody}}
            :handler   get-handler}}]
    ["/income"
     {:post {:summary    "Add an income entry to a half"
             :parameters {:body IncomeInput}
             :responses  {201 {:body Income}
                          400 {:body ErrorBody}
                          404 {:body ErrorBody}}
             :handler    create-income-handler}}]
    ["/income/:id"
     {:parameters {:path IncomePath}
      :put    {:summary    "Change an income entry's amount and label"
               :parameters {:body IncomeUpdate}
               :responses  {200 {:body Income}
                            400 {:body ErrorBody}
                            404 {:body ErrorBody}}
               :handler    update-income-handler}
      :delete {:summary   "Remove an income entry"
               :responses {204 {}
                           400 {:body ErrorBody}
                           404 {:body ErrorBody}}
               :handler   delete-income-handler}}]
    ["/lines"
     {:post {:summary    "Add a one-off line (no source bill, never copied) to a half of this month"
             :parameters {:body OneOffInput}
             :responses  {201 {:body Line}
                          400 {:body ErrorBody}
                          404 {:body ErrorBody}}
             :handler    create-one-off-handler}}]
    ["/lines/:id"
     {:parameters {:path LinePath}}
     [""
      {:patch  {:summary    "Pay run: set a line's status and/or its amount for this month only (an installment line's paid status also moves its bill's balance; 409 for an amount change while it stays paid)"
                :parameters {:body LinePatch}
                :responses  {200 {:body Line}
                             400 {:body ErrorBody}
                             404 {:body ErrorBody}
                             409 {:body ErrorBody}}
                :handler    update-line-handler}
       :put    {:summary    "Edit a one-off line (409 for a copied line)"
                :parameters {:body OneOffUpdate}
                :responses  {200 {:body Line}
                             400 {:body ErrorBody}
                             404 {:body ErrorBody}
                             409 {:body ErrorBody}}
                :handler    update-one-off-handler}
       :delete {:summary   "Remove a one-off line (409 for a copied line)"
                :responses {204 {}
                            400 {:body ErrorBody}
                            404 {:body ErrorBody}
                            409 {:body ErrorBody}}
                :handler   delete-one-off-handler}}]
     ["/half"
      {:put {:summary    "Move a line to a half for this month only (the source bill's half is unchanged)"
             :parameters {:body HalfMove}
             :responses  {200 {:body Line}
                          400 {:body ErrorBody}
                          404 {:body ErrorBody}}
             :handler    move-line-handler}}]]]])
