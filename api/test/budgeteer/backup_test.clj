(ns budgeteer.backup-test
  "Unit tests for budgeteer.backup (file system only, no database)."
  (:require [babashka.fs :as fs]
            [budgeteer.backup :as backup]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [java-time.api :as jt]))

(defn- temp-dir [] (fs/create-temp-dir {:prefix "budgeteer-backup-test"}))

(defn- bytes-of [f] (vec (fs/read-all-bytes f)))

(defn- write-bytes! [f bs] (fs/write-bytes f (byte-array bs)))

(def some-bytes (map unchecked-byte (range 0 512)))

(defn- backup-names [dir]
  (sort (map fs/file-name (fs/list-dir (fs/path dir "backups")))))

(def fixed-now (jt/local-date-time 2026 3 7 9 5 4))

(deftest existing-file-gets-one-identical-backup
  (let [dir (temp-dir)
        db  (fs/path dir "budgeteer.db")]
    (write-bytes! db some-bytes)
    (let [result (backup/backup! (str db) (jt/local-date-time))]
      (is (some? result))
      (is (= 1 (count (backup-names dir))) "exactly one file in backups/")
      (is (re-matches #"budgeteer-\d{8}-\d{6}\.db" (first (backup-names dir))))
      (is (= (fs/path dir "backups") (fs/parent result)))
      (is (= (bytes-of db) (bytes-of result)) "byte-for-byte identical")
      (is (= (vec some-bytes) (bytes-of db)) "the database file is untouched"))))

(deftest fixed-clock-gives-exact-name
  (let [dir (temp-dir)
        db  (fs/path dir "budgeteer.db")]
    (write-bytes! db some-bytes)
    (is (= "budgeteer-20260307-090504.db" (fs/file-name (backup/backup! (str db) fixed-now))))
    (is (= "budgeteer-20260307-090504.db" (backup/backup-name fixed-now 1)))
    (is (= "budgeteer-20260307-090504-3.db" (backup/backup-name fixed-now 3)))))

(deftest missing-file-means-no-backup
  (let [dir (temp-dir)
        db  (fs/path dir "budgeteer.db")]
    (is (nil? (backup/backup! (str db) fixed-now)))
    (is (not (fs/exists? (fs/path dir "backups"))) "backups/ is not created")))

(deftest backup-dir-is-next-to-the-database
  (let [dir (temp-dir)]
    (is (= (fs/path dir "backups") (backup/backup-dir (str (fs/path dir "budgeteer.db"))))))
  (testing "a bare relative file name resolves against the working directory"
    (is (= (fs/path (fs/cwd) "backups") (backup/backup-dir "budgeteer.db")))))

(deftest name-collision-gets-a-suffix
  (let [dir (temp-dir)
        db  (str (fs/path dir "budgeteer.db"))]
    (write-bytes! db [1 2 3])
    (let [first-backup (backup/backup! db fixed-now)]
      (write-bytes! db [4 5 6 7])
      (let [second-backup (backup/backup! db fixed-now)
            third-backup  (backup/backup! db fixed-now)]
        (is (= "budgeteer-20260307-090504.db" (fs/file-name first-backup)))
        (is (= "budgeteer-20260307-090504-2.db" (fs/file-name second-backup)))
        (is (= "budgeteer-20260307-090504-3.db" (fs/file-name third-backup)))
        (is (= [1 2 3] (bytes-of first-backup)) "the first backup is unchanged")
        (is (= [4 5 6 7] (bytes-of second-backup)))
        (is (= 3 (count (backup-names dir))))))))

(deftest backups-are-never-deleted
  (let [dir (temp-dir)
        db  (str (fs/path dir "budgeteer.db"))]
    (write-bytes! db some-bytes)
    (dotimes [i 25]
      (backup/backup! db (jt/plus fixed-now (jt/seconds i))))
    (is (= 25 (count (backup-names dir))) "no retention limit")))

(defn- backup-error [db]
  (try (backup/backup! db fixed-now) nil
       (catch clojure.lang.ExceptionInfo e e)))

(deftest failed-copy-throws-naming-the-backup-path
  (testing "backups/ blocked by a regular file"
    (let [dir      (temp-dir)
          db       (str (fs/path dir "budgeteer.db"))
          expected (str (fs/path dir "backups" "budgeteer-20260307-090504.db"))]
      (write-bytes! db some-bytes)
      (spit (str (fs/path dir "backups")) "not a folder")
      (let [e (backup-error db)]
        (is (some? e) "throws")
        (is (str/includes? (ex-message e) expected) "message names the backup path")
        (is (= expected (:backup-path (ex-data e)))))))
  (testing "backups/ not writable"
    (let [dir     (temp-dir)
          db      (str (fs/path dir "budgeteer.db"))
          backups (fs/path dir "backups")]
      (write-bytes! db some-bytes)
      (fs/create-dirs backups)
      (fs/set-posix-file-permissions backups "r-xr-xr-x")
      (try
        ;; Root ignores permissions; only assert when the folder really is read-only.
        (when-not (fs/writable? backups)
          (let [e (backup-error db)]
            (is (some? e) "throws")
            (is (str/includes? (ex-message e) (str (fs/path backups "budgeteer-20260307-090504.db"))))))
        (finally (fs/set-posix-file-permissions backups "rwxr-xr-x"))))))
