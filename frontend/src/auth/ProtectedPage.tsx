import { useCallback, useRef, useState, type SubmitEvent } from "react";
import { BotManagement } from "../bots/BotManagement";
import { ModelManagement } from "../models/ModelManagement";
import {
  ApiError,
  updateUsername,
  writeError,
  type Account,
  type AccountAccess,
} from "./authApi";

export function ProtectedPage({
  session,
  adminOnly,
  showBots = false,
  requestAllBots = false,
  onAccountUpdated,
  onSessionEnded,
}: {
  session: AccountAccess;
  adminOnly: boolean;
  showBots?: boolean;
  requestAllBots?: boolean;
  onAccountUpdated: (account: Account) => void;
  onSessionEnded: () => void;
}) {
  const [denied, setDenied] = useState(false);
  const onDenied = useCallback(() => setDenied(true), []);
  const allBots =
    requestAllBots &&
    !denied &&
    session.kind === "allowed" &&
    session.account.isAdmin;

  return (
    <section className="auth-panel" aria-labelledby="protected-title">
      <h2 id="protected-title">
        {showBots
          ? allBots
            ? "All bots"
            : "My Bots"
          : adminOnly
            ? "Administration"
            : "Account"}
      </h2>
      <ProtectedContent
        access={denied ? { kind: "denied" } : session}
        adminOnly={adminOnly}
        showBots={showBots}
        requestAllBots={allBots}
        onDenied={onDenied}
        onAccountUpdated={onAccountUpdated}
        onSessionEnded={onSessionEnded}
      />
    </section>
  );
}

export function ProtectedContent({
  access,
  adminOnly,
  showBots = false,
  requestAllBots = false,
  onAccountUpdated,
  onDenied,
  onSessionEnded,
}: {
  access: AccountAccess;
  adminOnly: boolean;
  showBots?: boolean;
  requestAllBots?: boolean;
  onAccountUpdated: (account: Account) => void;
  onDenied: () => void;
  onSessionEnded: () => void;
}) {
  const routeAccess: AccountAccess =
    access.kind === "allowed" && adminOnly && !access.account.isAdmin
      ? { kind: "denied" }
      : access;
  switch (routeAccess.kind) {
    case "allowed":
      return (
        <SignedInContent
          account={routeAccess.account}
          adminOnly={adminOnly}
          showBots={showBots}
          allBots={requestAllBots && routeAccess.account.isAdmin}
          onAccountUpdated={onAccountUpdated}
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
      return null;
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
  account,
  adminOnly,
  showBots,
  allBots,
  onAccountUpdated,
  onDenied,
  onSessionEnded,
}: {
  account: Account;
  adminOnly: boolean;
  showBots: boolean;
  allBots: boolean;
  onAccountUpdated: (account: Account) => void;
  onDenied: () => void;
  onSessionEnded: () => void;
}) {
  const [username, setUsername] = useState(account.username);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState("");
  const [fieldError, setFieldError] = useState("");
  const [saved, setSaved] = useState(false);
  const inFlight = useRef(false);

  async function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    if (inFlight.current) {
      return;
    }
    inFlight.current = true;
    setPending(true);
    setError("");
    setFieldError("");
    setSaved(false);
    try {
      const updated = await updateUsername(username);
      onAccountUpdated(updated);
      setUsername(updated.username);
      setSaved(true);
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
            writeError(error, "Could not save your username. Try again."),
          );
        }
      }
    } finally {
      setPending(false);
      inFlight.current = false;
    }
  }

  return (
    <>
      <p>Signed in as {account.username}.</p>
      {showBots ? (
        <>
          {account.isAdmin && (
            <p>
              {allBots ? (
                <a href="/bots">My Bots</a>
              ) : (
                <a href="/bots?view=all">All bots</a>
              )}
            </p>
          )}
          <BotManagement
            key={String(allBots)}
            allBots={allBots}
            onDenied={onDenied}
            onSessionEnded={onSessionEnded}
          />
        </>
      ) : adminOnly ? (
        <ModelManagement onDenied={onDenied} onSessionEnded={onSessionEnded} />
      ) : (
        <>
          <p>
            Bottie balance <strong>{account.bottiesBalance}</strong>
          </p>
          <form onSubmit={handleSubmit} aria-busy={pending}>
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
              disabled={pending}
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
            <button type="submit" disabled={pending}>
              {pending ? "Saving…" : "Save username"}
            </button>
          </form>
          {error && <p role="alert">{error}</p>}
        </>
      )}
    </>
  );
}
