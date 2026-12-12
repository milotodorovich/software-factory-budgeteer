(ns budgeteer.app
  "App component: builds the ring handler once, on start. Route changes therefore
  need a system (reset) in the REPL."
  (:require [budgeteer.routes.health :as health]
            [clojure.string :as str]
            [com.stuartsierra.component :as component]
            [muuntaja.core :as m]
            [reitit.coercion.malli :as malli-coercion]
            [reitit.ring :as ring]
            [reitit.ring.coercion :as coercion]
            [reitit.ring.middleware.exception :as exception]
            [reitit.ring.middleware.muuntaja :as muuntaja]
            [ring.middleware.content-type :refer [wrap-content-type]]
            [ring.middleware.not-modified :refer [wrap-not-modified]]
            [ring.util.response :as response]))

;; --- JSON errors -----------------------------------------------------------

(defn- json-error [status message]
  {:status status
   :headers {"Content-Type" "application/json; charset=utf-8"}
   :body (m/encode "application/json" {:error message})})

(defn- error-response [status message]
  (fn [_exception _request]
    {:status status :body {:error message}}))

(def exception-middleware
  (exception/create-exception-middleware
   (merge exception/default-handlers
          {:reitit.coercion/request-coercion  (fn [e _] {:status 400 :body {:error (str "invalid request: " (ex-message e))}})
           :reitit.coercion/response-coercion (error-response 500 "invalid response")
           :muuntaja/decode                   (error-response 400 "malformed request body")
           ::exception/default                (error-response 500 "internal error")})))

;; --- middleware ------------------------------------------------------------

(defn- wrap-datasource
  "Gives handlers the database as (:datasource request)."
  [handler datasource]
  (fn [request]
    (handler (assoc request :datasource datasource))))

;; --- static web app --------------------------------------------------------

(defn- api-path? [uri]
  (or (= uri "/api") (str/starts-with? uri "/api/")))

(defn- html [resp]
  (response/content-type resp "text/html; charset=utf-8"))

(defn static-handler
  "Serves the built web app from the classpath folder `public-root`. Unknown
  non-/api GETs get index.html so client routes load. Unknown /api paths get a
  JSON 404, never index.html. With no web build, non-/api paths 404."
  [public-root]
  (let [serve (-> (fn [{:keys [uri request-method]}]
                    (cond
                      (api-path? uri)
                      (json-error 404 "not found")

                      (not (#{:get :head} request-method))
                      (json-error 405 "method not allowed")

                      :else
                      (or (when-not (str/ends-with? uri "/")
                            (response/resource-response uri {:root public-root}))
                          (some-> (response/resource-response "index.html" {:root public-root})
                                  html)
                          {:status 404
                           :headers {"Content-Type" "text/plain; charset=utf-8"}
                           :body "Not found. The web app has not been built (run npm start)."})))
                  wrap-content-type
                  wrap-not-modified)]
    (fn [request]
      (serve request))))

;; --- handler ---------------------------------------------------------------

(defn build-handler [{:keys [datasource public-root]}]
  (ring/ring-handler
   (ring/router
    [["/api" {:middleware [[wrap-datasource datasource]]}
      health/routes]]
    {:data {:muuntaja m/instance
            :coercion malli-coercion/coercion
            :middleware [muuntaja/format-negotiate-middleware
                         muuntaja/format-response-middleware
                         exception-middleware
                         muuntaja/format-request-middleware
                         coercion/coerce-response-middleware
                         coercion/coerce-request-middleware]}})
   (ring/routes
    (ring/create-default-handler
     {:method-not-allowed (constantly (json-error 405 "method not allowed"))
      :not-acceptable     (constantly (json-error 406 "not acceptable"))
      ;; :not-found falls through to the next handler
      :not-found          (constantly nil)})
    (static-handler public-root))))

(defrecord App [public-root database handler]
  component/Lifecycle
  (start [this]
    (if handler
      this
      (assoc this :handler (build-handler {:datasource (:datasource database)
                                           :public-root public-root}))))
  (stop [this]
    (assoc this :handler nil)))

(defn new-app [{:keys [public-root]}]
  (map->App {:public-root public-root}))
