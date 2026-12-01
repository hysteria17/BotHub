import { useState, type SubmitEvent } from "react";
import { ApiError, writeError } from "../auth/authApi";
import { saveBot, type BotPatch, type ManagedBot } from "./botApi";

const textFields = [
  { name: "name", label: "Name" },
  { name: "description", label: "Description" },
  { name: "metaPrompt", label: "Meta-prompt" },
  { name: "greetingMessage", label: "Greeting (optional)" },
] as const;

function draftFor(bot?: ManagedBot) {
  return {
    name: bot?.name ?? "",
    description: bot?.description ?? "",
    metaPrompt: bot?.metaPrompt ?? "",
    type: bot?.type ?? "Entertainment",
    greetingMessage: bot?.greetingMessage ?? "",
    published: bot?.published ?? false,
  };
}

function changesFor(
  bot: ManagedBot,
  draft: ReturnType<typeof draftFor>,
): BotPatch {
  const changes: BotPatch = {};
  for (const field of ["name", "description", "metaPrompt"] as const) {
    if (draft[field] !== bot[field]) {
      changes[field] = draft[field];
    }
  }
  if (draft.type !== bot.type) {
    changes.type = draft.type;
  }
  if (draft.published !== bot.published) {
    changes.published = draft.published;
  }
  if (draft.greetingMessage !== (bot.greetingMessage ?? "")) {
    changes.greetingMessage = draft.greetingMessage || null;
  }
  return changes;
}

export function BotForm({
  bot,
  pending,
  runWrite,
  onSaved,
  onUnavailable,
  onCancel,
}: {
  bot?: ManagedBot;
  pending: boolean;
  runWrite: (action: () => Promise<void>) => void;
  onSaved: (bot: ManagedBot) => void;
  onUnavailable: () => void;
  onCancel: () => void;
}) {
  const [draft, setDraft] = useState(() => draftFor(bot));
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [error, setError] = useState("");

  function change<K extends keyof typeof draft>(
    field: K,
    value: (typeof draft)[K],
  ) {
    setDraft((current) => ({ ...current, [field]: value }));
    setErrors((current) => ({ ...current, [`/${field}`]: "" }));
  }

  function submit(event: SubmitEvent<HTMLFormElement>) {
    event.preventDefault();
    runWrite(async () => {
      setError("");
      setErrors({});
      try {
        if (bot) {
          onSaved(await saveBot(bot.id, changesFor(bot, draft)));
        } else {
          const { name, description, metaPrompt, type, greetingMessage } =
            draft;
          onSaved(
            await saveBot(undefined, {
              name,
              description,
              metaPrompt,
              type,
              ...(greetingMessage ? { greetingMessage } : {}),
            }),
          );
        }
      } catch (error) {
        if (error instanceof ApiError) {
          if (error.code === "bot_not_found") {
            onUnavailable();
            return;
          }
          if (error.code === "bot_name_already_exists") {
            setErrors({ "/name": "A bot with this name already exists." });
            return;
          }
          if (error.code === "validation_failed") {
            setErrors(
              Object.fromEntries(
                error.errors.map((issue) => [issue.pointer, issue.message]),
              ),
            );
            setError("Check the highlighted fields and try again.");
            return;
          }
          if (error.status === 401 || error.code === "access_denied") {
            throw error;
          }
        }
        setError(writeError(error, "Could not save the bot. Try again."));
      }
    });
  }

  function fieldAttributes(field: keyof typeof draft) {
    const message = errors[`/${field}`];
    return {
      id: `bot-${field}`,
      name: field,
      "aria-invalid": message ? true : undefined,
      "aria-describedby": message ? `bot-${field}-error` : undefined,
    };
  }

  function fieldError(field: keyof typeof draft) {
    const message = errors[`/${field}`];
    return (
      message && (
        <p id={`bot-${field}-error`} role="alert">
          {message}
        </p>
      )
    );
  }

  return (
    <form onSubmit={submit} aria-busy={pending}>
      <h3>{bot ? "Edit bot" : "Create bot"}</h3>
      <fieldset disabled={pending} className="bot-fields">
        {textFields.map(({ name, label }) => (
          <div className="auth-field" key={name}>
            <label htmlFor={`bot-${name}`}>{label}</label>
            {name === "name" ? (
              <input
                {...fieldAttributes(name)}
                value={draft[name]}
                onChange={(event) => change(name, event.target.value)}
              />
            ) : (
              <textarea
                {...fieldAttributes(name)}
                rows={name === "metaPrompt" ? 5 : 3}
                value={draft[name]}
                onChange={(event) => change(name, event.target.value)}
              />
            )}
            {fieldError(name)}
          </div>
        ))}
        <div className="auth-field">
          <label htmlFor="bot-type">Type</label>
          <select
            {...fieldAttributes("type")}
            value={draft.type}
            onChange={(event) =>
              change(
                "type",
                event.target.value === "Professional"
                  ? "Professional"
                  : "Entertainment",
              )
            }
          >
            <option>Entertainment</option>
            <option>Professional</option>
          </select>
          {fieldError("type")}
        </div>
        {bot && (
          <div>
            <label>
              <input
                {...fieldAttributes("published")}
                type="checkbox"
                checked={draft.published}
                onChange={(event) => change("published", event.target.checked)}
              />{" "}
              Published
            </label>
            {fieldError("published")}
          </div>
        )}
      </fieldset>
      {error && <p role="alert">{error}</p>}
      <div className="bot-actions">
        <button type="submit" disabled={pending}>
          {pending ? "Saving…" : "Save bot"}
        </button>
        <button
          className="action-secondary"
          type="button"
          disabled={pending}
          onClick={onCancel}
        >
          Cancel
        </button>
      </div>
    </form>
  );
}
