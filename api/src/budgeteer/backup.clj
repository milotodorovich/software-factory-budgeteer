(ns budgeteer.backup
  "Backup on start: before migrations run, an existing database file is copied to
  `<dir of db>/backups/budgeteer-YYYYMMDD-HHmmSS.db`. Backups are never overwritten
  and never deleted (no retention limit).

  File handling uses babashka.fs; timestamps use java-time.api."
  (:require [babashka.fs :as fs]
            [java-time.api :as jt]))

(defn backup-name
  "The backup file name for `now` (a local date-time) and collision index `n`
  (1 = no suffix, 2 = \"-2\", ...)."
  [now n]
  (str "budgeteer-" (jt/format "yyyyMMdd-HHmmss" now) (when (> n 1) (str "-" n)) ".db"))

(defn backup-dir
  "The backups/ folder next to the database file at `db-path`, as a path."
  [db-path]
  (fs/path (fs/parent (fs/absolutize db-path)) "backups"))

(defn- free-backup-path
  "The first backup path for `now` that does not exist yet: no suffix, then -2, -3, ..."
  [dir now]
  (->> (iterate inc 1)
       (map #(fs/path dir (backup-name now %)))
       (remove fs/exists?)
       first))

(defn backup!
  "If the database file at `db-path` exists, copies it into backups/ next to it,
  named for `now` (a local date-time), adding -2, -3, ... if the name is taken.
  Returns the backup path, or nil when there is no database file yet (in which
  case backups/ is not created). Never overwrites an existing file. Throws ex-info
  naming the backup path if the copy fails."
  [db-path now]
  (when (fs/regular-file? db-path)
    (let [dir  (backup-dir db-path)
          dest (free-backup-path dir now)]
      (try
        (fs/create-dirs dir)
        ;; fs/copy without :replace-existing refuses to overwrite.
        (fs/copy db-path dest)
        dest
        (catch Exception e
          (throw (ex-info (str "Database backup failed: could not write " dest
                               " (" (ex-message e) ")")
                          {:db-path db-path :backup-path (str dest)}
                          e)))))))
