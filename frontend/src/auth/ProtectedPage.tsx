import {
  useCallback,
  useEffect,
  useRef,
  useState,
  type SubmitEvent,
} from "react";
import { BotManagement } from "../bots/BotManagement";
import { ModelsTab } from "../models/ModelsTab";
import {
  ApiError,
  checkAccountAccess,
  signOut,
  updateUsername,
  writeError,
  type Account,
  type AccountAccess,
} from "./authApi";

export function ProtectedPage({
  adminOnly,
  showBots = false,
}: {
  adminOnly: boolean;
  showBots?: boolean;
}) {
  const [access, setAccess] = useState<AccountAccess>({ kind: "loading" });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    void checkAccountAccess(adminOnly, controller.signal).then((result) => {
      if (controller.signal.aborted) {
        return;
      }
      if (result.kind === "sign-in-required") {
        window.location.replace("/sign-in");
        return;
      }
      setAccess(result);
    });
    return () => controller.abort();
  }, [adminOnly, attempt]);

  const onDenied = useCallback(() => setAccess({ kind: "denied" }), []);
  const onSessionEnded = useCallback(() => {
    setAccess({ kind: "sign-in-required" });
    window.location.replace("/sign-in");
  }, []);

  return (
    <section className="auth-panel" aria-labelledby="protected-title">
      <h2 id="protected-title">
        {showBots ? "Bots" : adminOnly ? "Administration" : "Account"}
      </h2>
      <ProtectedContent
        access={access}
        adminOnly={adminOnly}
        showBots={showBots}
        onDenied={onDenied}
        onSessionEnded={onSessionEnded}
        onRetry={() => {
          setAccess({ kind: "loading" });
          setAttempt((previous) => previous + 1);
        }}
      />
    </section>
  );
}

export function ProtectedContent({
  access,
  adminOnly,
  showBots = false,
  onRetry,
  onDenied,
  onSessionEnded,
}: {
  access: AccountAccess;
  adminOnly: boolean;
  showBots?: boolean;
  onRetry: () => void;
  onDenied: () => void;
  onSessionEnded: () => void;
}) {
  switch (access.kind) {
    case "allowed":
      return (
        <SignedInContent
          initialAccount={access.account}
          adminOnly={adminOnly}
          showBots={showBots}
          onDenied={onDenied}
          onSessionEnded={onSessionEnded}
        />
      );
    case "denied":
      return (
        <p role="alert">
          {adminOnly
            ? "This account does not have administrator access."
            : "Access is denied."}
        </p>
      );
    case "unavailable":
      return (
        <>
          <p role="alert">Could not check your sign-in status.</p>
          <button type="button" onClick={onRetry}>
            Try again
          </button>
        </>
      );
    case "sign-in-required":
    case "loading":
      return <p role="status">Checking sign-in status…</p>;
  }
}

export function usernameError(error: unknown) {
  return error instanceof ApiError && error.code === "validation_failed"
    ? (error.errors.find((issue) => issue.pointer === "/username")?.message ??
        "Enter a valid username.")
    : "";
}

function SignedInContent({
  initialAccount,
  adminOnly,
  showBots,
  onDenied,
  onSessionEnded,
}: {
  initialAccount: Account;
  adminOnly: boolean;
  showBots: boolean;
  onDenied: () => void;
  onSessionEnded: () => void;
}) {
  const [account, setAccount] = useState(initialAccount);
  const [username, setUsername] = useState(initialAccount.username);
  const [pending, setPending] = useState<"save" | "sign-out" | null>(null);
  const [error, setError] = useState("");
  const [fieldError, setFieldError] = useState("");
  const [saved, setSaved] = useState(false);
  const inFlight = useRef(false);

  async function runWrite(action: "save" | "sign-out") {
    if (inFlight.current) {
      return;
    }
    inFlight.current = true;
    setPending(action);
    setError("");
    setFieldError("");
    setSaved(false);
    try {
      if (action === "sign-out") {
        await signOut();
        onSessionEnded();
      } else {
        const updated = await updateUsername(username);
        setAccount(updated);
        setUsername(updated.username);
        setSaved(true);
      }
    } catch (error) {
      if (error instanceof ApiError && error.status === 401) {
        onSessionEnded();
      } else if (error instanceof ApiError && error.code === "access_denied") {
        onDenied();
      } else {
        const validation = usernameError(error);
        setFieldError(validation);
        if (!validation) {
          setError(
            writeError(
              error,
              action === "save"
                ? "Could not save your username. Try again."
                : "Could not sign out. Try again.",
            ),
          );
        }
      }
    } finally {
      setPending(null);
      inFlight.current = false;
    }
  }

  function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    void runWrite("save");
  }

  return (
    <>
      <p>Signed in as {account.username}.</p>
      <p>
        <a href={showBots ? "/account" : "/bots"}>
          {showBots ? "Account" : "Manage bots"}
        </a>
      </p>
      {showBots ? (
        <BotManagement onDenied={onDenied} onSessionEnded={onSessionEnded} />
      ) : adminOnly ? (
        <>
          <p>
            <a href="/account">Account</a>
          </p>
          <ModelsTab onDenied={onDenied} onSessionEnded={onSessionEnded} />
        </>
      ) : (
        <>
          <p>
            Bottie balance <strong>{account.bottiesBalance}</strong>
          </p>
          <form onSubmit={handleSubmit} aria-busy={pending === "save"}>
            <label htmlFor="account-username">Public username</label>
            <input
              id="account-username"
              name="username"
              autoComplete="nickname"
              value={username}
              onChange={(event) => {
                setUsername(event.target.value);
                setSaved(false);
              }}
              disabled={pending !== null}
              aria-invalid={fieldError ? true : undefined}
              aria-describedby={
                fieldError ? "account-username-error" : undefined
              }
            />
            {fieldError && (
              <p id="account-username-error" role="alert">
                {fieldError}
              </p>
            )}
            {saved && <p role="status">Username saved.</p>}
            <button type="submit" disabled={pending !== null}>
              {pending === "save" ? "Saving…" : "Save username"}
            </button>
          </form>
          {account.isAdmin && (
            <p>
              <a href="/admin">Administration</a>
            </p>
          )}
        </>
      )}
      <div className="auth-actions">
        {error && <p role="alert">{error}</p>}
        <button
          type="button"
          disabled={pending !== null}
          onClick={() => {
            void runWrite("sign-out");
          }}
        >
          {pending === "sign-out" ? "Signing out…" : "Sign out"}
        </button>
      </div>
    </>
  );
}
