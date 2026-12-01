import { useCallback, useEffect, useRef, useState } from "react";
import { ApiError } from "../auth/authApi";
import { CardEditor } from "./CardEditor";
import { Checkout } from "./Checkout";
import {
  deleteCard,
  isUnavailableCard,
  loadCards,
  paymentError,
  type CardSummary,
} from "./paymentApi";

export function PaymentMethods({
  accountId,
  onBalanceUpdated,
  onDenied,
  onSessionEnded,
}: {
  accountId: string;
  onBalanceUpdated: (accountId: string, balance: number) => void;
  onDenied: () => void;
  onSessionEnded: () => void;
}) {
  const [cards, setCards] = useState<CardSummary[]>([]);
  const [page, setPage] = useState({ index: 0, hasNext: false });
  const [read, setRead] = useState({ index: 0, replace: true });
  const [readResult, setReadResult] = useState<{
    request: typeof read;
    failed: boolean;
  }>();
  const [editor, setEditor] = useState<{ id: string | null }>();
  const [deleting, setDeleting] = useState<CardSummary>();
  const [deletePending, setDeletePending] = useState(false);
  const [notice, setNotice] = useState("");
  const [error, setError] = useState("");
  const deleteInFlight = useRef(false);

  const onAccessError = useCallback(
    (failure: unknown) => {
      if (failure instanceof ApiError) {
        if (failure.status === 401) {
          onSessionEnded();
          return true;
        }
        if (failure.code === "access_denied") {
          onDenied();
          return true;
        }
      }
      return false;
    },
    [onDenied, onSessionEnded],
  );

  useEffect(() => {
    const controller = new AbortController();
    async function readPages() {
      const items: CardSummary[] = [];
      let result = await loadCards(
        read.replace ? 0 : read.index,
        controller.signal,
      );
      items.push(...result.items);
      while (
        !controller.signal.aborted &&
        result.hasNext &&
        result.page < read.index
      ) {
        result = await loadCards(result.page + 1, controller.signal);
        items.push(...result.items);
      }
      if (controller.signal.aborted) return;
      setCards((current) => {
        const byId = new Map(
          (read.replace ? [] : current).map((card) => [card.id, card]),
        );
        for (const card of items) byId.set(card.id, card);
        return [...byId.values()];
      });
      setPage({ index: result.page, hasNext: result.hasNext });
      setReadResult({ request: read, failed: false });
    }
    void readPages().catch((failure: unknown) => {
      if (!controller.signal.aborted && !onAccessError(failure)) {
        setReadResult({ request: read, failed: true });
      }
    });
    return () => controller.abort();
  }, [read, onAccessError]);

  const loading = readResult?.request !== read;
  const readFailed = !loading && readResult.failed;

  const refreshCards = useCallback(() => {
    setRead((current) => ({ index: current.index, replace: true }));
  }, []);

  const onUnavailable = useCallback(
    (id: string) => {
      setCards((current) => current.filter((card) => card.id !== id));
      setEditor((current) => (current?.id === id ? undefined : current));
      setDeleting((current) => (current?.id === id ? undefined : current));
      setError("The selected payment card is unavailable.");
      setNotice("");
      refreshCards();
    },
    [refreshCards],
  );

  function openEditor(id: string | null) {
    setError("");
    setNotice("");
    setEditor({ id });
  }

  async function confirmDelete() {
    if (!deleting || deleteInFlight.current) return;
    const id = deleting.id;
    deleteInFlight.current = true;
    setDeletePending(true);
    setNotice("");
    setError("");
    try {
      await deleteCard(id);
      setCards((current) => current.filter((card) => card.id !== id));
      setDeleting(undefined);
      setNotice("Card deleted.");
      refreshCards();
    } catch (failure) {
      if (onAccessError(failure)) return;
      if (isUnavailableCard(failure)) {
        onUnavailable(id);
      } else {
        setError(paymentError(failure, "Could not delete the card."));
      }
    } finally {
      deleteInFlight.current = false;
      setDeletePending(false);
    }
  }

  return (
    <>
      <section
        className="payment-section"
        aria-labelledby="saved-cards-heading"
      >
        <h3 id="saved-cards-heading">Saved test cards</h3>
        <p>Use synthetic test card details only.</p>
        <button
          type="button"
          disabled={!!editor || !!deleting}
          onClick={() => openEditor(null)}
        >
          Add card
        </button>
        {loading && <p role="status">Loading cards…</p>}
        {readFailed && (
          <>
            <p role="alert">Could not load saved cards.</p>
            <button type="button" onClick={() => setRead({ ...read })}>
              Retry cards
            </button>
          </>
        )}
        {!loading && !readFailed && cards.length === 0 && (
          <p>No saved cards.</p>
        )}
        {cards.length > 0 && (
          <ul className="payment-card-list">
            {cards.map((card) => (
              <li key={card.id}>
                <span>
                  {card.displayName} · {card.maskedCardNumber}
                </span>
                <div className="payment-actions">
                  <button
                    type="button"
                    disabled={!!editor || !!deleting}
                    aria-label={`Edit ${card.displayName}`}
                    onClick={() => openEditor(card.id)}
                  >
                    Edit
                  </button>
                  <button
                    type="button"
                    className="action-danger"
                    disabled={!!editor || !!deleting}
                    aria-label={`Delete ${card.displayName}`}
                    onClick={() => {
                      setError("");
                      setNotice("");
                      setDeleting(card);
                    }}
                  >
                    Delete
                  </button>
                </div>
              </li>
            ))}
          </ul>
        )}
        {page.hasNext && !readFailed && (
          <button
            type="button"
            disabled={loading}
            onClick={() => setRead({ index: page.index + 1, replace: false })}
          >
            Load more cards
          </button>
        )}
        {editor && (
          <CardEditor
            key={editor.id ?? "new"}
            cardId={editor.id}
            onAccessError={onAccessError}
            onUnavailable={onUnavailable}
            onClose={() => setEditor(undefined)}
            onSaved={() => {
              setEditor(undefined);
              setNotice("Card saved.");
              refreshCards();
            }}
          />
        )}
        {deleting && (
          <div className="payment-confirmation" aria-busy={deletePending}>
            <p>
              Delete {deleting.displayName} ({deleting.maskedCardNumber})?
            </p>
            <div className="payment-actions">
              <button
                className="action-danger"
                type="button"
                disabled={deletePending}
                onClick={confirmDelete}
              >
                {deletePending ? "Deleting…" : "Confirm delete"}
              </button>
              <button
                type="button"
                className="payment-secondary"
                disabled={deletePending}
                onClick={() => setDeleting(undefined)}
              >
                Cancel delete
              </button>
            </div>
          </div>
        )}
        {notice && <p role="status">{notice}</p>}
        {error && <p role="alert">{error}</p>}
      </section>
      <Checkout
        accountId={accountId}
        cards={cards}
        cardsReady={!loading && !readFailed}
        onAccessError={onAccessError}
        onBalanceUpdated={onBalanceUpdated}
        onSessionEnded={onSessionEnded}
        onUnavailable={onUnavailable}
      />
    </>
  );
}
