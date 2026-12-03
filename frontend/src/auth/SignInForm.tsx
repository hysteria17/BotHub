import { useRef, useState, type SubmitEvent } from "react";
import { signIn, type Account } from "./authApi";

export function signedInPath(account: Account) {
  return account.isAdmin ? "/admin" : "/account";
}

export function SignInForm({
  registered = false,
  passwordReset = false,
  returnPath,
}: {
  registered?: boolean;
  passwordReset?: boolean;
  returnPath?: string;
}) {
  const inFlight = useRef(false);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState("");

  async function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    if (inFlight.current) {
      return;
    }
    const form = new FormData(event.currentTarget);
    inFlight.current = true;
    setSubmitting(true);
    setError("");

    const result = await signIn(
      String(form.get("email")),
      String(form.get("password")),
    );
    if (result.kind === "signed-in") {
      window.location.assign(returnPath ?? signedInPath(result.account));
      return;
    }

    setError(result.message);
    setSubmitting(false);
    inFlight.current = false;
  }

  return (
    <section className="auth-panel" aria-labelledby="sign-in-title">
      <h2 id="sign-in-title">Sign in</h2>
      {registered && <p role="status">Account created. You can now sign in.</p>}
      {passwordReset && (
        <p role="status">Password updated. Sign in with your new password.</p>
      )}
      <form onSubmit={handleSubmit} aria-busy={submitting}>
        <label htmlFor="sign-in-email">Email</label>
        <input
          id="sign-in-email"
          name="email"
          type="email"
          autoComplete="username"
          required
        />
        <label htmlFor="sign-in-password">Password</label>
        <input
          id="sign-in-password"
          name="password"
          type="password"
          autoComplete="current-password"
          required
        />
        {error && <p role="alert">{error}</p>}
        <button type="submit" disabled={submitting}>
          {submitting ? "Signing in…" : "Sign in"}
        </button>
      </form>
      <p>
        <a href="/request-password-reset">Reset password</a>
      </p>
      <p>
        <a
          href={
            returnPath
              ? `/register?${new URLSearchParams({ next: returnPath })}`
              : "/register"
          }
        >
          Create an account
        </a>
      </p>
    </section>
  );
}
