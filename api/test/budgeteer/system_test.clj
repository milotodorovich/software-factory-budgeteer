(ns budgeteer.system-test
  (:require [babashka.fs :as fs]
            [budgeteer.db :as db]
            [budgeteer.test-system :as ts :refer [http-get with-system]]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [com.stuartsierra.component :as component]
            [java-time.api :as jt]
            [next.jdbc]))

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

(def expected-migrations
  "One per *.up.sql under resources/migrations/ (001-meta, 002-bills,
  003-budget-months, 004-installment-loans)."
  4)

(deftest migrations-apply-once
  (let [path (ts/temp-db-path)]
    (with-system [sys path]
      (let [ds (get-in sys [:database :datasource])]
        (is (= 1 (:n (db/table-exists ds {:name "meta"}))) "meta table created")
        (is (= 1 (:n (db/table-exists ds {:name "bills"}))) "bills table created")
        (is (= expected-migrations (:n (db/migration-count ds))))))
    (testing "starting again on the same file succeeds and does not re-apply"
      (with-system [sys path]
        (let [ds (get-in sys [:database :datasource])]
          (is (= expected-migrations (:n (db/migration-count ds))))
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

;; --- backup on start ---------------------------------------------------------

(defn- backups-dir [path]
  (fs/path (fs/parent path) "backups"))

(defn- backup-files [path]
  (sort-by fs/file-name (fs/list-dir (backups-dir path))))

(defn- file-bytes [f]
  (vec (fs/read-all-bytes f)))

(deftest backup-on-start
  (let [path (ts/temp-db-path)]
    (testing "first start on a new path: no backups/ folder"
      (with-system [sys path]
        (is (= 200 (:status (http-get sys "/api/health")))))
      (is (fs/exists? path))
      (is (not (fs/exists? (backups-dir path)))))
    (let [after-first-stop (file-bytes path)]
      (testing "second start on the same path: one backup, identical to the file after the first stop"
        (with-system [sys path]
          (is (= 200 (:status (http-get sys "/api/health")))))
        (let [files (backup-files path)]
          (is (= 1 (count files)))
          (is (re-matches #"budgeteer-\d{8}-\d{6}(-\d+)?\.db" (fs/file-name (first files))))
          (is (= after-first-stop (file-bytes (first files))))))
      (testing "a third immediate start: two distinct backups"
        (with-system [sys path]
          (is (= 200 (:status (http-get sys "/api/health")))))
        (let [files (backup-files path)]
          (is (= 2 (count files)))
          (is (= 2 (count (set (map fs/file-name files))))))))))

(deftest backup-same-second-gets-suffix
  (let [path  (ts/temp-db-path)
        now   (jt/local-date-time 2026 12 1 8 30 0)
        clock (constantly now)]
    (dotimes [_ 3]
      (with-system [_sys path {:db {:clock clock}}]))
    (is (= ["budgeteer-20261201-083000-2.db" "budgeteer-20261201-083000.db"]
           (map fs/file-name (backup-files path))))))

(defn- hand-made-sqlite!
  "A SQLite file with one table and a row, and no Ragtime migrations applied."
  [path]
  (fs/create-dirs (fs/parent path))
  (let [ds (next.jdbc/get-datasource {:dbtype "sqlite" :dbname path})]
    (ts/create-fixture-table! ds)
    (ts/insert-fixture-row! ds {:note "real history"}))
  (file-bytes path))

(deftest backup-is-taken-before-migrations
  (let [path   (ts/temp-db-path)
        before (hand-made-sqlite! path)]
    (with-system [sys path]
      (let [ds (get-in sys [:database :datasource])]
        (is (= expected-migrations (:n (db/migration-count ds))) "migrations ran after the backup")))
    (let [files (backup-files path)]
      (is (= 1 (count files)))
      (is (= before (file-bytes (first files))) "backup has the bytes from before the start")
      (is (not= before (file-bytes path)) "the live file was migrated"))))

(deftest failed-backup-blocks-start
  (let [path   (ts/temp-db-path)
        before (hand-made-sqlite! path)]
    (spit (str (backups-dir path)) "a file where backups/ should be")
    (let [e (try (ts/start! path) nil (catch Exception e e))
          messages (->> e (iterate ex-cause) (take-while some?) (map ex-message))]
      (is (some? e) "start fails")
      (is (some #(and % (str/includes? % (str (fs/path (backups-dir path) "budgeteer-")))) messages)
          "the exception names the backup path"))
    (is (= before (file-bytes path)) "the database file is untouched")
    (let [ds (next.jdbc/get-datasource {:dbtype "sqlite" :dbname path})]
      (is (zero? (:n (db/table-exists ds {:name "ragtime_migrations"}))) "migrations did not run"))))
