import { useRef, useState, type ReactNode } from "react";
import { ApiError, writeError } from "../auth/authApi";
import { saveModel, testModelConnection, type SavedModel } from "./modelApi";
import {
  connectionValues,
  initialValues,
  saveValues,
  type ModelFormValues,
} from "./modelFormValues";

type Action = "save" | "test";
type Feedback = { message: string; error: boolean };
type Field = Exclude<keyof ModelFormValues, "tokenAction">;

function ModelField({
  field,
  label,
  error,
  children,
}: {
  field: Field;
  label: string;
  error?: string;
  children: (attributes: {
    id: string;
    "aria-invalid"?: true;
    "aria-describedby"?: string;
  }) => ReactNode;
}) {
  const id = `model-${field}`;
  return (
    <div className="auth-field">
      <label htmlFor={id}>{label}</label>
      {children({
        id,
        "aria-invalid": error ? true : undefined,
        "aria-describedby": error ? `${id}-error` : undefined,
      })}
      {error && (
        <p role="alert" id={`${id}-error`}>
          {error}
        </p>
      )}
    </div>
  );
}

export function ModelForm({
  model,
  onSaved,
  onCancel,
  onAccessError,
  onUnavailable,
}: {
  model?: SavedModel;
  onSaved: (saved: SavedModel) => void;
  onCancel: () => void;
  onAccessError: (error: unknown) => boolean;
  onUnavailable: () => void;
}) {
  const [values, setValues] = useState(() => initialValues(model));
  const [pending, setPending] = useState<Action | null>(null);
  const [testFeedback, setTestFeedback] = useState<Feedback | null>(null);
  const [saveFeedback, setSaveFeedback] = useState("");
  const [errors, setErrors] = useState<Record<string, string>>({});
  const inFlight = useRef(false);

  function change<K extends keyof ModelFormValues>(
    field: K,
    value: ModelFormValues[K],
  ) {
    setValues((previous) => ({
      ...previous,
      [field]: value,
      ...(field === "tokenAction" ? { apiToken: "" } : {}),
    }));
    if (
      field === "apiBaseUrl" ||
      field === "name" ||
      field === "apiToken" ||
      field === "tokenAction"
    ) {
      setTestFeedback(null);
    }
    setErrors((previous) => ({
      ...previous,
      [`/${field === "tokenAction" ? "apiToken" : field}`]: "",
    }));
    setSaveFeedback("");
  }

  const connection = connectionValues(values, model);

  async function run(action: Action) {
    if (inFlight.current || (action === "test" && !connection)) {
      return;
    }
    if (action === "save" && values.requestCostBotties === "") {
      setErrors({ "/requestCostBotties": "Enter a request cost." });
      return;
    }
    inFlight.current = true;
    setPending(action);
    setErrors({});
    if (action === "test") {
      setTestFeedback(null);
    } else {
      setSaveFeedback("");
    }

    try {
      if (action === "test" && connection) {
        await testModelConnection(connection);
        setTestFeedback({ message: "Connection successful.", error: false });
      } else {
        const saved = await saveModel(model?.id, saveValues(values, model));
        setValues(initialValues(saved));
        onSaved(saved);
      }
    } catch (error) {
      if (onAccessError(error)) {
        return;
      }
      if (error instanceof ApiError && error.code === "model_not_found") {
        onUnavailable();
        return;
      }
      if (error instanceof ApiError && error.code === "validation_failed") {
        setErrors(
          Object.fromEntries(
            error.errors.map((issue) => [issue.pointer, issue.message]),
          ),
        );
      }
      const fallback =
        error instanceof ApiError
          ? (error.detail ?? "The request failed. Try again.")
          : "The request failed. Try again.";
      const message = writeError(error, fallback);
      if (action === "test") {
        setTestFeedback({ message, error: true });
      } else {
        setSaveFeedback(message);
      }
    } finally {
      inFlight.current = false;
      setPending(null);
    }
  }

  return (
    <>
      <h3>{model ? "Edit model" : "Add model"}</h3>
      <form
        aria-busy={pending !== null}
        onSubmit={(event) => {
          event.preventDefault();
          void run("save");
        }}
      >
        <fieldset className="model-fields" disabled={pending !== null}>
          <ModelField
            field="apiBaseUrl"
            label="API base URL"
            error={errors["/apiBaseUrl"]}
          >
            {(attributes) => (
              <input
                {...attributes}
                type="url"
                value={values.apiBaseUrl}
                onChange={(event) => change("apiBaseUrl", event.target.value)}
              />
            )}
          </ModelField>
          <ModelField
            field="name"
            label="Model identifier"
            error={errors["/name"]}
          >
            {(attributes) => (
              <input
                {...attributes}
                value={values.name}
                onChange={(event) => change("name", event.target.value)}
              />
            )}
          </ModelField>
          <ModelField
            field="requestCostBotties"
            label="Request cost (Botties)"
            error={errors["/requestCostBotties"]}
          >
            {(attributes) => (
              <input
                {...attributes}
                type="number"
                min={0}
                max={2147483647}
                step={1}
                value={values.requestCostBotties}
                onChange={(event) =>
                  change("requestCostBotties", event.target.value)
                }
              />
            )}
          </ModelField>
          <ModelField
            field="providerName"
            label="Provider name"
            error={errors["/providerName"]}
          >
            {(attributes) => (
              <input
                {...attributes}
                value={values.providerName}
                onChange={(event) => change("providerName", event.target.value)}
              />
            )}
          </ModelField>
          <ModelField
            field="description"
            label="Description"
            error={errors["/description"]}
          >
            {(attributes) => (
              <textarea
                {...attributes}
                rows={3}
                value={values.description}
                onChange={(event) => change("description", event.target.value)}
              />
            )}
          </ModelField>
          {model && (
            <div className="auth-field">
              <label htmlFor="model-token-action">API token handling</label>
              <select
                id="model-token-action"
                value={values.tokenAction}
                onChange={(event) =>
                  change(
                    "tokenAction",
                    event.target.value as ModelFormValues["tokenAction"],
                  )
                }
              >
                <option value="keep">
                  {model.hasApiToken ? "Keep stored token" : "Keep token empty"}
                </option>
                <option value="replace">Enter replacement token</option>
                <option value="clear">Clear token</option>
              </select>
            </div>
          )}
          {values.tokenAction === "replace" && (
            <ModelField
              field="apiToken"
              label="API token"
              error={errors["/apiToken"]}
            >
              {(attributes) => (
                <input
                  {...attributes}
                  type="password"
                  autoComplete="new-password"
                  required={model !== undefined}
                  value={values.apiToken}
                  onChange={(event) => change("apiToken", event.target.value)}
                />
              )}
            </ModelField>
          )}
        </fieldset>
        {!connection && (
          <p>
            Enter a replacement token or choose Clear token to test these
            settings.
          </p>
        )}
        {testFeedback && (
          <p role={testFeedback.error ? "alert" : "status"}>
            {testFeedback.message}
          </p>
        )}
        {saveFeedback && <p role="alert">{saveFeedback}</p>}
        <div className="model-actions">
          <button
            type="button"
            disabled={
              pending !== null ||
              !connection ||
              (model !== undefined &&
                values.tokenAction === "replace" &&
                !values.apiToken)
            }
            onClick={() => void run("test")}
          >
            {pending === "test" ? "Testing…" : "Test connection"}
          </button>
          <button type="submit" disabled={pending !== null}>
            {pending === "save" ? "Saving…" : "Save model"}
          </button>
          <button
            className="action-secondary"
            type="button"
            disabled={pending !== null}
            onClick={onCancel}
          >
            Cancel
          </button>
        </div>
      </form>
    </>
  );
}
