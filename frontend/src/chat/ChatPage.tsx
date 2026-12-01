import { useEffect, useRef, useState, type SubmitEvent } from "react";
import {
  ApiError,
  request,
  writeError,
  type Account,
  type AccountAccess,
} from "../auth/authApi";
import { detailPath } from "../catalog/catalogApi";
import { loadChat, sendChat, type ChatData } from "./chatApi";
import "./chat.css";

export function ChatPage({
  botId,
  session,
  onBalanceUpdated,
  onSessionEnded,
}: {
  botId: string;
  session: AccountAccess;
  onBalanceUpdated: (accountId: string, balance: number) => void;
  onSessionEnded: () => void;
}) {
  if (session.kind === "allowed") {
    return (
      <Chat
        key={session.account.id}
        botId={botId}
        account={session.account}
        onBalanceUpdated={onBalanceUpdated}
        onSessionEnded={onSessionEnded}
      />
    );
  }

  return (
    <section className="auth-panel">
      <h2>Chat</h2>
      {session.kind === "denied" && <p role="alert">Access is denied.</p>}
      {(session.kind === "loading" || session.kind === "sign-in-required") && (
        <p role="status">Checking sign-in status…</p>
      )}
    </section>
  );
}

type LoadState =
  | { kind: "loading" | "unavailable" | "denied" | "error" }
  | { kind: "ready"; data: ChatData };

