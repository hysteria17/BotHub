import type { ModelConnection, ModelSettings, SavedModel } from "./modelApi";

export interface ModelFormValues {
  apiBaseUrl: string;
  name: string;
  apiToken: string;
  tokenAction: "keep" | "replace" | "clear";
  requestCostBotties: string;
  providerName: string;
  description: string;
}

export function initialValues(model?: SavedModel): ModelFormValues {
  return {
    apiBaseUrl: model?.apiBaseUrl ?? "",
    name: model?.name ?? "",
    apiToken: "",
    tokenAction: model ? "keep" : "replace",
    requestCostBotties: String(model?.requestCostBotties ?? 0),
    providerName: model?.providerName ?? "",
    description: model?.description ?? "",
  };
}

export function connectionValues(
  values: ModelFormValues,
  model?: SavedModel,
): ModelConnection | undefined {
  if (values.tokenAction === "keep" && model?.hasApiToken) {
    return undefined;
  }
  return {
    apiBaseUrl: values.apiBaseUrl,
    name: values.name,
    apiToken: values.tokenAction === "replace" ? values.apiToken : "",
  };
}

export function saveValues(values: ModelFormValues, model?: SavedModel) {
  const cost = Number(values.requestCostBotties);
  const payload: Partial<ModelSettings> = {};
  if (!model || model.apiBaseUrl !== values.apiBaseUrl) {
    payload.apiBaseUrl = values.apiBaseUrl;
  }
  if (!model || model.name !== values.name) {
    payload.name = values.name;
  }
  if (!model || model.requestCostBotties !== cost) {
    payload.requestCostBotties = cost;
  }
  if (values.providerName !== (model?.providerName ?? "")) {
    payload.providerName = values.providerName || null;
  }
  if (values.description !== (model?.description ?? "")) {
    payload.description = values.description || null;
  }
  if (
    values.tokenAction === "replace" ||
    (values.tokenAction === "clear" && model?.hasApiToken)
  ) {
    payload.apiToken = values.tokenAction === "replace" ? values.apiToken : "";
  }
  return payload;
}
