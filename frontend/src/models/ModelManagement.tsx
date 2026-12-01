import { useCallback, useEffect, useRef, useState } from "react";
import { ApiError, writeError } from "../auth/authApi";
import { ModelForm } from "./ModelForm";
import {
  deleteModel,
  getModel,
  listModels,
  type ModelPage,
  type SavedModel,
} from "./modelApi";
import "./models.css";

type ListState =
  | { kind: "loading" }
  | { kind: "loaded"; page: ModelPage }
  | { kind: "failed" };
type ModelAction = "view" | "edit";

type Selection =
  | { kind: "list" }
  | { kind: "create" }
  | { kind: "loading"; id: string; action: ModelAction }
  | { kind: "view"; model: SavedModel }
  | { kind: "edit"; model: SavedModel }
  | { kind: "unavailable" }
  | { kind: "failed"; id: string; action: ModelAction };

export function ModelManagement({
  onDenied,
  onSessionEnded,
}: {
  onDenied: () => void;
  onSessionEnded: () => void;
}) {
  const [query, setQuery] = useState({ page: 0, previousIfEmpty: false });
  const [list, setList] = useState<ListState>({ kind: "loading" });
  const [selected, setSelected] = useState<Selection>({ kind: "list" });
  const [notice, setNotice] = useState("");
  const [deleteError, setDeleteError] = useState("");
  const [confirming, setConfirming] = useState(false);
  const [deleting, setDeleting] = useState(false);
  const deleteInFlight = useRef(false);

  const handleAccess = useCallback(
    (error: unknown) => {
      if (error instanceof ApiError && error.status === 401) {
        onSessionEnded();
        return true;
      }
      if (error instanceof ApiError && error.code === "access_denied") {
        onDenied();
        return true;
      }
      return false;
    },
    [onDenied, onSessionEnded],
  );

  const loadList = useCallback((page: number, previousIfEmpty = false) => {
    setList({ kind: "loading" });
    setQuery({ page, previousIfEmpty });
  }, []);

  useEffect(() => {
    const controller = new AbortController();
    async function load() {
      try {
        let page = await listModels(query.page, controller.signal);
        if (
          query.previousIfEmpty &&
          page.page > 0 &&
          page.items.length === 0 &&
          !controller.signal.aborted
        ) {
          page = await listModels(page.page - 1, controller.signal);
        }
        if (!controller.signal.aborted) {
          setList({ kind: "loaded", page });
        }
      } catch (error) {
        if (!controller.signal.aborted && !handleAccess(error)) {
          setList({ kind: "failed" });
        }
      }
    }
    void load();
    return () => controller.abort();
  }, [query, handleAccess]);

  const page = list.kind === "loaded" ? list.page.page : query.page;

  useEffect(() => {
    if (selected.kind !== "loading") {
      return;
    }
    const controller = new AbortController();
    const { id, action } = selected;
    void getModel(id, controller.signal).then(
      (model) => {
        if (!controller.signal.aborted) {
          setSelected({ kind: action, model });
        }
      },
      (error: unknown) => {
        if (controller.signal.aborted || handleAccess(error)) {
          return;
        }
        if (error instanceof ApiError && error.code === "model_not_found") {
          setSelected({ kind: "unavailable" });
          loadList(page, true);
        } else {
          setSelected({ kind: "failed", id, action });
        }
      },
    );
    return () => controller.abort();
  }, [selected, handleAccess, loadList, page]);

  function open(id: string, action: ModelAction) {
    setNotice("");
    setDeleteError("");
    setConfirming(false);
    setSelected({ kind: "loading", id, action });
  }

  function saved() {
    setNotice("Model saved.");
    setSelected({ kind: "list" });
    loadList(page);
  }

  function unavailable() {
    setConfirming(false);
    setNotice("");
    setSelected({ kind: "unavailable" });
    loadList(page, true);
  }

  async function remove(model: SavedModel) {
    if (deleteInFlight.current) {
      return;
    }
    deleteInFlight.current = true;
    setDeleting(true);
    setDeleteError("");
    try {
      await deleteModel(model.id);
      setConfirming(false);
      setNotice("Model deleted.");
      setSelected({ kind: "list" });
      loadList(page, true);
    } catch (error) {
      if (!handleAccess(error)) {
        if (error instanceof ApiError && error.code === "model_not_found") {
          unavailable();
        } else {
          setDeleteError(
            writeError(error, "Could not delete the model. Try again."),
          );
        }
      }
    } finally {
      deleteInFlight.current = false;
      setDeleting(false);
    }
  }

  function backToList() {
    setNotice("");
    setDeleteError("");
    setConfirming(false);
    setSelected({ kind: "list" });
  }

  return (
    <div className="model-management">
      {notice && <p role="status">{notice}</p>}
      {selected.kind === "list" && (
        <>
          <button
            type="button"
            onClick={() => {
              setNotice("");
              setSelected({ kind: "create" });
            }}
          >
            Add model
          </button>
          {list.kind === "loading" && <p role="status">Loading models…</p>}
          {list.kind === "failed" && (
            <>
              <p role="alert">Could not load models.</p>
              <button type="button" onClick={() => loadList(page)}>
                Try again
              </button>
            </>
          )}
          {list.kind === "loaded" && (
            <>
              {list.page.items.length === 0 ? (
                <p>No models on this page.</p>
              ) : (
                <ul className="models-list">
                  {list.page.items.map((model) => (
                    <li key={model.id}>
                      <button
                        className="model-name"
                        type="button"
                        onClick={() => open(model.id, "view")}
                      >
                        {model.name}
                      </button>
                      <dl className="model-summary">
                        <div>
                          <dt>API base URL</dt>
                          <dd>{model.apiBaseUrl}</dd>
                        </div>
                        <div>
                          <dt>Request cost</dt>
                          <dd>{model.requestCostBotties} Botties</dd>
                        </div>
                        <div>
                          <dt>Provider</dt>
                          <dd>{model.providerName ?? "Unspecified"}</dd>
                        </div>
                      </dl>
                      <button
                        type="button"
                        aria-label={`Edit ${model.name}`}
                        onClick={() => open(model.id, "edit")}
                      >
                        Edit
                      </button>
                    </li>
                  ))}
                </ul>
              )}
              <div
                className="model-actions"
                aria-label="Model pages"
                role="group"
              >
                <button
                  type="button"
                  disabled={page === 0}
                  onClick={() => loadList(page - 1)}
                >
                  Previous
                </button>
                <span>Page {page + 1}</span>
                <button
                  type="button"
                  disabled={!list.page.hasNext}
                  onClick={() => loadList(page + 1)}
                >
                  Next
                </button>
              </div>
            </>
          )}
        </>
      )}
      {selected.kind !== "list" &&
        selected.kind !== "create" &&
        selected.kind !== "edit" && (
          <button
            className="action-secondary"
            type="button"
            disabled={deleting}
            onClick={backToList}
          >
            Back to models
          </button>
        )}
      {selected.kind === "loading" && <p role="status">Loading model…</p>}
      {selected.kind === "unavailable" && (
        <p role="alert">This model is unavailable.</p>
      )}
      {selected.kind === "failed" && (
        <>
          <p role="alert">Could not load the model.</p>
          <button
            type="button"
            onClick={() => open(selected.id, selected.action)}
          >
            Try again
          </button>
        </>
      )}
      {selected.kind === "view" && (
        <>
          <h3>{selected.model.name}</h3>
          <dl className="model-details">
            <dt>API base URL</dt>
            <dd>{selected.model.apiBaseUrl}</dd>
            <dt>Request cost</dt>
            <dd>{selected.model.requestCostBotties} Botties</dd>
            <dt>Provider name</dt>
            <dd>{selected.model.providerName ?? "Unspecified"}</dd>
            <dt>Description</dt>
            <dd>{selected.model.description ?? "Unspecified"}</dd>
            <dt>API token</dt>
            <dd>{selected.model.hasApiToken ? "Stored" : "Empty"}</dd>
          </dl>
          {deleteError && <p role="alert">{deleteError}</p>}
          {confirming ? (
            <>
              <p id="model-delete-description">
                Permanently delete this saved model configuration?
              </p>
              <div
                className="model-actions"
                role="group"
                aria-labelledby="model-delete-description"
              >
                <button
                  className="action-danger"
                  type="button"
                  disabled={deleting}
                  onClick={() => void remove(selected.model)}
                >
                  {deleting ? "Deleting…" : "Permanently delete"}
                </button>
                <button
                  type="button"
                  disabled={deleting}
                  onClick={() => {
                    setDeleteError("");
                    setConfirming(false);
                  }}
                >
                  Cancel
                </button>
              </div>
            </>
          ) : (
            <div className="model-actions">
              <button
                type="button"
                onClick={() => {
                  setNotice("");
                  setSelected({ kind: "edit", model: selected.model });
                }}
              >
                Edit model
              </button>
              <button
                className="action-danger"
                type="button"
                onClick={() => setConfirming(true)}
              >
                Delete model
              </button>
            </div>
          )}
        </>
      )}
      {(selected.kind === "create" || selected.kind === "edit") && (
        <ModelForm
          model={selected.kind === "edit" ? selected.model : undefined}
          onAccessError={handleAccess}
          onSaved={saved}
          onUnavailable={unavailable}
          onCancel={backToList}
        />
      )}
    </div>
  );
}
