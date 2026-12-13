(ns budgeteer.routes.history
  "The read-only history summary: GET /api/history lists every stored budget
  month, newest first, with each half's totals and the month's.

  Kept out of /api/months so it cannot clash with /api/months/:ym. The per-bill
  history lives with the bills, at GET /api/bills/:id/history.

  Handlers are thin: three reads (months, every line, every income entry: a
  fixed number of queries, not one per month), then
  budgeteer.domain.history/month-summaries, which reuses the month totals."
  (:require [budgeteer.db.history :as db]
            [budgeteer.db.months :as db.months]
            [budgeteer.domain.history :as history]
            [budgeteer.routes.bills :refer [ErrorBody]]
            [budgeteer.routes.months :refer [Totals YearMonth]]
            [next.jdbc :as jdbc]))

;; --- schemas -----------------------------------------------------------------

(def MonthSummary
  [:map
   [:month YearMonth]
   [:halves [:map [:first Totals] [:second Totals]]]
   [:totals Totals]])

(def HistoryBody
  [:map [:months [:vector MonthSummary]]])

;; --- handler -----------------------------------------------------------------

(defn list-handler [{:keys [datasource]}]
  ;; One transaction, so the three reads see the same snapshot even if
  ;; a month is created or edited meanwhile.
  (jdbc/with-transaction [tx datasource]
    {:status 200
     :body {:months (history/month-summaries (db.months/list-months tx)
                                             (db/all-lines tx)
                                             (db/all-income tx))}}))

;; --- routes ------------------------------------------------------------------

(def routes
  ["/history"
   {:get {:summary   "Every stored budget month, newest first, with each half's totals and the month's"
          :responses {200 {:body HistoryBody}
                      400 {:body ErrorBody}}
          :handler   list-handler}}])
