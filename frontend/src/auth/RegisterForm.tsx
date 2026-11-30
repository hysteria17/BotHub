import { useRef, useState, type SubmitEvent } from "react";
import { ApiError, register, writeError, type FieldError } from "./authApi";

const fields = [
  { name: "email", label: "Email", type: "email", autoComplete: "username" },
  {
    name: "password",
    label: "Password",
    type: "password",
    autoComplete: "new-password",
  },
  {
    name: "passwordConfirmation",
    label: "Confirm password",
    type: "password",
    autoComplete: "new-password",
  },
];

export function registrationFeedback(error: unknown) {
  if (error instanceof ApiError) {
    if (error.code === "validation_failed") {
      return {
        message: error.detail ?? "Correct the invalid fields and try again.",
        fields: error.errors,
      };
    }
    if (error.code === "email_already_registered") {
      return {
        message: "",
        fields: [
          {
            pointer: "/email",
            code: error.code,
            message:
              error.detail ??
              "An account with this email address already exists.",
          },
        ],
      };
    }
  }
  return {
    message: writeError(error, "Could not create your account. Try again."),
    fields: [],
  };
}

export function RegistrationFields({ errors }: { errors: FieldError[] }) {
  return fields.map(({ name, label, type, autoComplete }) => {
    const id = `register-${name}`;
    const error = errors.find((issue) => issue.pointer === `/${name}`);
    return (
      <div className="auth-field" key={name}>
        <label htmlFor={id}>{label}</label>
        <input
          id={id}
          name={name}
          type={type}
          autoComplete={autoComplete}
          required
          aria-invalid={error ? true : undefined}
          aria-describedby={error ? `${id}-error` : undefined}
        />
        {error && (
          <p id={`${id}-error`} role="alert">
            {error.message}
          </p>
        )}
      </div>
    );
  });
}

export function RegisterForm({ returnPath }: { returnPath?: string }) {
  const next = returnPath
    ? new URLSearchParams({ next: returnPath }).toString()
    : "";
  const inFlight = useRef(false);
  const [submitting, setSubmitting] = useState(false);
  const [feedback, setFeedback] = useState<{
    message: string;
    fields: FieldError[];
  }>({
    message: "",
    fields: [],
  });

  async function handleSubmit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    if (inFlight.current) {
      return;
    }
    const form = event.currentTarget;
    const data = new FormData(form);
    inFlight.current = true;
    setSubmitting(true);
    setFeedback({ message: "", fields: [] });
    try {
      await register(
        String(data.get("email")),
        String(data.get("password")),
        String(data.get("passwordConfirmation")),
      );
      form.reset();
      window.location.assign(
        next ? `/sign-in?registered=1&${next}` : "/sign-in?registered=1",
      );
    } catch (error) {
      setFeedback(registrationFeedback(error));
      setSubmitting(false);
      inFlight.current = false;
    }
  }

  return (
    <section className="auth-panel" aria-labelledby="register-title">
      <h2 id="register-title">Create an account</h2>
      <form onSubmit={handleSubmit} aria-busy={submitting}>
        <RegistrationFields errors={feedback.fields} />
        {feedback.message && <p role="alert">{feedback.message}</p>}
        <button type="submit" disabled={submitting}>
          {submitting ? "Creating account…" : "Register"}
        </button>
      </form>
      <p>
        <a href={next ? `/sign-in?${next}` : "/sign-in"}>Sign in</a>
      </p>
    </section>
  );
}
