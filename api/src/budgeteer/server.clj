(ns budgeteer.server
  "WebServer component: Jetty, bound to :http :host, which is 127.0.0.1 unless
  BIND_HOST=0.0.0.0 (set only inside the container image; see config.edn)."
  (:require [com.stuartsierra.component :as component]
            [ring.adapter.jetty :as jetty])
  (:import (org.eclipse.jetty.server Server ServerConnector)))

(defn- connector ^ServerConnector [^Server server]
  (first (.getConnectors server)))

(defrecord WebServer [host port app server]
  component/Lifecycle
  (start [this]
    (if server
      this
      (let [s (jetty/run-jetty (:handler app)
                               {:host host :port port :join? false})]
        (assoc this
               :server s
               :bound-host (.getHost (connector s))
               :bound-port (.getLocalPort (connector s))))))
  (stop [this]
    (when server
      (.stop ^Server server)
      (.join ^Server server))
    (assoc this :server nil :bound-host nil :bound-port nil)))

(defn new-web-server [{:keys [host port]}]
  (map->WebServer {:host host :port port}))
