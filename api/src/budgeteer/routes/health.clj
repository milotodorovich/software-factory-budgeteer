(ns budgeteer.routes.health
  "GET /api/health: is the API up and can it reach the database?"
  (:require [budgeteer.db :as db]))

(def HealthOk
  [:map
   [:status [:= "ok"]]
   [:db [:= "ok"]]])

(def ErrorBody
  [:map [:error :string]])

(defn handler [{:keys [datasource]}]
  (if (try
        (= 1 (:ok (db/ping datasource)))
        (catch Exception _ false))
    {:status 200 :body {:status "ok" :db "ok"}}
    {:status 503 :body {:error "database unavailable"}}))

(def routes
  ["/health"
   {:get {:summary "API and database health"
          :responses {200 {:body HealthOk}
                      503 {:body ErrorBody}}
          :handler handler}}])
