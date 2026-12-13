(ns budgeteer.db.bills
  "HugSQL functions for the bills table, generated from resources/sql/bills.sql:
  list-bills, get-bill, insert-bill!, update-bill!, set-bill-active!, update-bill-balance!.
  Rows use the table's snake_case columns; see budgeteer.domain.bill for mapping."
  (:require [hugsql.adapter.next-jdbc :as next-adapter]
            [hugsql.core :as hugsql]))

(hugsql/def-db-fns "sql/bills.sql"
  {:adapter (next-adapter/hugsql-adapter-next-jdbc)})
