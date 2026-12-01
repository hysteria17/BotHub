import { useEffect, useRef, useState } from "react";
import { ApiError, request, type Account } from "../auth/authApi";
import {
  isUnavailableCard,
  loadPackages,
  packagePrice,
  paymentError,
  purchasePackage,
  type BottiePackage,
  type CardSummary,
} from "./paymentApi";

type Recovery = "none" | "refreshing" | "required" | "refreshed";

export function Checkout({
  accountId,
  cards,
  cardsReady,
  onAccessError,
  onBalanceUpdated,
  onSessionEnded,
  onUnavailable,
}: {
  accountId: string;
  cards: CardSummary[];
  cardsReady: boolean;
  onAccessError: (error: unknown) => boolean;
  onBalanceUpdated: (accountId: string, balance: number) => void;
  onSessionEnded: () => void;
  onUnavailable: (id: string) => void;
}) {
  const [catalog, setCatalog] = useState<
    | { kind: "loading" | "failed" }
    | { kind: "ready"; packages: BottiePackage[] }
  >({ kind: "loading" });
  const [catalogAttempt, setCatalogAttempt] = useState(0);
  const [cardId, setCardId] = useState("");
  const [packageId, setPackageId] = useState("");
  const [confirming, setConfirming] = useState(false);
  const [pending, setPending] = useState(false);
  const [recovery, setRecovery] = useState<Recovery>("none");
  const [credited, setCredited] = useState(0);
  const [error, setError] = useState("");
  const inFlight = useRef(false);
  const refreshing = useRef(false);

  useEffect(() => {
    const controller = new AbortController();
    void loadPackages(controller.signal).then(
      ({ items }) => {
        if (!controller.signal.aborted)
          setCatalog({ kind: "ready", packages: items });
      },
      (failure: unknown) => {
        if (!controller.signal.aborted && !onAccessError(failure)) {
          setCatalog({ kind: "failed" });
        }
      },
    );
    return () => controller.abort();
  }, [catalogAttempt, onAccessError]);

  const selectedCard = cards.find((card) => card.id === cardId);
  const packages = catalog.kind === "ready" ? catalog.packages : [];
  const selectedPackage = packages.find((pack) => pack.id === packageId);
  const blocked =
    pending || recovery === "refreshing" || recovery === "required";
  const choiceReady = cardsReady && selectedCard && selectedPackage;

  function refreshPackages() {
    setCatalog({ kind: "loading" });
    setCatalogAttempt((current) => current + 1);
  }

  async function refreshBalance() {
    if (refreshing.current) return;
    refreshing.current = true;
    setRecovery("refreshing");
    try {
      const current = await request<Account>("/users/me");
      if (current.id !== accountId) {
        onSessionEnded();
        return;
      }
      onBalanceUpdated(accountId, current.bottiesBalance);
      setRecovery("refreshed");
    } catch (failure) {
      if (!onAccessError(failure)) setRecovery("required");
    } finally {
      refreshing.current = false;
    }
  }

  async function confirm() {
    if (!confirming || !choiceReady || blocked || inFlight.current) return;
    inFlight.current = true;
    setPending(true);
    setError("");
    setCredited(0);
    try {
      const result = await purchasePackage(selectedPackage.id, selectedCard.id);
      onBalanceUpdated(accountId, result.bottiesBalance);
      setCredited(result.creditedBotties);
    } catch (failure) {
      if (onAccessError(failure)) return;
      if (isUnavailableCard(failure)) {
        setCardId("");
        onUnavailable(selectedCard.id);
        setError("Choose another saved card to make a purchase.");
      } else if (isDefiniteRejection(failure)) {
        if (
          failure.code === "validation_failed" &&
          failure.errors.some(({ pointer }) => pointer === "/packageId")
        ) {
          setPackageId("");
          refreshPackages();
        }
        if (
          failure.code === "validation_failed" &&
          failure.errors.some(({ pointer }) => pointer === "/paymentCardId")
        ) {
          setCardId("");
          onUnavailable(selectedCard.id);
        }
        setError(
          paymentError(
            failure,
            "The purchase was rejected. Check your selections and try again.",
          ),
        );
      } else {
        setConfirming(false);
        await refreshBalance();
      }
    } finally {
      setConfirming(false);
      inFlight.current = false;
      setPending(false);
    }
  }

  return (
    <section className="payment-section" aria-labelledby="checkout-heading">
      <h3 id="checkout-heading">Buy Botties</h3>
      <p>Simulated checkout with a saved test card.</p>
      {catalog.kind === "loading" && (
        <p role="status">Loading Bottie packages…</p>
      )}
      {catalog.kind === "failed" && (
        <>
          <p role="alert">Could not load Bottie packages.</p>
          <button type="button" onClick={refreshPackages}>
            Retry packages
          </button>
        </>
      )}
      {cardsReady && cards.length === 0 && (
        <p>Add a test card to buy Botties.</p>
      )}
      {catalog.kind === "ready" && (
        <form
          onSubmit={(event) => {
            event.preventDefault();
            if (!blocked && choiceReady) setConfirming(true);
          }}
        >
          <label htmlFor="bottie-package">Bottie package</label>
          <select
            id="bottie-package"
            value={selectedPackage?.id ?? ""}
            disabled={blocked || confirming}
            onChange={(event) => setPackageId(event.target.value)}
          >
            <option value="">Choose a package</option>
            {packages.map((pack) => (
              <option key={pack.id} value={pack.id}>
                {pack.bottiesAmount} Botties · {packagePrice(pack)}{" "}
                {pack.price.currency}
              </option>
            ))}
          </select>
          <label htmlFor="checkout-card">Saved test card</label>
          <select
            id="checkout-card"
            value={selectedCard?.id ?? ""}
            disabled={
              blocked || confirming || !cardsReady || cards.length === 0
            }
            onChange={(event) => setCardId(event.target.value)}
          >
            <option value="">Choose a card</option>
            {cards.map((card) => (
              <option key={card.id} value={card.id}>
                {card.displayName} · {card.maskedCardNumber}
              </option>
            ))}
          </select>
          <button
            type="submit"
            disabled={blocked || confirming || !choiceReady}
          >
            Review purchase
          </button>
        </form>
      )}
      {confirming && selectedPackage && selectedCard && (
        <div className="payment-confirmation" aria-busy={pending}>
          <p>
            Buy {selectedPackage.bottiesAmount} Botties for{" "}
            {packagePrice(selectedPackage)} {selectedPackage.price.currency}{" "}
            using {selectedCard.displayName} ({selectedCard.maskedCardNumber})?
          </p>
          <div className="payment-actions">
            <button
              type="button"
              disabled={blocked || !choiceReady}
              onClick={confirm}
            >
              {pending ? "Confirming…" : "Confirm purchase"}
            </button>
            <button
              type="button"
              className="payment-secondary"
              disabled={pending}
              onClick={() => setConfirming(false)}
            >
              Cancel purchase
            </button>
          </div>
        </div>
      )}
      {confirming && !selectedCard && (
        <button type="button" onClick={() => setConfirming(false)}>
          Cancel purchase
        </button>
      )}
      {credited > 0 && <p role="status">{credited} Botties credited.</p>}
      {error && <p role="alert">{error}</p>}
      {recovery !== "none" && (
        <p role="status">
          The interrupted purchase outcome is uncertain.{" "}
          {recovery === "refreshing" && "Checking your current balance…"}
          {recovery === "refreshed" &&
            "The displayed balance is current and may reflect other account activity."}
        </p>
      )}
      {recovery === "required" && (
        <>
          <p role="alert">
            Could not refresh your balance. Refresh it before confirming another
            purchase.
          </p>
          <button type="button" onClick={refreshBalance}>
            Refresh balance
          </button>
        </>
      )}
    </section>
  );
}

function isDefiniteRejection(error: unknown): error is ApiError {
  return (
    error instanceof ApiError &&
    !!error.code &&
    [400, 401, 403, 404, 409, 415, 422].includes(error.status)
  );
}
