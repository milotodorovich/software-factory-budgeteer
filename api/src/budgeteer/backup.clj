(ns budgeteer.backup
  "Backup on start: before migrations run, an existing database file is copied to
  `<dir of db>/backups/budgeteer-YYYYMMDD-HHmmSS.db`. Backups are never overwritten
  and never deleted (no retention limit)."
  (:require [clojure.java.io :as io])
  (:import (java.io File)
           (java.nio.file CopyOption Files FileAlreadyExistsException)
           (java.nio.file.attribute FileAttribute)
           (java.time LocalDateTime)
           (java.time.format DateTimeFormatter)))

(def ^:private stamp-format (DateTimeFormatter/ofPattern "yyyyMMdd-HHmmss"))

(defn backup-name
  "The backup file name for `now` (a LocalDateTime) and collision index `n`
  (1 = no suffix, 2 = \"-2\", ...)."
  [^LocalDateTime now n]
  (str "budgeteer-" (.format now stamp-format) (when (> n 1) (str "-" n)) ".db"))

(defn backup-dir
  "The backups/ folder next to the database file at `db-path`."
  ^File [db-path]
  (io/file (.getParentFile (.getAbsoluteFile (io/file db-path))) "backups"))

(defn- copy-new!
  "Copies src to dest without replacing. Returns true on success, false if dest exists."
  [^File src ^File dest]
  (try
    (Files/copy (.toPath src) (.toPath dest) ^"[Ljava.nio.file.CopyOption;" (make-array CopyOption 0))
    true
    (catch FileAlreadyExistsException _ false)))

(defn backup!
  "If the database file at `db-path` exists, copies it into backups/ next to it,
  named for `now` (a LocalDateTime), adding -2, -3, ... if the name is taken.
  Returns the backup File, or nil when there is no database file yet (in which
  case backups/ is not created). Throws ex-info naming the backup path if the
  copy fails."
  [db-path ^LocalDateTime now]
  (let [src (io/file db-path)]
    (when (.isFile src)
      (let [dir (backup-dir db-path)]
        (loop [n 1]
          (let [dest (io/file dir (backup-name now n))
                ok?  (try
                       (when-not (.isDirectory dir)
                         (Files/createDirectories (.toPath dir) (make-array FileAttribute 0)))
                       (copy-new! src dest)
                       (catch Exception e
                         (throw (ex-info (str "Database backup failed: could not write " (.getPath dest)
                                              " (" (ex-message e) ")")
                                         {:db-path db-path :backup-path (.getPath dest)}
                                         e))))]
            (if ok?
              dest
              (recur (inc n)))))))))
