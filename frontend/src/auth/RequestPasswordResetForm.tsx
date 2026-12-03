import { useRef, useState, type SubmitEvent } from "react";
import { ApiError, requestPasswordReset, writeError } from "./authApi";

export function RequestPasswordResetForm() {
  const inFlight = useRef(false);
  const [submitting, setSubmitting] = useState(false);
  const [message, setMessage] = useState("");
  const [error, setError] = useState("");
  const [emailError, setEmailError] = useState("");

  async function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    if (inFlight.current) return;
    const form = event.currentTarget;
    const email = String(new FormData(form).get("email"));
    inFlight.current = true;
    setSubmitting(true);
    setError("");
    setEmailError("");
    setMessage("");
    try {
      const result = await requestPasswordReset(email);
      setMessage(result.message);
      form.reset();
    } catch (cause) {
      const fieldError =
        cause instanceof ApiError
          ? cause.errors.find((issue) => issue.pointer === "/email")
          : undefined;
      if (fieldError) {
        setEmailError(fieldError.message);
      } else {
        setError(
          writeError(cause, "Could not request a password reset. Try again."),
        );
      }
    } finally {
      inFlight.current = false;
      setSubmitting(false);
    }
  }

  return (
    <section
      className="auth-panel"
      aria-labelledby="request-password-reset-title"
    >
      <h2 id="request-password-reset-title">Reset password</h2>
      <form method="post" onSubmit={handleSubmit} aria-busy={submitting}>
        <label htmlFor="reset-email">Email</label>
        <input
          id="reset-email"
          name="email"
          type="email"
          autoComplete="email"
          required
          aria-invalid={emailError ? true : undefined}
          aria-describedby={emailError ? "reset-email-error" : undefined}
        />
        {emailError && (
          <p id="reset-email-error" role="alert">
            {emailError}
          </p>
        )}
        {error && <p role="alert">{error}</p>}
        <button type="submit" disabled={submitting}>
          {submitting ? "Requesting…" : "Reset"}
        </button>
      </form>
      {message && <p role="status">{message}</p>}
      <p>
        <a href="/sign-in">Sign in</a>
      </p>
    </section>
  );
}
