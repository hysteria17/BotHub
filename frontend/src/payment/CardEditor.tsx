import { useEffect, useRef, useState, type SubmitEvent } from "react";
import { ApiError } from "../auth/authApi";
import {
  createCard,
  editCard,
  isUnavailableCard,
  loadCard,
  paymentError,
  type CardFields,
} from "./paymentApi";

const emptyFields: CardFields = {
  displayName: "",
  cardNumber: "",
  expirationMonth: "",
  expirationYear: "",
  cvc: "",
};
const inputs = [
  { field: "displayName", label: "Display name", sensitive: false },
  { field: "cardNumber", label: "Card number", sensitive: true },
  { field: "expirationMonth", label: "Expiration month", sensitive: false },
  { field: "expirationYear", label: "Expiration year", sensitive: false },
  { field: "cvc", label: "CVC", sensitive: true },
] as const;

export function CardEditor({
  cardId,
  onAccessError,
  onUnavailable,
  onClose,
  onSaved,
}: {
  cardId: string | null;
  onAccessError: (error: unknown) => boolean;
  onUnavailable: (id: string) => void;
  onClose: () => void;
  onSaved: () => void;
}) {
  const [fields, setFields] = useState(emptyFields);
  const [original, setOriginal] = useState(emptyFields);
  const [maskedNumber, setMaskedNumber] = useState("");
  const [read, setRead] = useState(cardId ? "loading" : "ready");
  const [attempt, setAttempt] = useState(0);
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [error, setError] = useState("");
  const [saving, setSaving] = useState(false);
  const savingRef = useRef(false);

  useEffect(() => {
    if (cardId === null) return;
    const controller = new AbortController();
    void loadCard(cardId, controller.signal).then(
      (card) => {
        if (controller.signal.aborted) return;
        const initial = {
          ...emptyFields,
          displayName: card.displayName,
          expirationMonth: card.expirationMonth,
          expirationYear: card.expirationYear,
        };
        setOriginal(initial);
        setFields(initial);
        setMaskedNumber(card.maskedCardNumber);
        setRead("ready");
      },
      (failure: unknown) => {
        if (controller.signal.aborted || onAccessError(failure)) return;
        if (isUnavailableCard(failure)) {
          onUnavailable(cardId);
        } else {
          setRead("failed");
        }
      },
    );
    return () => controller.abort();
  }, [attempt, cardId, onAccessError, onUnavailable]);

  async function submit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    if (savingRef.current || read !== "ready") return;
    setError("");
    const validation: Record<string, string> = {};
    for (const { field, label, sensitive } of inputs) {
      const value = fields[field];
      if (cardId && sensitive && value === "") continue;
      if (!value.trim()) {
        validation[`/${field}`] = `Enter a value for ${label.toLowerCase()}.`;
      } else if (value.includes("\0")) {
        validation[`/${field}`] = "Enter text without null characters.";
      }
    }
    setErrors(validation);
    if (Object.keys(validation).length) return;

    savingRef.current = true;
    setSaving(true);
    try {
      if (cardId) {
        const patch: Partial<CardFields> = {};
        for (const { field } of inputs) {
          if (fields[field] !== original[field]) patch[field] = fields[field];
        }
        await editCard(cardId, patch);
      } else {
        await createCard(fields);
      }
      setFields(emptyFields);
      onSaved();
    } catch (failure) {
      if (onAccessError(failure)) return;
      if (cardId && isUnavailableCard(failure)) {
        onUnavailable(cardId);
      } else if (
        failure instanceof ApiError &&
        failure.code === "validation_failed"
      ) {
        setErrors(
          Object.fromEntries(
            failure.errors.map(({ pointer, message }) => [pointer, message]),
          ),
        );
        setError(failure.detail ?? "Correct the invalid fields and try again.");
      } else {
        setError(paymentError(failure, "Could not save the card."));
      }
    } finally {
      savingRef.current = false;
      setSaving(false);
    }
  }

  return (
    <section aria-labelledby="payment-editor-heading">
      <h4 id="payment-editor-heading">{cardId ? "Edit card" : "Add card"}</h4>
      {read === "loading" && <p role="status">Loading card details…</p>}
      {read === "failed" && (
        <>
          <p role="alert">Could not load card details.</p>
          <button
            type="button"
            onClick={() => {
              setRead("loading");
              setAttempt((current) => current + 1);
            }}
          >
            Retry card details
          </button>
        </>
      )}
      {read === "ready" && (
        <form onSubmit={submit} aria-busy={saving} autoComplete="off">
          {cardId && (
            <p>
              Saved card {maskedNumber}. Leave the number and CVC empty to keep
              them.
            </p>
          )}
          {inputs.map(({ field, label, sensitive }) => {
            const id = `payment-${field}`;
            const issue = errors[`/${field}`];
            return (
              <div key={field} className="payment-field">
                <label htmlFor={id}>{label}</label>
                <input
                  id={id}
                  name={field}
                  type={sensitive ? "password" : "text"}
                  value={fields[field]}
                  disabled={saving}
                  aria-invalid={issue ? true : undefined}
                  aria-describedby={issue ? `${id}-error` : undefined}
                  onChange={(event) => {
                    const value = event.target.value;
                    setFields((current) => ({ ...current, [field]: value }));
                  }}
                />
                {issue && (
                  <p id={`${id}-error`} role="alert">
                    {issue}
                  </p>
                )}
              </div>
            );
          })}
          {error && <p role="alert">{error}</p>}
          <button type="submit" disabled={saving}>
            {saving ? "Saving…" : "Save card"}
          </button>
        </form>
      )}
      <button
        className="action-secondary"
        type="button"
        disabled={saving}
        onClick={onClose}
      >
        Cancel card form
      </button>
    </section>
  );
}