function Chat({
  botId,
  account: { id: accountId, bottiesBalance },
  onBalanceUpdated,
  onSessionEnded,
}: {
  botId: string;
  account: Account;
  onBalanceUpdated: (accountId: string, balance: number) => void;
  onSessionEnded: () => void;
}) {
  const [state, setState] = useState<LoadState>({ kind: "loading" });
  const [reload, setReload] = useState<{
    attempt: number;
    preferredModelId?: string;
  }>({ attempt: 0 });
  const [draft, setDraft] = useState("");
  const [modelId, setModelId] = useState("");
  const [pending, setPending] = useState(false);
  const [sendError, setSendError] = useState("");
  const inFlight = useRef(false);

  useEffect(() => {
    const controller = new AbortController();
    const { signal } = controller;
    const currentAccount =
      reload.attempt > 0
        ? request<Account>("/users/me", { signal })
        : undefined;
    void Promise.all([loadChat(botId, signal), currentAccount]).then(
      ([data, refreshedAccount]) => {
        if (controller.signal.aborted) return;
        if (refreshedAccount) {
          if (refreshedAccount.id !== accountId) {
            onSessionEnded();
            return;
          }
          onBalanceUpdated(accountId, refreshedAccount.bottiesBalance);
        }
        const restored = reload.preferredModelId ?? data.modelId;
        setModelId(
          restored && data.models.some((model) => model.id === restored)
            ? restored
            : "",
        );
        setState({ kind: "ready", data });
      },
      (error: unknown) => {
        if (controller.signal.aborted) return;
        controller.abort();
        if (error instanceof ApiError && error.status === 401) {
          onSessionEnded();
        } else if (error instanceof ApiError && error.status === 403) {
          setState({ kind: "denied" });
        } else if (
          error instanceof ApiError &&
          (error.status === 404 || error.code === "invalid_bot_id")
        ) {
          setState({ kind: "unavailable" });
        } else {
          setState({ kind: "error" });
        }
      },
    );
    return () => controller.abort();
  }, [botId, accountId, onBalanceUpdated, onSessionEnded, reload]);

  function refresh(preferredModelId?: string) {
    setState({ kind: "loading" });
    setReload((previous) => ({
      attempt: previous.attempt + 1,
      preferredModelId,
    }));
  }

  async function submit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    if (
      inFlight.current ||
      state.kind !== "ready" ||
      !modelId ||
      !draft.trim()
    ) {
      return;
    }
    inFlight.current = true;
    setPending(true);
    setSendError("");
    try {
      const result = await sendChat(botId, draft, modelId);
      onBalanceUpdated(accountId, result.bottiesBalance);
      setDraft("");
      const selected = result.conversation.modelId;
      setModelId(selected ?? "");
      setState({
        kind: "ready",
        data: {
          ...state.data,
          modelId: selected,
          models:
            selected === null
              ? state.data.models.filter((model) => model.id !== modelId)
              : state.data.models,
          messages: [
            ...state.data.messages,
            result.userMessage,
            result.assistantMessage,
          ],
        },
      });
      if (selected === null) {
        setSendError("The model was removed during the send.");
      }
    } catch (error) {
      const code = error instanceof ApiError ? error.code : undefined;
      if (error instanceof ApiError && error.status === 401) {
        onSessionEnded();
      } else if (code === "access_denied") {
        setState({ kind: "denied" });
      } else {
        const chooseModel =
          code === "model_unavailable" || code === "model_selection_required";
        if (
          code === "model_provider_error" ||
          code === "model_provider_timeout"
        ) {
          setDraft("");
        }
        setSendError(sendFeedback(error));
        refresh(chooseModel ? "" : modelId);
      }
    } finally {
      inFlight.current = false;
      setPending(false);
    }
  }

  return (
    <section className="auth-panel chat">
      <p>
        <a href={detailPath(botId)}>Back to bot</a>
      </p>
      <h2>{state.kind === "ready" ? state.data.bot.name : "Chat"}</h2>
      {state.kind === "loading" && <p role="status">Loading chat…</p>}
      {state.kind === "unavailable" && (
        <p role="alert">This bot is unavailable.</p>
      )}
      {state.kind === "denied" && <p role="alert">Access is denied.</p>}
      {state.kind === "error" && (
        <>
          <p role="alert">Could not load the chat.</p>
          <button
            type="button"
            onClick={() => refresh(reload.preferredModelId)}
          >
            Try again
          </button>
        </>
      )}
      {sendError && state.kind !== "unavailable" && state.kind !== "denied" && (
        <p role="alert">{sendError}</p>
      )}
      {state.kind === "ready" && (
        <>
          <section className="chat-history" aria-label="Conversation history">
            {state.data.messages.length === 0 ? (
              <p>No messages yet.</p>
            ) : (
              <ol>
                {state.data.messages.map((message) => (
                  <li key={message.id} data-role={message.role}>
                    <strong>
                      {message.role === "user"
                        ? "You"
                        : (message.modelName ?? "Assistant")}
                    </strong>
                    <p>{message.content}</p>
                  </li>
                ))}
              </ol>
            )}
          </section>
          <form onSubmit={submit} aria-busy={pending}>
            <p role="status">Bottie balance: {bottiesBalance}</p>
            <label htmlFor="chat-model">Model</label>
            <select
              id="chat-model"
              value={modelId}
              onChange={(event) => setModelId(event.target.value)}
              disabled={pending || state.data.models.length === 0}
            >
              <option value="" disabled>
                Choose a model
              </option>
              {state.data.models.map((model) => (
                <option key={model.id} value={model.id}>
                  {model.name} ({model.requestCostBotties}{" "}
                  {model.requestCostBotties === 1 ? "Bottie" : "Botties"})
                </option>
              ))}
            </select>
            {state.data.models.length === 0 && (
              <p>No models are available. An administrator needs to add one.</p>
            )}
            <label htmlFor="chat-message">Message</label>
            <textarea
              id="chat-message"
              rows={4}
              value={draft}
              onChange={(event) => setDraft(event.target.value)}
              disabled={pending}
            />
            <div className="chat-actions">
              <button
                type="submit"
                disabled={pending || !modelId || !draft.trim()}
              >
                {pending ? "Waiting for reply…" : "Send"}
              </button>
              <button
                type="button"
                onClick={() => refresh(draft ? modelId : undefined)}
                disabled={pending}
              >
                Refresh chat
              </button>
            </div>
          </form>
        </>
      )}
    </section>
  );
}

function sendFeedback(error: unknown) {
  if (error instanceof ApiError) {
    switch (error.code) {
      case "model_selection_required":
      case "model_unavailable":
        return "Choose an available model before sending.";
      case "chat_send_in_progress":
        return "Another send is still in progress. Refresh the chat to check for its reply.";
      case "insufficient_botties":
        return "There are not enough Botties available for this model. Choose a cheaper model or refresh the chat to check your balance.";
      case "model_provider_timeout":
        return "The selected model did not reply within 60 seconds.";
      case "model_provider_error":
        return "The selected model did not return a valid reply.";
      case "validation_failed":
        return (
          error.errors.find((issue) => issue.pointer === "/content")?.message ??
          "Check your message and model selection."
        );
    }
  }
  return writeError(
    error,
    "Could not confirm the send. Check the refreshed history before sending again.",
  );
}
