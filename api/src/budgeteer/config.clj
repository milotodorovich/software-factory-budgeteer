(ns budgeteer.config
  "Loads resources/config.edn with Aero for a profile (:dev, :test or :prod)."
  (:require [aero.core :as aero]
            [clojure.java.io :as io]))

(def profiles #{:dev :test :prod})

(defn load-config
  "Reads config.edn for `profile`. `overrides` (optional) is deep-merged on top,
  which is how tests pick a temp database and port 0."
  ([profile] (load-config profile {}))
  ([profile overrides]
   (when-not (profiles profile)
     (throw (ex-info (str "Unknown profile " profile) {:profile profile})))
   (let [config (aero/read-config (io/resource "config.edn") {:profile profile})]
     (merge-with (fn [a b] (if (and (map? a) (map? b)) (merge a b) b))
                 config
                 overrides))))
