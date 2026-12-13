(ns budgeteer.test-system
  "Helpers for system tests: a :test system on port 0 with a temp-file SQLite."
  (:require [budgeteer.config :as config]
            [budgeteer.system :as system]
            [com.stuartsierra.component :as component]
            [hugsql.adapter.next-jdbc :as next-adapter]
            [clojure.string :as str]
            [hugsql.core :as hugsql]
            [jsonista.core :as json])
  (:import (java.io File)
           (java.net URI)
           (java.net.http HttpClient HttpRequest HttpRequest$BodyPublishers HttpResponse$BodyHandlers)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)))

;; create-fixture-table!, insert-fixture-row!: build a hand-made SQLite file
;; (test-resources/sql/test_fixture.sql).
(hugsql/def-db-fns "sql/test_fixture.sql"
  {:adapter (next-adapter/hugsql-adapter-next-jdbc)})

(defn temp-db-path
  "A database path inside a fresh temp dir, in a sub-folder that does not exist yet."
  []
  (let [dir (.toFile (Files/createTempDirectory "budgeteer-test" (make-array FileAttribute 0)))]
    (.getPath (File. dir "nested/budgeteer.db"))))

(defn test-config [db-path & [overrides]]
  (config/load-config :test (merge-with merge
                                        {:http {:port 0}
                                         :db {:path db-path}
                                         ;; no web build needed: point at a folder that is absent
                                         :web {:public-root "no-such-public-root"}}
                                        overrides)))

(defn start! [db-path & [overrides]]
  (component/start (system/new-system (test-config db-path overrides))))

(defmacro with-system [[binding db-path & [overrides]] & body]
  `(let [~binding (start! ~db-path ~overrides)]
     (try ~@body (finally (component/stop ~binding)))))

(defn base-url [sys]
  (str "http://127.0.0.1:" (get-in sys [:web-server :bound-port])))

(def ^:private client (HttpClient/newHttpClient))

(defn http-request
  "Sends `method` (:get :post :put :patch :delete) to a path on the running system. A
  map or vector `body` is sent as JSON; a string is sent as-is (with a JSON
  content type), for malformed-body tests. Returns {:status :content-type :body :json}."
  [sys method path & [body]]
  (let [publisher (cond
                    (nil? body)    (HttpRequest$BodyPublishers/noBody)
                    (string? body) (HttpRequest$BodyPublishers/ofString body)
                    :else          (HttpRequest$BodyPublishers/ofString (json/write-value-as-string body)))
        req   (-> (HttpRequest/newBuilder (URI/create (str (base-url sys) path)))
                  (.header "Accept" "application/json")
                  (cond-> (some? body) (.header "Content-Type" "application/json"))
                  (.method (str/upper-case (name method)) publisher)
                  (.build))
        resp  (.send ^HttpClient client req (HttpResponse$BodyHandlers/ofString))
        body  (.body resp)
        ctype (-> resp .headers (.firstValue "content-type") (.orElse ""))]
    {:status (.statusCode resp)
     :content-type ctype
     :body body
     :json (when (.startsWith ^String ctype "application/json")
             (json/read-value body json/keyword-keys-object-mapper))}))

(defn http-get
  "GET a path on the running system. Returns {:status :content-type :body :json}."
  [sys path]
  (http-request sys :get path))

(defn http-post [sys path & [body]] (http-request sys :post path body))
(defn http-put [sys path & [body]] (http-request sys :put path body))
(defn http-patch [sys path & [body]] (http-request sys :patch path body))
(defn http-delete [sys path] (http-request sys :delete path))
