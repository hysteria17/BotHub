import { expect, it } from "vitest";
import type { SavedModel } from "./modelApi";
import { connectionValues, initialValues, saveValues } from "./modelFormValues";

const model: SavedModel = {
  id: "42",
  name: "Exact tag",
  apiBaseUrl: "http://127.0.0.1:11434/v1",
  requestCostBotties: 5,
  providerName: "Ollama",
  description: "Sample",
  hasApiToken: true,
};

it("includes required create settings with an explicit empty token", () => {
  const values = {
    ...initialValues(),
    name: model.name,
    apiBaseUrl: model.apiBaseUrl,
  };
  expect(saveValues(values)).toEqual({
    name: model.name,
    apiBaseUrl: model.apiBaseUrl,
    apiToken: "",
    requestCostBotties: 0,
  });
  expect(connectionValues(values)).toEqual({
    name: model.name,
    apiBaseUrl: model.apiBaseUrl,
    apiToken: "",
  });
});

it("patches changed fields only and keeps, replaces, or clears the token explicitly", () => {
  const values = initialValues(model);
  expect(saveValues(values, model)).toEqual({});
  expect(connectionValues(values, model)).toBeUndefined();
  expect(
    saveValues({ ...values, requestCostBotties: "0", description: "" }, model),
  ).toEqual({ requestCostBotties: 0, description: null });

  const replacement = {
    ...values,
    tokenAction: "replace",
    apiToken: "synthetic-token",
  } as const;
  expect(saveValues(replacement, model)).toEqual({
    apiToken: "synthetic-token",
  });
  expect(connectionValues(replacement, model)?.apiToken).toBe(
    "synthetic-token",
  );

  const cleared = { ...replacement, tokenAction: "clear" } as const;
  expect(saveValues(cleared, model)).toEqual({ apiToken: "" });
  expect(connectionValues(cleared, model)?.apiToken).toBe("");
  expect(
    connectionValues(values, { ...model, hasApiToken: false })?.apiToken,
  ).toBe("");
});
