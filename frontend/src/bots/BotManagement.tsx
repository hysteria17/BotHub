import { useCallback, useEffect, useRef, useState } from "react";
import { ApiError, writeError } from "../auth/authApi";
import { BotForm } from "./BotForm";
import {
  deleteBot,
  getBot,
  listBots,
  type BotPage,
  type ManagedBot,
} from "./botApi";
import "./bots.css";

type Selection =
  | { kind: "list" | "create" | "unavailable" }
  | { kind: "loading" | "failed"; id: string }
  | { kind: "view" | "edit" | "confirm-delete"; bot: ManagedBot };

function publicationStatus(published: boolean) {
  return published ? "Published" : "Unpublished";
}

function notFound(error: unknown) {
  return error instanceof ApiError && error.code === "bot_not_found";
}

export function BotManagement({
  allBots = false,
  canBrowseAll = false,
  onDenied,
  onSessionEnded,
}: {
  allBots?: boolean;
  canBrowseAll?: boolean;
  onDenied: () => void;
  onSessionEnded: () => void;
}) {
  const [query, setQuery] = useState({ page: 0, previousIfEmpty: false });
  const [list, setList] = useState<BotPage | "loading" | "failed">("loading");
  const [selection, setSelection] = useState<Selection>({ kind: "list" });
  const [notice, setNotice] = useState("");
  const [deleteError, setDeleteError] = useState("");
  const [pending, setPending] = useState(false);
  const inFlight = useRef(false);

  const handleAccess = useCallback(
    (error: unknown) => {
      if (error instanceof ApiError && error.status === 401) {
        onSessionEnded();
        return true;
      }
      if (error instanceof ApiError && error.code === "access_denied") {
        onDenied();
        return true;
      }
      return false;
    },
    [onDenied, onSessionEnded],
  );

  const loadList = useCallback((page: number, previousIfEmpty = false) => {
    setQuery({ page, previousIfEmpty });
    setList("loading");
  }, []);

  useEffect(() => {
    const controller = new AbortController();
    async function load() {
      try {
        let page = await listBots(query.page, allBots, controller.signal);
        if (
          !controller.signal.aborted &&
          query.previousIfEmpty &&
          page.page > 0 &&
          !page.items.length
        ) {
          page = await listBots(page.page - 1, allBots, controller.signal);
        }
        if (!controller.signal.aborted) {
          setList(page);
        }
      } catch (error) {
        if (!controller.signal.aborted && !handleAccess(error)) {
          setList("failed");
        }
      }
    }
    void load();
    return () => controller.abort();
  }, [query, allBots, handleAccess]);

  const page = typeof list === "object" ? list.page : query.page;
  const unavailable = useCallback(() => {
    setNotice("");
    setSelection({ kind: "unavailable" });
    loadList(page, true);
  }, [loadList, page]);

  useEffect(() => {
    if (selection.kind !== "loading") {
      return;
    }
    const controller = new AbortController();
    const { id } = selection;
    void getBot(id, controller.signal).then(
      (bot) => {
        if (!controller.signal.aborted) {
          setSelection({ kind: "view", bot });
        }
      },
      (error: unknown) => {
        if (!controller.signal.aborted && !handleAccess(error)) {
          if (notFound(error)) {
            unavailable();
          } else {
            setSelection({ kind: "failed", id });
          }
        }
      },
    );
    return () => controller.abort();
  }, [selection, handleAccess, unavailable]);

  function show(next: Selection, message = "") {
    setNotice(message);
    setDeleteError("");
    setSelection(next);
  }

  function runWrite(action: () => Promise<void>) {
    if (inFlight.current) {
      return;
    }
    inFlight.current = true;
    setPending(true);
    void action()
      .catch(handleAccess)
      .finally(() => {
        inFlight.current = false;
        setPending(false);
      });
  }

  function remove(bot: ManagedBot) {
    runWrite(async () => {
      setDeleteError("");
      try {
        await deleteBot(bot.id);
        show({ kind: "list" }, "Bot deleted.");
        loadList(page, true);
      } catch (error) {
        if (handleAccess(error)) {
          return;
        }
        if (notFound(error)) {
          unavailable();
        } else {
          setDeleteError(
            writeError(error, "Could not delete the bot. Try again."),
          );
        }
      }
    });
  }

  return (
    <section className="bot-management" aria-label="Bot management">
      {notice && <p role="status">{notice}</p>}
      {selection.kind === "list" && (
        <>
          <div className="bot-toolbar">
            {canBrowseAll && (
              <nav className="bot-scope" aria-label="Bot ownership">
                <a href="/bots" aria-current={!allBots ? "page" : undefined}>
                  My Bots
                </a>
                <a
                  href="/bots?view=all"
                  aria-current={allBots ? "page" : undefined}
                >
                  All bots
                </a>
              </nav>
            )}
            <button
              className="create-bot"
              type="button"
              onClick={() => show({ kind: "create" })}
            >
              Create bot
            </button>
          </div>
          {list === "loading" && <p role="status">Loading bots…</p>}
          {list === "failed" && (
            <>
              <p role="alert">Could not load bots.</p>
              <button
                type="button"
                onClick={() => loadList(page, query.previousIfEmpty)}
              >
                Try again
              </button>
            </>
          )}
          {typeof list === "object" && (
            <>
              {list.items.length ? (
                <ul className="bot-list">
                  {list.items.map((bot) => (
                    <li key={bot.id}>
                      <button
                        type="button"
                        onClick={() => show({ kind: "loading", id: bot.id })}
                      >
                        {bot.name}
                      </button>
                      <span
                        className="bot-status"
                        data-published={bot.published}
                      >
                        {publicationStatus(bot.published)}
                      </span>
                    </li>
                  ))}
                </ul>
              ) : (
                <p>No bots on this page.</p>
              )}
              <div className="bot-actions" role="group" aria-label="Bot pages">
                <button
                  type="button"
                  disabled={page === 0}
                  onClick={() => loadList(page - 1)}
                >
                  Previous
                </button>
                <span>Page {page + 1}</span>
                <button
                  type="button"
                  disabled={!list.hasNext || page === 2147483647}
                  onClick={() => loadList(page + 1)}
                >
                  Next
                </button>
              </div>
            </>
          )}
        </>
      )}
      {selection.kind !== "list" &&
        selection.kind !== "create" &&
        selection.kind !== "edit" && (
          <button
            className="action-secondary"
            type="button"
            disabled={pending}
            onClick={() => show({ kind: "list" })}
          >
            Back to bots
          </button>
        )}
      {selection.kind === "loading" && <p role="status">Loading bot…</p>}
      {selection.kind === "unavailable" && (
        <p role="alert">This bot is unavailable.</p>
      )}
      {selection.kind === "failed" && (
        <>
          <p role="alert">Could not load the bot.</p>
          <button
            type="button"
            onClick={() => show({ kind: "loading", id: selection.id })}
          >
            Try again
          </button>
        </>
      )}
      {(selection.kind === "view" || selection.kind === "confirm-delete") && (
        <>
          <h3>{selection.bot.name}</h3>
          <dl className="bot-details">
            <dt>Publication status</dt>
            <dd>{publicationStatus(selection.bot.published)}</dd>
            <dt>Type</dt>
            <dd>{selection.bot.type}</dd>
            <dt>Description</dt>
            <dd>{selection.bot.description}</dd>
            <dt>Meta-prompt</dt>
            <dd>{selection.bot.metaPrompt}</dd>
            <dt>Greeting</dt>
            <dd>{selection.bot.greetingMessage ?? "None"}</dd>
          </dl>
          {selection.kind === "confirm-delete" ? (
            <>
              <p id="bot-delete-description">Permanently delete this bot?</p>
              {deleteError && <p role="alert">{deleteError}</p>}
              <div
                className="bot-actions"
                role="group"
                aria-labelledby="bot-delete-description"
              >
                <button
                  className="action-danger"
                  type="button"
                  disabled={pending}
                  onClick={() => remove(selection.bot)}
                >
                  {pending ? "Deleting…" : "Permanently delete"}
                </button>
                <button
                  className="action-secondary"
                  type="button"
                  disabled={pending}
                  onClick={() => show({ kind: "view", bot: selection.bot })}
                >
                  Cancel
                </button>
              </div>
            </>
          ) : (
            <div className="bot-actions">
              <button
                type="button"
                onClick={() => show({ kind: "edit", bot: selection.bot })}
              >
                Edit bot
              </button>
              <button
                className="action-danger"
                type="button"
                onClick={() =>
                  show({ kind: "confirm-delete", bot: selection.bot })
                }
              >
                Delete bot
              </button>
            </div>
          )}
        </>
      )}
      {(selection.kind === "create" || selection.kind === "edit") && (
        <BotForm
          bot={selection.kind === "edit" ? selection.bot : undefined}
          pending={pending}
          runWrite={runWrite}
          onSaved={(bot) => {
            show({ kind: "view", bot }, "Bot saved.");
            loadList(page);
          }}
          onUnavailable={unavailable}
          onCancel={() =>
            show(
              selection.kind === "edit"
                ? { kind: "view", bot: selection.bot }
                : { kind: "list" },
            )
          }
        />
      )}
    </section>
  );
}
