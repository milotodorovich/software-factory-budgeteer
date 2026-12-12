(ns budgeteer.db
  "Database component: a next.jdbc datasource over SQLite, migrated with Ragtime on start.
  All queries are HugSQL functions generated from resources/sql/*.sql."
  (:require [clojure.java.io :as io]
            [com.stuartsierra.component :as component]
            [hugsql.adapter.next-jdbc :as next-adapter]
            [hugsql.core :as hugsql]
            [next.jdbc :as jdbc]
            [ragtime.core :as ragtime]
            [ragtime.next-jdbc :as ragtime-jdbc]))

(hugsql/def-db-fns "sql/health.sql"
  {:adapter (next-adapter/hugsql-adapter-next-jdbc)})

(defn migrate!
  "Applies every migration under resources/migrations/ that has not been applied yet."
  [datasource]
  (let [store      (ragtime-jdbc/sql-database datasource)
        migrations (ragtime-jdbc/load-resources "migrations")]
    (ragtime/migrate-all store (ragtime/into-index migrations) migrations)))

(defn- ensure-parent-dir! [path]
  (when-let [parent (.getParentFile (.getAbsoluteFile (io/file path)))]
    (.mkdirs parent)))

(defrecord Database [path datasource]
  component/Lifecycle
  (start [this]
    (if datasource
      this
      (do
        (ensure-parent-dir! path)
        (let [ds (jdbc/get-datasource {:dbtype "sqlite" :dbname path})]
          (migrate! ds)
          (assoc this :datasource ds)))))
  (stop [this]
    ;; A plain next.jdbc datasource opens a connection per call, so there is
    ;; nothing pooled to close; dropping the reference releases it.
    (assoc this :datasource nil)))

(defn new-database [{:keys [path]}]
  (map->Database {:path path}))
