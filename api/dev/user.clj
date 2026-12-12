(ns user
  "REPL workflow: (go) starts the :dev system, (reset) reloads changed code and
  restarts it, (stop) stops it, `system` holds the running system.
  The ring handler is built on start, so route changes need (reset)."
  (:require [budgeteer.config :as config]
            [budgeteer.system :as budgeteer-system]
            [clojure.tools.namespace.repl :as tn]
            [com.stuartsierra.component.repl :refer [reset set-init start stop system]]))

(tn/set-refresh-dirs "src" "dev")

(set-init (fn [_] (budgeteer-system/new-system (config/load-config :dev))))

(defn go
  "Starts the :dev system (PORT, default 3000)."
  []
  (start))

(comment
  (go)
  (reset)
  (stop)
  system)
