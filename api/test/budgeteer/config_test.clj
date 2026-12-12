(ns budgeteer.config-test
  (:require [aero.core]
            [budgeteer.config :as config]
            [clojure.test :refer [deftest is testing]]))

(defn- with-env
  "Runs f with Aero's #env reading from `env` instead of the real environment."
  [env f]
  (with-redefs [aero.core/get-env (fn [k] (get env (str k)))]
    (f)))

(deftest every-profile-loads
  (doseq [profile [:dev :test :prod]]
    (testing (str profile)
      (let [cfg (with-env {} #(config/load-config profile))]
        (is (= profile (:profile cfg)))
        (is (= "127.0.0.1" (get-in cfg [:http :host])))
        (is (= "public" (get-in cfg [:web :public-root])))))))

(deftest defaults
  (let [cfg (with-env {} #(config/load-config :dev))]
    (testing "port defaults to 3000 as an integer"
      (is (= 3000 (get-in cfg [:http :port])))
      (is (int? (get-in cfg [:http :port]))))
    (testing "database path defaults to data/budgeteer.db (relative to api/)"
      (is (= "data/budgeteer.db" (get-in cfg [:db :path]))))))

(deftest environment-overrides
  (let [cfg (with-env {"PORT" "4123" "BUDGETEER_DB" "/tmp/x/budgeteer.db"}
              #(config/load-config :prod))]
    (is (= 4123 (get-in cfg [:http :port])))
    (is (int? (get-in cfg [:http :port])))
    (is (= "/tmp/x/budgeteer.db" (get-in cfg [:db :path])))
    (testing "the host is always 127.0.0.1"
      (is (= "127.0.0.1" (get-in cfg [:http :host]))))))

(deftest overrides-merge-deeply
  (let [cfg (with-env {} #(config/load-config :test {:http {:port 0}}))]
    (is (= 0 (get-in cfg [:http :port])))
    (is (= "127.0.0.1" (get-in cfg [:http :host])))))

(deftest unknown-profile-throws
  (is (thrown? clojure.lang.ExceptionInfo (config/load-config :staging))))
