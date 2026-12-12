(ns budgeteer.db
  "Database component: a next.jdbc datasource over SQLite. On start it backs up an
  existing database file (budgeteer.backup), then migrates with Ragtime.
  All queries are HugSQL functions generated from resources/sql/*.sql."
  (:require [budgeteer.backup :as backup]
            [clojure.java.io :as io]
            [com.stuartsierra.component :as component]
            [hugsql.adapter.next-jdbc :as next-adapter]
            [hugsql.core :as hugsql]
            [next.jdbc :as jdbc]
            [ragtime.core :as ragtime]
            [ragtime.next-jdbc :as ragtime-jdbc])
  (:import (java.time LocalDateTime)))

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

(defrecord Database [path datasource clock]
  ;; clock (optional): a zero-arg fn returning a LocalDateTime, used to name the
  ;; backup. Defaults to (LocalDateTime/now) in the JVM's default zone.
  component/Lifecycle
  (start [this]
    (if datasource
      this
      (do
        (ensure-parent-dir! path)
        ;; Back up an existing file before anything opens it or migrates it.
        ;; If the backup throws, start fails and migrations never run.
        (backup/backup! path (if clock (clock) (LocalDateTime/now)))
        (let [ds (jdbc/get-datasource {:dbtype "sqlite" :dbname path})]
          (migrate! ds)
          (assoc this :datasource ds)))))
  (stop [this]
    ;; A plain next.jdbc datasource opens a connection per call, so there is
    ;; nothing pooled to close; dropping the reference releases it.
    (assoc this :datasource nil)))

(defn new-database [{:keys [path clock]}]
  (map->Database {:path path :clock clock}))
