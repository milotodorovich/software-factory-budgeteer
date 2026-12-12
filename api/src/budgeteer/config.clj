(ns budgeteer.config
  "Loads resources/config.edn with Aero for a profile (:dev, :test or :prod)."
  (:require [aero.core :as aero]
            [clojure.java.io :as io]))

(def profiles #{:dev :test :prod})

(def allowed-hosts
  "The only bind hosts accepted. 0.0.0.0 is for inside the container only."
  #{"127.0.0.1" "0.0.0.0"})

(defn- validate-host! [config]
  (let [host (get-in config [:http :host])]
    (when-not (allowed-hosts host)
      (throw (ex-info (str "Invalid :http :host " (pr-str host)
                           " (BIND_HOST must be 127.0.0.1 or 0.0.0.0)")
                      {:host host})))
    config))

(defn load-config
  "Reads config.edn for `profile`. `overrides` (optional) is deep-merged on top,
  which is how tests pick a temp database and port 0. Throws if :http :host is
  not 127.0.0.1 or 0.0.0.0."
  ([profile] (load-config profile {}))
  ([profile overrides]
   (when-not (profiles profile)
     (throw (ex-info (str "Unknown profile " profile) {:profile profile})))
   (let [config (aero/read-config (io/resource "config.edn") {:profile profile})]
     (validate-host!
      (merge-with (fn [a b] (if (and (map? a) (map? b)) (merge a b) b))
                  config
                  overrides)))))
