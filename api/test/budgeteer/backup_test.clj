(ns budgeteer.backup-test
  "Unit tests for budgeteer.backup (file system only, no database)."
  (:require [budgeteer.backup :as backup]
            [clojure.java.io :as io]
            [clojure.test :refer [deftest is testing]])
  (:import (java.io File)
           (java.nio.file Files)
           (java.nio.file.attribute FileAttribute)
           (java.time LocalDateTime)
           (java.util Arrays)))

(defn- temp-dir ^File []
  (.toFile (Files/createTempDirectory "budgeteer-backup-test" (make-array FileAttribute 0))))

(defn- bytes-of [f] (Files/readAllBytes (.toPath (io/file f))))

(defn- same-bytes? [a b] (Arrays/equals ^bytes (bytes-of a) ^bytes (bytes-of b)))

(defn- write-bytes! [f ^bytes bs] (Files/write (.toPath (io/file f)) bs (make-array java.nio.file.OpenOption 0)))

(defn- some-bytes [] (byte-array (map unchecked-byte (range 0 512))))

(defn- backup-files [^File dir]
  (sort (map #(.getName ^File %) (.listFiles (io/file dir "backups")))))

(def fixed-now (LocalDateTime/of 2026 3 7 9 5 4))

(deftest existing-file-gets-one-identical-backup
  (let [dir (temp-dir)
        db  (io/file dir "budgeteer.db")]
    (write-bytes! db (some-bytes))
    (let [result (backup/backup! (.getPath db) (LocalDateTime/now))]
      (is (instance? File result))
      (is (= 1 (count (backup-files dir))) "exactly one file in backups/")
      (is (re-matches #"budgeteer-\d{8}-\d{6}\.db" (first (backup-files dir))))
      (is (= (io/file dir "backups") (.getParentFile ^File result)))
      (is (same-bytes? db result) "byte-for-byte identical")
      (is (= (vec (some-bytes)) (vec (bytes-of db))) "the database file is untouched"))))

(deftest fixed-clock-gives-exact-name
  (let [dir (temp-dir)
        db  (io/file dir "budgeteer.db")]
    (write-bytes! db (some-bytes))
    (is (= "budgeteer-20260307-090504.db" (.getName ^File (backup/backup! (.getPath db) fixed-now))))
    (is (= "budgeteer-20260307-090504.db" (backup/backup-name fixed-now 1)))
    (is (= "budgeteer-20260307-090504-3.db" (backup/backup-name fixed-now 3)))))

(deftest missing-file-means-no-backup
  (let [dir (temp-dir)
        db  (io/file dir "budgeteer.db")]
    (is (nil? (backup/backup! (.getPath db) fixed-now)))
    (is (not (.exists (io/file dir "backups"))) "backups/ is not created")))

(deftest backup-dir-is-next-to-the-database
  (let [dir (temp-dir)]
    (is (= (io/file dir "backups") (backup/backup-dir (.getPath (io/file dir "budgeteer.db"))))))
  (testing "a bare relative file name resolves against the working directory"
    (is (= (io/file (.getAbsoluteFile (io/file "")) "backups")
           (backup/backup-dir "budgeteer.db")))))

(deftest name-collision-gets-a-suffix
  (let [dir (temp-dir)
        db  (io/file dir "budgeteer.db")]
    (write-bytes! db (byte-array [1 2 3]))
    (let [first-backup (backup/backup! (.getPath db) fixed-now)]
      (write-bytes! db (byte-array [4 5 6 7]))
      (let [second-backup (backup/backup! (.getPath db) fixed-now)
            third-backup  (backup/backup! (.getPath db) fixed-now)]
        (is (= "budgeteer-20260307-090504.db" (.getName ^File first-backup)))
        (is (= "budgeteer-20260307-090504-2.db" (.getName ^File second-backup)))
        (is (= "budgeteer-20260307-090504-3.db" (.getName ^File third-backup)))
        (is (= [1 2 3] (vec (bytes-of first-backup))) "the first backup is unchanged")
        (is (= [4 5 6 7] (vec (bytes-of second-backup))))
        (is (= 3 (count (backup-files dir))))))))

(deftest backups-are-never-deleted
  (let [dir (temp-dir)
        db  (io/file dir "budgeteer.db")]
    (write-bytes! db (some-bytes))
    (dotimes [i 25]
      (backup/backup! (.getPath db) (.plusSeconds fixed-now i)))
    (is (= 25 (count (backup-files dir))) "no retention limit")))

(deftest failed-copy-throws-naming-the-backup-path
  (testing "backups/ blocked by a regular file"
    (let [dir (temp-dir)
          db  (io/file dir "budgeteer.db")]
      (write-bytes! db (some-bytes))
      (spit (io/file dir "backups") "not a folder")
      (let [e (try (backup/backup! (.getPath db) fixed-now) nil
                   (catch clojure.lang.ExceptionInfo e e))
            expected (.getPath (io/file dir "backups" "budgeteer-20260307-090504.db"))]
        (is (some? e) "throws")
        (is (.contains (ex-message e) expected) "message names the backup path")
        (is (= expected (:backup-path (ex-data e)))))))
  (testing "backups/ not writable"
    (let [dir     (temp-dir)
          db      (io/file dir "budgeteer.db")
          backups (io/file dir "backups")]
      (write-bytes! db (some-bytes))
      (.mkdirs backups)
      (.setWritable backups false false)
      (try
        ;; Root ignores permissions; only assert when the folder really is read-only.
        (when-not (.canWrite backups)
          (let [e (try (backup/backup! (.getPath db) fixed-now) nil
                       (catch clojure.lang.ExceptionInfo e e))]
            (is (some? e) "throws")
            (is (.contains (ex-message e) (.getPath (io/file backups "budgeteer-20260307-090504.db"))))))
        (finally (.setWritable backups true false))))))
