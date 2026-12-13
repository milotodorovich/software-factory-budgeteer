(ns budgeteer.domain.bill
  "Pure rules for recurring bills: the default half, the validation that malli's
  per-field schemas cannot express, the list order, and the mapping between
  database rows (snake_case, 0/1) and the API shape (camelCase, booleans).

  A bill in the API shape:
    {:id 1 :name \"Rent\" :amountCents 150000 :kind \"monthly\" :dueDay 1
     :dueMonth nil :half \"first\" :payLink nil :countsTowardLeftover true
     :remainingBalanceCents nil :endDate nil :active true}
  An installment bill also carries its remaining balance (cents) and end date:
    {... :kind \"installment\" :remainingBalanceCents 420000 :endDate \"2027-03-10\"}"
  (:require [budgeteer.domain.loan :as loan]
            [clojure.string :as str]
            [lambdaisland.uri :as uri]))

;; --- half --------------------------------------------------------------------

(defn default-half
  "The half a bill falls in by its due day: 1-14 is \"first\" (paid from the
  paycheck on the 30th), 15-31 is \"second\" (paid from the paycheck on the 15th)."
  [due-day]
  (if (<= due-day 14) "first" "second"))

;; --- normalising input ---------------------------------------------------------

(defn blank->nil
  "A trimmed string, or nil when `s` is nil, empty or only whitespace."
  [s]
  (when-not (str/blank? s) (str/trim s)))

