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
    (is (= "/tmp/x/budgeteer.db" (get-in cfg [:db :path])))))

(deftest bind-host
  (testing "BIND_HOST unset: 127.0.0.1 for every profile"
    (doseq [profile [:dev :test :prod]]
      (is (= "127.0.0.1" (get-in (with-env {"PORT" "4123"} #(config/load-config profile)) [:http :host]))
          (str profile))))
  (testing "BIND_HOST=0.0.0.0 (the container image): 0.0.0.0"
    (doseq [profile [:dev :test :prod]]
      (is (= "0.0.0.0" (get-in (with-env {"BIND_HOST" "0.0.0.0"} #(config/load-config profile)) [:http :host]))
          (str profile))))
  (testing "BIND_HOST=127.0.0.1 is accepted"
    (is (= "127.0.0.1" (get-in (with-env {"BIND_HOST" "127.0.0.1"} #(config/load-config :prod)) [:http :host]))))
  (testing "any other value makes load-config throw"
    (doseq [bad ["192.168.1.5" "localhost" "::" "" " 0.0.0.0"]]
      (is (thrown-with-msg? clojure.lang.ExceptionInfo #"BIND_HOST"
                            (with-env {"BIND_HOST" bad} #(config/load-config :prod)))
          (pr-str bad))))
  (testing "an override with a bad host also throws"
    (is (thrown? clojure.lang.ExceptionInfo
                 (with-env {} #(config/load-config :test {:http {:host "10.0.0.1"}}))))))

(deftest overrides-merge-deeply
  (let [cfg (with-env {} #(config/load-config :test {:http {:port 0}}))]
    (is (= 0 (get-in cfg [:http :port])))
    (is (= "127.0.0.1" (get-in cfg [:http :host])))))

(deftest unknown-profile-throws
  (is (thrown? clojure.lang.ExceptionInfo (config/load-config :staging))))
