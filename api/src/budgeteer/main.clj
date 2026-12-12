(ns budgeteer.main
  "Entry point for `clojure -M:run [profile]` and the uberjar."
  (:require [budgeteer.config :as config]
            [budgeteer.system :as system]
            [com.stuartsierra.component :as component])
  (:gen-class))

(defn -main [& [profile]]
  (let [profile (keyword (or profile (System/getenv "BUDGETEER_PROFILE") "prod"))
        cfg     (config/load-config profile)
        sys     (component/start (system/new-system cfg))
        {:keys [bound-host bound-port]} (:web-server sys)]
    (.addShutdownHook (Runtime/getRuntime)
                      (Thread. ^Runnable (fn [] (component/stop sys))))
    (println (format "Budgeteer (%s) listening on http://%s:%d/ (database %s)"
                     (name profile) bound-host bound-port (get-in cfg [:db :path])))
    (.join ^org.eclipse.jetty.server.Server (get-in sys [:web-server :server]))))