(defn normalize
  "Cleans a request body (already shape-checked by malli): trims the name, stores
  a blank or missing payLink as nil, defaults countsTowardLeftover to true and a
  missing dueMonth, remainingBalanceCents or endDate to nil (a blank endDate is
  nil too). Does not touch half."
  [input]
  (-> input
      (update :name #(some-> % str/trim))
      (assoc :payLink (blank->nil (:payLink input)))
      (assoc :dueMonth (:dueMonth input))
      (assoc :remainingBalanceCents (:remainingBalanceCents input))
      (assoc :endDate (let [d (:endDate input)] (if (string? d) (blank->nil d) d)))
      (update :countsTowardLeftover #(if (nil? %) true %))))

(defn prepare-create
  "A create body ready to validate: normalized, with half defaulted from dueDay
  when omitted (an explicit half wins)."
  [input]
  (let [bill (normalize input)]
    (cond-> bill
      (and (nil? (:half bill)) (int? (:dueDay bill)))
      (assoc :half (default-half (:dueDay bill))))))

(defn prepare-update
  "An update body ready to validate: normalized. Half is required on update and
  is never re-derived from dueDay."
  [input]
  (normalize input))

;; --- validation ----------------------------------------------------------------

(def month-names
  ["January" "February" "March" "April" "May" "June" "July" "August" "September"
   "October" "November" "December"])

(def ^:private max-day-in-month
  "The longest each month can be. February allows the 29th: an annual bill due
  Feb 29 is valid (in a non-leap year a later feature decides where it lands)."
  [31 29 31 30 31 30 31 31 30 31 30 31])

(defn day-exists-in-month?
  "True when `day` can occur in `month` (1-12) of some year."
  [month day]
  (<= 1 day (nth max-day-in-month (dec month))))

(defn http-url?
  "True for an absolute http:// or https:// URL with a host and no whitespace or
  control characters. Uses lambdaisland/uri (a pure-Clojure RFC 3986 parser);
  input the parser cannot handle counts as not a URL."
  [s]
  (and (string? s)
       (not (re-find #"[\s\p{Cntrl}]" s))
       (let [{:keys [scheme host]} (try (uri/uri s) (catch Exception _ nil))]
         (and (contains? #{"http" "https"} (some-> scheme str/lower-case))
              (not (str/blank? host))))))

(defn validate
  "Checks the rules that span fields or need more than a type check, on a
  prepared bill (see prepare-create / prepare-update). Returns an error message
  that starts with the offending field's name, or nil when the bill is valid.
  Types and ranges (amountCents >= 0, dueDay 1-31, the kind and half enums) are
  the malli schemas' job, but are re-checked here so the function stands alone."
  [{:keys [name amountCents kind dueDay dueMonth half payLink remainingBalanceCents endDate]}]
  (cond
    (str/blank? name)
    "name: must not be blank"

    (not (and (int? amountCents) (>= amountCents 0)))
    "amountCents: must be an integer of at least 0"

    (not (contains? #{"monthly" "annual" "installment"} kind))
    "kind: must be monthly, annual or installment"

    (not (and (int? dueDay) (<= 1 dueDay 31)))
    "dueDay: must be an integer from 1 to 31"

    (and (= kind "monthly") (some? dueMonth))
    "dueMonth: must be null for a monthly bill"

    (and (= kind "installment") (some? dueMonth))
    "dueMonth: must be null for an installment bill"

    (and (= kind "installment") (nil? remainingBalanceCents))
    "remainingBalanceCents: is required for an installment bill"

    (and (= kind "installment") (not (and (int? remainingBalanceCents) (>= remainingBalanceCents 0))))
    "remainingBalanceCents: must be an integer of at least 0"

    (and (= kind "installment") (nil? endDate))
    "endDate: is required for an installment bill"

    (and (= kind "installment") (not (loan/valid-date? endDate)))
    "endDate: must be a real calendar date written YYYY-MM-DD"

    (and (not= kind "installment") (some? remainingBalanceCents))
    (str "remainingBalanceCents: must be null for " (if (= kind "annual") "an annual" "a monthly") " bill")

    (and (not= kind "installment") (some? endDate))
    (str "endDate: must be null for " (if (= kind "annual") "an annual" "a monthly") " bill")

    (and (= kind "annual") (nil? dueMonth))
    "dueMonth: is required for an annual bill"

    (and (= kind "annual") (not (and (int? dueMonth) (<= 1 dueMonth 12))))
    "dueMonth: must be an integer from 1 to 12"

    (and (= kind "annual") (not (day-exists-in-month? dueMonth dueDay)))
    (str "dueDay: " (get month-names (dec dueMonth)) " has no day " dueDay)

    (not (contains? #{"first" "second"} half))
    "half: must be first or second"

    (and (some? payLink) (not (http-url? payLink)))
    "payLink: must be an http:// or https:// URL with a host"

    :else nil))

;; --- order -----------------------------------------------------------------------

(def ^:private half-rank {"first" 0 "second" 1})

(defn sort-key
  "Bills sort by half (first, then second), then due day, then default amount
  with the largest first, then name ignoring case, then id. Every kind uses the
  same key: an annual bill sorts by its dueDay (dueMonth is ignored) and an
  installment bill by its amountCents (not its remaining balance). Amounts are
  validated non-negative; a missing amount counts as 0."
  [{:keys [half dueDay amountCents name id]}]
  [(half-rank half 2) dueDay (- (or amountCents 0)) (str/lower-case (or name "")) id])

(defn sort-bills
  "The bills in list order (see sort-key), as a vector."
  [bills]
  (vec (sort-by sort-key bills)))

;; --- row <-> API mapping -----------------------------------------------------------

(defn- int->bool [n] (= 1 n))
(defn- bool->int [b] (if b 1 0))

(defn row->bill
  "A bills table row to the API shape."
  [row]
  {:id                   (:id row)
   :name                 (:name row)
   :amountCents          (:amount_cents row)
   :kind                 (:kind row)
   :dueDay               (:due_day row)
   :dueMonth             (:due_month row)
   :half                 (:half row)
   :payLink              (:pay_link row)
   :countsTowardLeftover (int->bool (:counts_toward_leftover row))
   :remainingBalanceCents (:remaining_balance_cents row)
   :endDate              (:end_date row)
   :active               (int->bool (:active row))})

(defn bill->row
  "A prepared, valid bill to the parameters of insert-bill! / update-bill!."
  [bill]
  {:name                   (:name bill)
   :amount_cents           (:amountCents bill)
   :kind                   (:kind bill)
   :due_day                (:dueDay bill)
   :due_month              (:dueMonth bill)
   :half                   (:half bill)
   :pay_link               (:payLink bill)
   :counts_toward_leftover (bool->int (:countsTowardLeftover bill))
   :remaining_balance_cents (:remainingBalanceCents bill)
   :end_date               (:endDate bill)})
