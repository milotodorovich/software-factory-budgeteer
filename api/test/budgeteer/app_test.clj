(ns budgeteer.app-test
  "Handler-level tests (no Jetty) for the health failure path and static serving."
  (:require [budgeteer.app :as app]
            [budgeteer.db :as db]
            [budgeteer.test-system :as ts]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [com.stuartsierra.component :as component]
            [jsonista.core :as json])
  (:import (java.sql SQLException)
           (javax.sql DataSource)))

(defn- body-str [resp]
  (let [b (:body resp)]
    (cond (string? b) b
          (nil? b) nil
          :else (slurp b))))

(defn- json-body [resp]
  (json/read-value (body-str resp) json/keyword-keys-object-mapper))

(defn- request [method uri]
  {:request-method method :uri uri :headers {"accept" "application/json"}})

(def broken-datasource
  (reify DataSource
    (getConnection [_] (throw (SQLException. "disk on fire")))
    (getConnection [_ _ _] (throw (SQLException. "disk on fire")))))

(deftest health-reports-database-failure
  (let [handler (app/build-handler {:datasource broken-datasource :public-root "no-such-public-root"})
        resp    (handler (request :get "/api/health"))]
    (is (= 503 (:status resp)))
    (is (str/starts-with? (get-in resp [:headers "Content-Type"]) "application/json"))
    (is (= {:error "database unavailable"} (json-body resp)))))

(deftest health-ok-with-real-database
  (let [database (component/start (db/new-database {:path (ts/temp-db-path)}))
        handler  (app/build-handler {:datasource (:datasource database) :public-root "no-such-public-root"})
        resp     (handler (request :get "/api/health"))]
    (is (= 200 (:status resp)))
    (is (= {:status "ok" :db "ok"} (json-body resp)))))

(deftest api-errors-are-json
  (let [handler (app/build-handler {:datasource broken-datasource :public-root "test-public"})]
    (testing "unknown /api path"
      (let [resp (handler (request :get "/api/nope/deeper"))]
        (is (= 404 (:status resp)))
        (is (string? (:error (json-body resp))))))
    (testing "bare /api"
      (is (= 404 (:status (handler (request :get "/api"))))))
    (testing "wrong method on a known route"
      (let [resp (handler (request :post "/api/health"))]
        (is (= 405 (:status resp)))
        (is (string? (:error (json-body resp))))))))

(deftest static-files-and-index-fallback
  ;; test-resources/test-public stands in for a built web app.
  (let [handler (app/build-handler {:datasource broken-datasource :public-root "test-public"})]
    (testing "an existing file is served as itself"
      (let [resp (handler (request :get "/assets/app.js"))]
        (is (= 200 (:status resp)))
        (is (str/includes? (body-str resp) "test-asset"))
        (is (str/starts-with? (get-in resp [:headers "Content-Type"]) "text/javascript"))))
    (testing "/ serves index.html"
      (let [resp (handler (request :get "/"))]
        (is (= 200 (:status resp)))
        (is (str/includes? (body-str resp) "test-index"))
        (is (str/starts-with? (get-in resp [:headers "Content-Type"]) "text/html"))))
    (testing "client routes fall back to index.html"
      (let [resp (handler (request :get "/anything/deep"))]
        (is (= 200 (:status resp)))
        (is (str/includes? (body-str resp) "test-index"))))
    (testing "path traversal does not escape the public folder"
      (let [resp (handler (request :get "/../config.edn"))]
        (is (not (str/includes? (or (body-str resp) "") ":profile")))))))

(deftest no-web-build-is-a-404
  (let [handler (app/build-handler {:datasource broken-datasource :public-root "no-such-public-root"})]
    (is (= 404 (:status (handler (request :get "/")))))
    (is (= 404 (:status (handler (request :get "/anything/deep")))))))
