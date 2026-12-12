(ns budgeteer.system
  "The Component system: Database -> App -> WebServer."
  (:require [budgeteer.app :as app]
            [budgeteer.db :as db]
            [budgeteer.server :as server]
            [com.stuartsierra.component :as component]))

(defn new-system [config]
  (component/system-map
   :database   (db/new-database (:db config))
   :app        (component/using (app/new-app (:web config)) [:database])
   :web-server (component/using (server/new-web-server (:http config)) [:app])))
