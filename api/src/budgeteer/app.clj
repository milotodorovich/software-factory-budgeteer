(ns budgeteer.app
  "App component: builds the ring handler once, on start. Route changes therefore
  need a system (reset) in the REPL."
  (:require [budgeteer.routes.bills :as bills]
            [budgeteer.routes.health :as health]
            [budgeteer.routes.history :as history]
            [budgeteer.routes.months :as months]
            [clojure.string :as str]
            [com.stuartsierra.component :as component]
            [malli.error :as me]
            [muuntaja.core :as m]
            [reitit.coercion.malli :as malli-coercion]
            [reitit.ring :as ring]
            [reitit.ring.coercion :as coercion]
            [reitit.ring.middleware.exception :as exception]
            [reitit.ring.middleware.muuntaja :as muuntaja]
            [reitit.ring.middleware.parameters :as parameters]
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

(defn- field-messages
  "Flattens malli's humanized errors into \"field: message\" strings, e.g.
  {:amountCents [\"should be at least 0\"]} -> (\"amountCents: should be at least 0\").
  `path` names where the errors sit; at the top level it is [root]."
  [humanized path]
  (cond
    (map? humanized)
    (mapcat (fn [[k v]] (field-messages v (conj (if (= 1 (count path)) [] path) (name k))))
            (sort-by (comp str key) humanized))

    (and (sequential? humanized) (every? string? humanized))
    [(str (str/join "." path) ": " (str/join ", " humanized))]

    (sequential? humanized)
    (mapcat (fn [i v] (when v (field-messages v (conj path (str i))))) (range) humanized)

    :else
    [(str (str/join "." path) ": " humanized)]))

(defn coercion-error-message
  "The {\"error\": ...} message for a failed request coercion: each offending
  field named with malli's human-readable reason, e.g.
  \"amountCents: should be at least 0; name: missing required key\".
  When the whole part is wrong (say the body is not an object), it is named
  instead: \"body: invalid type\"."
  [exception]
  (let [{:keys [errors in]} (ex-data exception)
        root     (case (last in)
                   :body-params "body" :path-params "path" :query-params "query" "request")
        messages (field-messages (me/humanize {:errors errors}) [root])]
    (if (seq messages) (str/join "; " messages) "invalid request")))

(def exception-middleware
  (exception/create-exception-middleware
   (merge exception/default-handlers
          {:reitit.coercion/request-coercion  (fn [e _] {:status 400 :body {:error (coercion-error-message e)}})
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

(def coercion
  "malli coercion, with JSON request bodies taken exactly as decoded: the default
  JSON transformer would turn 5.0 into 5, and money must arrive as integer
  cents, so a decimal is rejected rather than silently rounded. Extra keys are
  still stripped and schema defaults still applied."
  (malli-coercion/create
   (assoc-in malli-coercion/default-options
             [:transformers :body :formats "application/json"]
             malli-coercion/default-transformer-provider)))

(defn build-handler [{:keys [datasource public-root]}]
  (ring/ring-handler
   (ring/router
    [["/api" {:middleware [[wrap-datasource datasource]]}
      health/routes
      bills/routes
      months/routes
      history/routes]]
    {:data {:muuntaja m/instance
            :coercion coercion
            :middleware [parameters/parameters-middleware
                         muuntaja/format-negotiate-middleware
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
