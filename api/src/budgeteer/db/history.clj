(ns budgeteer.db.history
  "Read-only HugSQL functions for the history, generated from
  resources/sql/history.sql: all-lines, all-income, lines-by-bill.
  Rows use the tables' snake_case columns; see budgeteer.domain.history."
  (:require [hugsql.adapter.next-jdbc :as next-adapter]
            [hugsql.core :as hugsql]))

(hugsql/def-db-fns "sql/history.sql"
  {:adapter (next-adapter/hugsql-adapter-next-jdbc)})
