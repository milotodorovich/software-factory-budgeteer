(ns budgeteer.system-test
  (:require [budgeteer.db :as db]
            [budgeteer.test-system :as ts :refer [http-get with-system]]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [com.stuartsierra.component :as component]))

(deftest health-over-http
  (let [path (ts/temp-db-path)]
    (is (not (.exists (io/file path))) "precondition: no database file yet")
    (with-system [sys path]
      (testing "GET /api/health returns 200 ok/ok as JSON"
        (let [resp (http-get sys "/api/health")]
          (is (= 200 (:status resp)))
          (is (str/starts-with? (:content-type resp) "application/json"))
          (is (= {:status "ok" :db "ok"} (:json resp)))))
      (testing "unknown /api path is a JSON 404, never index.html"
        (let [resp (http-get sys "/api/nope")]
          (is (= 404 (:status resp)))
          (is (str/starts-with? (:content-type resp) "application/json"))
          (is (string? (get-in resp [:json :error])))))
      (testing "without a web build, client routes 404 and do not crash"
        (is (= 404 (:status (http-get sys "/anything/deep"))))
        (is (= 404 (:status (http-get sys "/"))))
        (is (= 200 (:status (http-get sys "/api/health"))) "still serving after the 404s")))
    (testing "the temp database file exists afterwards (parent folder was created)"
      (is (.exists (io/file path))))))

(deftest binds-to-localhost-only
  (with-system [sys (ts/temp-db-path)]
    (is (= "127.0.0.1" (get-in sys [:web-server :bound-host])))
    (is (pos? (get-in sys [:web-server :bound-port])))))

(deftest migrations-apply-once
  (let [path (ts/temp-db-path)]
    (with-system [sys path]
      (let [ds (get-in sys [:database :datasource])]
        (is (= 1 (:n (db/table-exists ds {:name "meta"}))) "meta table created")
        (is (= 1 (:n (db/migration-count ds))))))
    (testing "starting again on the same file succeeds and does not re-apply"
      (with-system [sys path]
        (let [ds (get-in sys [:database :datasource])]
          (is (= 1 (:n (db/migration-count ds))))
          (is (= 200 (:status (http-get sys "/api/health")))))))))

(deftest restart-after-stop
  (let [sys (ts/start! (ts/temp-db-path))
        stopped (component/stop sys)]
    (is (nil? (get-in stopped [:web-server :server])))
    (is (nil? (get-in stopped [:database :datasource])))
    (is (nil? (get-in stopped [:app :handler])))
    (let [restarted (component/start stopped)]
      (try
        (is (= 200 (:status (http-get restarted "/api/health"))))
        (finally (component/stop restarted))))))
