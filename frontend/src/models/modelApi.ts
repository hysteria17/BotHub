import { request, withCsrf } from "../auth/authApi";

export interface ModelConnection {
  apiBaseUrl: string;
  name: string;
  apiToken: string;
}

export interface ModelSettings extends ModelConnection {
  requestCostBotties: number;
  providerName: string | null;
  description: string | null;
}

export interface SavedModel extends Omit<ModelSettings, "apiToken"> {
  id: string;
  hasApiToken: boolean;
}

export interface ModelPage {
  items: SavedModel[];
  page: number;
  pageSize: number;
  hasNext: boolean;
}

export function listModels(page: number, signal: AbortSignal) {
  return request<ModelPage>(`/models?page=${page}`, { signal });
}

export function getModel(id: string, signal: AbortSignal) {
  return request<SavedModel>(`/models/${id}`, { signal });
}

export async function saveModel(
  id: string | undefined,
  changes: Partial<ModelSettings>,
) {
  return request<SavedModel>(
    id === undefined ? "/models" : `/models/${id}`,
    await withCsrf({
      method: id === undefined ? "POST" : "PATCH",
      headers: {
        "Content-Type":
          id === undefined
            ? "application/json"
            : "application/merge-patch+json",
      },
      body: JSON.stringify(changes),
    }),
  );
}

export async function testModelConnection(settings: ModelConnection) {
  return request<{ connected: true }>(
    "/models/test-connection",
    await withCsrf({
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(settings),
    }),
  );
}

export async function deleteModel(id: string) {
  return request(`/models/${id}`, await withCsrf({ method: "DELETE" }), true);
}
