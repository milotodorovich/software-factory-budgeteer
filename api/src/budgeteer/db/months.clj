(ns budgeteer.db.months
  "HugSQL functions for budget months, generated from resources/sql/months.sql:
  list-months, get-month, insert-month!, insert-line!, lines-by-month,
  income-by-month, insert-income!, update-income!, delete-income!, update-line!,
  get-line, update-one-off!, delete-one-off!, update-line-half!,
  update-line-balance!.
  Rows use the tables' snake_case columns; see budgeteer.domain.month for mapping."
  (:require [hugsql.adapter.next-jdbc :as next-adapter]
            [hugsql.core :as hugsql]))

(hugsql/def-db-fns "sql/months.sql"
  {:adapter (next-adapter/hugsql-adapter-next-jdbc)})
