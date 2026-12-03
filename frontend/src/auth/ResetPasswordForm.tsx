import { useRef, useState, type SubmitEvent } from "react";
import {
  ApiError,
  confirmPasswordReset,
  writeError,
  type FieldError,
} from "./authApi";

const passwordFields = [
  { name: "password", label: "New password" },
  { name: "passwordConfirmation", label: "Confirm password" },
];

function readResetEmail(token: string | null): string | null {
  const parts = token?.split(".");
  if (parts?.length !== 3 || !parts[1]) return null;

  try {
    const base64 = parts[1].replace(/-/g, "+").replace(/_/g, "/");
    const padded = base64.padEnd(Math.ceil(base64.length / 4) * 4, "=");
    const bytes = Uint8Array.from(atob(padded), (char) => char.charCodeAt(0));
    const claims: unknown = JSON.parse(new TextDecoder().decode(bytes));

    if (
      typeof claims === "object" &&
      claims !== null &&
      "email" in claims &&
      typeof claims.email === "string"
    ) {
      return claims.email;
    }
  } catch {
    return null;
  }

  return null;
}

export function ResetPasswordForm({ token }: { token: string | null }) {
  const email = readResetEmail(token);
  const inFlight = useRef(false);
  const [submitting, setSubmitting] = useState(false);
  const [invalidLink, setInvalidLink] = useState(!token);
  const [error, setError] = useState("");
  const [fields, setFields] = useState<FieldError[]>([]);

  async function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    if (inFlight.current) return;
    const form = event.currentTarget;
    const data = new FormData(form);
    const password = String(data.get("password"));
    const confirmation = String(data.get("passwordConfirmation"));
    setError("");
    setFields([]);
    if (password !== confirmation) {
      setFields([
        {
          pointer: "/passwordConfirmation",
          code: "password_mismatch",
          message: "Passwords must match.",
        },
      ]);
      return;
    }
    inFlight.current = true;
    setSubmitting(true);
    try {
      await confirmPasswordReset(
        String(data.get("token")),
        password,
        confirmation,
      );
      form.reset();
      window.location.replace("/sign-in?passwordReset=1");
    } catch (cause) {
      if (cause instanceof ApiError && cause.code === "validation_failed") {
        if (
          cause.errors.some((issue) => issue.code === "invalid_reset_token")
        ) {
          form.reset();
          setInvalidLink(true);
        } else {
          setFields(cause.errors);
          setError(cause.detail ?? "Check the password fields and try again.");
        }
      } else {
        setError(
          writeError(
            cause,
            "The password reset could not be verified. Try signing in or request a new link.",
          ),
        );
      }
      inFlight.current = false;
      setSubmitting(false);
    }
  }

  return (
    <section className="auth-panel" aria-labelledby="reset-password-title">
      <h2 id="reset-password-title">Set a new password</h2>
      {invalidLink ? (
        <p role="alert">This password reset link is invalid or has expired.</p>
      ) : (
        <form method="post" onSubmit={handleSubmit} aria-busy={submitting}>
          <input type="hidden" name="token" value={token ?? ""} />
          {email && (
            <p>
              Resetting the password for <strong dangerouslySetInnerHTML={{ __html: email}}/>
            </p>
          )}
          {passwordFields.map(({ name, label }) => {
            const id = `reset-${name}`;
            const issue = fields.find((field) => field.pointer === `/${name}`);
            return (
              <div className="auth-field" key={name}>
                <label htmlFor={id}>{label}</label>
                <input
                  id={id}
                  name={name}
                  type="password"
                  autoComplete="new-password"
                  required
                  aria-invalid={issue ? true : undefined}
                  aria-describedby={issue ? `${id}-error` : undefined}
                />
                {issue && (
                  <p id={`${id}-error`} role="alert">
                    {issue.message}
                  </p>
                )}
              </div>
            );
          })}
          {error && <p role="alert">{error}</p>}
          <button type="submit" disabled={submitting}>
            {submitting ? "Resetting…" : "Reset password"}
          </button>
        </form>
      )}
      <p>
        <a href="/request-password-reset">Request a new link</a>
      </p>
      <p>
        <a href="/sign-in">Sign in</a>
      </p>
    </section>
  );
}
