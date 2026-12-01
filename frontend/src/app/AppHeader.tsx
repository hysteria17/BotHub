import { useRef, useState } from "react";
import { signOut, writeError, type AccountAccess } from "../auth/authApi";

export function AppHeader({
  session,
  onRetry,
  onSessionEnded,
}: {
  session: AccountAccess;
  onRetry: () => void;
  onSessionEnded: () => void;
}) {
  const inFlight = useRef(false);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState("");

  async function handleSignOut() {
    if (inFlight.current) return;
    inFlight.current = true;
    setPending(true);
    setError("");
    try {
      await signOut();
      onSessionEnded();
    } catch (error) {
      setError(writeError(error, "Could not sign out. Try again."));
    } finally {
      inFlight.current = false;
      setPending(false);
    }
  }

  return (
    <header className="app-header">
      <h1>
        <a href="/" aria-label="BotHub home">
          BotHub
        </a>
      </h1>
      {session.kind === "sign-in-required" && (
        <nav aria-label="Account">
          <a href="/sign-in">Sign in</a>
        </nav>
      )}
      {session.kind === "allowed" && (
        <div className="account-navigation">
          <button
            type="button"
            className="account-trigger"
            popoverTarget="account-navigation"
            aria-label={`Account menu for ${session.account.username}`}
          >
            <span className="account-avatar" aria-hidden="true">
              {Array.from(session.account.username)[0]}
            </span>
            <span className="account-name">{session.account.username}</span>
          </button>
          <nav
            id="account-navigation"
            className="account-dropdown"
            aria-label="Account"
            popover="auto"
          >
            <a href="/account">Account</a>
            <a href="/bots">My Bots</a>
            {session.account.isAdmin && <a href="/admin">Administration</a>}
            <button type="button" disabled={pending} onClick={handleSignOut}>
              {pending ? "Signing out…" : "Sign out"}
            </button>
          </nav>
        </div>
      )}
      {session.kind === "unavailable" && (
        <div className="app-header-feedback">
          <p role="alert">Could not check your sign-in status.</p>
          <button type="button" onClick={onRetry}>
            Try again
          </button>
        </div>
      )}
      {session.kind === "allowed" && error && (
        <p className="app-header-error" role="alert">
          {error}
        </p>
      )}
    </header>
  );
}
